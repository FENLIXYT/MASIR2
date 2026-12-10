package app.masir;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * MASIR launch film.
 *
 * It is a scripted animation, not a progress bar: the same ~4 s clip plays on every launch and nothing in it
 * depends on how far the app has loaded. The clip is drawn on its own render thread (SurfaceView + a
 * Choreographer that runs on that thread), so it stays locked to the display refresh (60 fps and up) even while
 * the main thread is busy creating the WebView, reading assets or running JavaScript glue.
 *
 *   1. dark screen, a small orange dash breathes
 *   2. the dash turns into a badge; five badges (book, check, timer, target, route) pop one after another
 *   3. the last badge floods the screen orange and MASIR bounces in letter by letter
 *   4. a white circle wipes the background to white while the logotype flips to orange (the final design)
 *   5. when the app reports it is ready (and the clip has reached its end) the logo takes a small breath in,
 *      shrinks, and a white iris closes to reveal the app
 *
 * Every number in the timeline was measured from the reference clip (30 fps, 720 px wide) and is expressed in
 * reference pixels, so it scales with the screen. TEMPO speeds the whole film up (&gt;1) or slows it down (&lt;1).
 */
public class SplashView extends SurfaceView implements SurfaceHolder.Callback {

    public interface Callback {
        /** 0 = dark, 1 = orange, 2 = white: status / navigation bars should follow the screen. Main thread. */
        void onBars(int phase);
        /** The exit starts now and lasts {@code durationMs}. Main thread. */
        void onExitStart(long durationMs);
        /** Surface is clear, the view can be removed. Main thread. */
        void onExitEnd();
    }

    // ------------------------------------------------------------------ palette
    static final int DARK = 0xFF1C140F;       // = @color/masir_bg
    static final int ORANGE = 0xFFF04432;
    static final int WHITE = 0xFFFFFFFF;

    /** 1 = as measured from the reference clip. 1.15 = 15 % faster. */
    static final float TEMPO = 1f;

    // ------------------------------------------------------------------ timeline (film milliseconds)
    private static final float T_POP_END = 130;
    private static final float T_FALL0 = 230, T_FALL1 = 470, T_RISE0 = 520, T_RISE1 = 820;
    private static final float T_A_END = 1000;
    private static final float T_MORPH = 75;
    private static final float T_SHAPE0 = T_A_END + T_MORPH;
    private static final float T_SHAPE_DT = 140;
    private static final int N_SHAPES = 5;
    private static final float T_EXP0 = T_SHAPE0 + T_SHAPE_DT * N_SHAPES - 10;
    private static final float T_EXP = 300;
    private static final float T_LOGO0 = T_EXP0 + 120;
    private static final float T_LETTER_DT = 48;
    private static final float T_LETTER = 560;
    private static final float T_WIPE0 = 2850;
    private static final float T_WIPE = 430;
    private static final float T_HOLD_END = 3680;     // earliest moment the exit may start
    private static final float T_ANTIC = 120;
    private static final float T_EXIT = 560;

    private static final float R_BADGE = 76f;         // badge radius, reference px
    private static final float SQUASH = 0.82f;
    private static final float LOGO_WIDTH_FRACTION = 0.417f;

    // ------------------------------------------------------------------ state shared with the render thread
    private final Handler main = new Handler(Looper.getMainLooper());
    private final float density;
    private final boolean reduced;
    private final Callback cb;
    private volatile boolean endDelivered;
    private volatile boolean ready;                    // app told us it is ready (finish() was called)
    private volatile boolean stopped;                  // stop() called or exit finished
    private volatile boolean exitDone;

    private HandlerThread thread;
    private Handler rh;
    private Choreographer choreo;
    private long startNs;                              // render thread only
    private float exitStart = -1;                      // film ms at which the exit began
    private int barPhase = -1;

    // ------------------------------------------------------------------ geometry cache (render thread only)
    private int gw, gh;
    private float u, cx, cy, rEnd, lw, lh;
    private final Path[] letters = new Path[5];
    private final float[] letterC = new float[5];

    // ------------------------------------------------------------------ paints (allocated once)
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGlyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLetter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pAtop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tmp = new Path();
    private final RectF rect = new RectF();

    public SplashView(Context c, Callback callback) {
        super(c);
        cb = callback;
        density = c.getResources().getDisplayMetrics().density;
        float scale = 1f;
        try {
            scale = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        } catch (Exception ignored) { }
        reduced = scale == 0f;

        pGlyph.setStrokeCap(Paint.Cap.ROUND);
        pGlyph.setStrokeJoin(Paint.Join.ROUND);
        pAtop.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));

        setClickable(true);                            // swallow touches while the film is up
        setZOrderOnTop(true);                          // above the WebView, below nothing
        getHolder().setFormat(PixelFormat.TRANSLUCENT); // the iris at the end needs real transparency
        getHolder().addCallback(this);
    }

    // ================================================================== public API (main thread)

    /** The app is ready. The film still plays to its end; the exit starts as soon as both are true. */
    public void finish() {
        ready = true;
    }

    /** Stops drawing and releases the render thread. Safe to call more than once. */
    public void stop() {
        stopped = true;
        stopRenderer();
    }

    // ================================================================== SurfaceHolder.Callback

    @Override public void surfaceCreated(SurfaceHolder holder) {
        if (!stopped) startRenderer();
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        stopRenderer();                                // returns only after the render thread is gone
    }

    // ================================================================== render thread plumbing

    private synchronized void startRenderer() {
        if (thread != null) return;
        thread = new HandlerThread("masir-splash", Process.THREAD_PRIORITY_DISPLAY);
        thread.start();
        rh = new Handler(thread.getLooper());
        rh.post(new Runnable() {
            @Override public void run() {
                choreo = Choreographer.getInstance();   // bound to this thread's looper
                choreo.postFrameCallback(frameCb);
            }
        });
    }

    private synchronized void stopRenderer() {
        HandlerThread t = thread;
        if (t == null) return;
        thread = null;
        Handler h = rh;
        rh = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        final Choreographer ch = choreo;
        choreo = null;
        if (ch != null) ch.removeFrameCallback(frameCb);
        t.quitSafely();
        if (Thread.currentThread() != t) {
            try { t.join(300); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
    }

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            if (stopped || thread == null) return;
            try {
                drawOneFrame(frameTimeNanos);
            } catch (Throwable e) {                     // never let the splash take the app down
                abort();
                return;
            }
            Choreographer ch = choreo;
            if (!stopped && ch != null && !exitDone) ch.postFrameCallback(this);
        }
    };

    private void abort() {
        exitDone = true;
        main.post(new Runnable() {
            @Override public void run() {
                if (cb != null && !endDelivered) cb.onExitStart(0);     // bars straight to the app colour
                deliverEnd();
            }
        });
    }

    private void postBars(final int phase) {
        final Callback c = cb;
        if (c == null) return;
        main.post(new Runnable() { @Override public void run() { if (!endDelivered) c.onBars(phase); } });
    }

    private void deliverEnd() {
        if (endDelivered) return;
        endDelivered = true;
        if (cb != null) cb.onExitEnd();
    }

    private void drawOneFrame(long frameTimeNanos) {
        SurfaceHolder holder = getHolder();
        Canvas c = Build.VERSION.SDK_INT >= 26 ? holder.lockHardwareCanvas() : holder.lockCanvas();
        if (c == null) return;
        try {
            if (startNs == 0) startNs = frameTimeNanos;
            float t = reduced ? T_HOLD_END + 1 : (frameTimeNanos - startNs) / 1_000_000f * TEMPO;
            if (t < 0) t = 0;

            // --- exit trigger: film reached its hold point AND the app is ready
            if (exitStart < 0 && ready && t >= T_HOLD_END) {
                exitStart = t;
                final Callback k = cb;
                if (k != null) {
                    final long ms = reduced ? 0 : (long) ((T_EXIT + T_ANTIC) / TEMPO);
                    main.post(new Runnable() { @Override public void run() { k.onExitStart(ms); } });
                }
            }
            float exitT = exitStart < 0 ? -1f : t - exitStart;
            if (reduced && exitStart >= 0) exitT = T_ANTIC + T_EXIT;

            int phase = exitStart >= 0 ? 2 : phaseFor(t);
            if (phase != barPhase) { barPhase = phase; postBars(phase); }

            ensureGeometry(c.getWidth(), c.getHeight());
            c.drawColor(0, PorterDuff.Mode.CLEAR);
            if (exitT >= T_ANTIC - 20 + T_EXIT) {       // iris fully closed: finished
                exitDone = true;
            } else {
                draw(c, t, exitT);
            }
        } finally {
            holder.unlockCanvasAndPost(c);
        }
        if (exitDone) {
            main.post(new Runnable() { @Override public void run() { deliverEnd(); } });
        }
    }

    private static int phaseFor(float t) {
        if (t < T_EXP0 + T_EXP * 0.85f) return 0;
        if (t < T_WIPE0 + T_WIPE * 0.85f) return 1;
        return 2;
    }

    // ================================================================== geometry

    private void ensureGeometry(int w, int h) {
        if (w == gw && h == gh && letters[0] != null) return;
        gw = w; gh = h;
        u = Math.min(w, h) / 720f;
        cx = w / 2f; cy = h / 2f;
        rEnd = (float) Math.hypot(cx, cy) + 2f;
        lw = Math.min(Math.min(w, h) * LOGO_WIDTH_FRACTION, 420f * density);
        lh = lw * MasirLogo.H / MasirLogo.W;
        float s = lw / MasirLogo.W;
        for (int i = 0; i < 5; i++) {
            letters[i] = MasirLogo.path(i, s);
            letterC[i] = (MasirLogo.LEFT[i] + MasirLogo.RIGHT[i]) * 0.5f * s;
        }
    }

    // ================================================================== the film

    private void draw(Canvas c, float t, float exitT) {
        if (exitT >= 0) { drawExit(c, exitT); return; }

        if (t < T_EXP0) {                               // ---- dark: dash, morph, badges
            c.drawColor(DARK);
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(ORANGE);
            if (t < T_A_END) {
                float w = dashSize(t) * u, h = w * 0.55f, rr = h * 0.18f;
                rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
                c.drawRoundRect(rect, rr, rr, pFill);
            } else if (t < T_SHAPE0) {
                float p = EASE_IO(seg(t, T_A_END, T_SHAPE0));
                float w = lerp(38 * u, 54 * u, p);
                float h = lerp(38 * u * 0.55f, 54 * u, p);
                float rr = lerp(h * 0.18f, h / 2, p);
                rect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
                c.drawRoundRect(rect, rr, rr, pFill);
            } else {
                int k = Math.min(N_SHAPES - 1, (int) ((t - T_SHAPE0) / T_SHAPE_DT));
                float lt = clamp01((t - T_SHAPE0 - k * T_SHAPE_DT) / T_SHAPE_DT);
                c.save();
                c.translate(cx, cy);
                drawBadge(c, k, badgeScale(k, lt, t) * u, 1f, true);
                c.restore();
            }
            return;
        }

        if (t < T_EXP0 + T_EXP) {                       // ---- flood
            c.drawColor(DARK);
            float p = FLOOD(seg(t, T_EXP0, T_EXP0 + T_EXP));
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(ORANGE);
            c.drawCircle(cx, cy, lerp(R_BADGE * SQUASH * u, rEnd, p), pFill);
            float ga = 1f - seg(t, T_EXP0, T_EXP0 + 90);
            if (ga > 0) {
                float g = 1f + 0.4f * (1f - ga);
                c.save();
                c.translate(cx, cy);
                drawBadge(c, N_SHAPES - 1, R_BADGE * SQUASH * u * g, ga, false);
                c.restore();
            }
            drawLetters(c, t, WHITE, 1f, 1f, false, false);
        } else if (t < T_WIPE0) {                       // ---- orange, white logotype
            c.drawColor(ORANGE);
            drawLetters(c, t, WHITE, 1f, 1f, false, false);
        } else if (t < T_WIPE0 + T_WIPE) {              // ---- white wipe, logotype flips to orange
            c.drawColor(ORANGE);
            drawLetters(c, t, WHITE, 1f, 1f, false, false);
            float wr = lerp(0, rEnd, EASE_IO(seg(t, T_WIPE0, T_WIPE0 + T_WIPE)));
            if (wr > 0.5f) {
                pFill.setStyle(Paint.Style.FILL);
                pFill.setColor(WHITE);
                c.drawCircle(cx, cy, wr, pFill);
                rect.set(cx - lw, cy - lh * 2, cx + lw, cy + lh * 2);
                int sc = c.saveLayer(rect, null);
                c.drawCircle(cx, cy, wr, pFill);        // the white disc, again, inside the layer
                drawLetters(c, t, ORANGE, 1f, 1f, false, true);   // orange only where the disc is (SRC_ATOP)
                c.restoreToCount(sc);
            }
        } else {                                        // ---- final design (white / orange)
            c.drawColor(WHITE);
            float sc = 1f;
            if (t > T_HOLD_END) {                       // waiting for the app: a very small breath
                sc = 1f + 0.012f * (1f - (float) Math.cos(2 * Math.PI * (t - T_HOLD_END) / 1600f)) * 0.5f;
            }
            drawLetters(c, t, ORANGE, sc, 1f, false, false);
        }
    }

    private void drawExit(Canvas c, float et) {
        float scaleAll = 1f + 0.14f * EASE_OUT(seg(et, 0, T_ANTIC));
        float alpha = 1f;
        if (et > T_ANTIC) {
            float q = seg(et, T_ANTIC, T_ANTIC + T_EXIT * 0.5f);
            scaleAll = lerp(1.14f, 0.62f, EASE_IN(q));
            alpha = 1f - seg(q, 0.2f, 1f);
        }
        float iq = seg(et, T_ANTIC - 20, T_ANTIC - 20 + T_EXIT);
        float ir = lerp(rEnd, 0, IRIS(iq));              // everything outside the iris stays transparent
        if (ir > 0.5f) {
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(WHITE);
            c.drawCircle(cx, cy, ir, pFill);
        }
        if (alpha > 0f) drawLetters(c, 0, ORANGE, scaleAll, alpha, true, false);
    }

    /** Letters bounce in one after another (left to right); {@code settled} = skip the bounce (exit). */
    private void drawLetters(Canvas c, float t, int color, float scaleAll, float alphaAll,
                             boolean settled, boolean atop) {
        Paint p = atop ? pAtop : pLetter;
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        for (int i = 0; i < 5; i++) {
            float lt = settled ? 1f : (t - T_LOGO0 - i * T_LETTER_DT) / T_LETTER;
            if (lt <= 0) continue;
            float b = bounce(lt);
            p.setColor(color);                          // setColor resets alpha, so alpha goes last
            p.setAlpha(Math.round(255f * clamp01(lt * 6f) * alphaAll));
            c.save();
            c.translate(cx - lw / 2 + letterC[i], cy + (1f - b) * lh * 0.55f);
            c.scale(b * scaleAll, b * scaleAll);
            c.translate(-letterC[i], -lh / 2);
            c.drawPath(letters[i], p);
            c.restore();
        }
    }

    // ------------------------------------------------------------------ badges (study themed)

    private float badgeScale(int k, float lt, float t) {
        if (k == 0) {
            float g = lerp(27f, R_BADGE, bounce(seg(t, T_SHAPE0, T_SHAPE0 + 110)));
            float sq = lt < 0.6f ? 1f : lerp(1f, SQUASH, EASE_IN(seg(lt, 0.6f, 1f)));
            return g * sq;
        }
        if (lt < 0.3f) return R_BADGE * lerp(1f, 1.08f, EASE_OUT(lt / 0.3f));
        return R_BADGE * lerp(1.08f, SQUASH, EASE_IN(seg(lt, 0.3f, 1f)));
    }

    /** Orange badge with a dark glyph, centred on the origin. {@code body=false} draws only the glyph. */
    private void drawBadge(Canvas c, int k, float R, float glyphAlpha, boolean body) {
        int ga = Math.round(255f * glyphAlpha);
        if (body) {
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(ORANGE);
            if (k == 1) {                                // shield / pennant
                Path p = tmp;
                p.reset();
                p.moveTo(-0.92f * R, -0.86f * R);
                p.lineTo(0.92f * R, -0.86f * R);
                p.lineTo(0.92f * R, 0f);
                p.quadTo(0.92f * R, 0.30f * R, 0f, R);
                p.quadTo(-0.92f * R, 0.30f * R, -0.92f * R, 0f);
                p.close();
                c.drawPath(p, pFill);
            } else {
                c.drawCircle(0, 0, R, pFill);
            }
        }
        switch (k) {
            case 0: {                                    // open book
                glyphFill(ga);
                for (int sx = -1; sx <= 1; sx += 2) {
                    Path q = tmp;
                    q.reset();
                    q.moveTo(sx * 0.07f * R, -0.22f * R);
                    q.quadTo(sx * 0.36f * R, -0.42f * R, sx * 0.64f * R, -0.30f * R);
                    q.lineTo(sx * 0.64f * R, 0.38f * R);
                    q.quadTo(sx * 0.36f * R, 0.26f * R, sx * 0.07f * R, 0.46f * R);
                    q.close();
                    c.drawPath(q, pGlyph);
                }
                break;
            }
            case 1: {                                    // check mark on the shield
                glyphStroke(ga, 0.19f * R);
                Path ch = tmp;
                ch.reset();
                ch.moveTo(-0.42f * R, -0.04f * R);
                ch.lineTo(-0.10f * R, 0.30f * R);
                ch.lineTo(0.46f * R, -0.34f * R);
                c.drawPath(ch, pGlyph);
                break;
            }
            case 2: {                                    // timer
                glyphStroke(ga, 0.15f * R);
                c.drawCircle(0, 0.06f * R, 0.50f * R, pGlyph);
                glyphStroke(ga, 0.14f * R);
                c.drawLine(0, 0.06f * R, 0, -0.24f * R, pGlyph);
                c.drawLine(0, 0.06f * R, 0.22f * R, 0.20f * R, pGlyph);
                c.drawLine(0, -0.60f * R, 0, -0.50f * R, pGlyph);
                c.drawLine(-0.14f * R, -0.60f * R, 0.14f * R, -0.60f * R, pGlyph);
                break;
            }
            case 3: {                                    // target
                glyphStroke(ga, 0.14f * R);
                c.drawCircle(0, 0, 0.56f * R, pGlyph);
                glyphFill(ga);
                c.drawCircle(0, 0, 0.20f * R, pGlyph);
                break;
            }
            default: {                                   // route: start dot, winding path, end pin
                glyphStroke(ga, 0.12f * R);
                Path r = tmp;
                r.reset();
                r.moveTo(-0.50f * R, 0.44f * R);
                r.cubicTo(0.22f * R, 0.52f * R, -0.34f * R, -0.04f * R, 0.30f * R, -0.22f * R);
                c.drawPath(r, pGlyph);
                c.drawCircle(0.42f * R, -0.34f * R, 0.17f * R, pGlyph);
                glyphFill(ga);
                c.drawCircle(-0.50f * R, 0.44f * R, 0.15f * R, pGlyph);
                break;
            }
        }
    }

    private void glyphFill(int alpha) {
        pGlyph.setStyle(Paint.Style.FILL);
        pGlyph.setColor(DARK);
        pGlyph.setAlpha(alpha);
    }

    private void glyphStroke(int alpha, float width) {
        pGlyph.setStyle(Paint.Style.STROKE);
        pGlyph.setStrokeWidth(width);
        pGlyph.setColor(DARK);
        pGlyph.setAlpha(alpha);
    }

    // ================================================================== motion curves

    /** Width of the breathing dash in reference px: 0 -> 38 (pop), down to 18, back to 38 (measured: 18..38). */
    private static float dashSize(float t) {
        if (t < T_POP_END) return 38f * bounce(t / T_POP_END);
        if (t < T_FALL0) return 38f;
        if (t < T_FALL1) return lerp(38f, 18f, EASE_IN(seg(t, T_FALL0, T_FALL1)));
        if (t < T_RISE0) return 18f;
        if (t < T_RISE1) return lerp(18f, 38f, EXPO_OUT(seg(t, T_RISE0, T_RISE1)));
        return 38f;
    }

    /** 0 -> 1 with overshoot and a small undershoot, lands exactly on 1. */
    static float bounce(float u) {
        if (u <= 0) return 0f;
        if (u >= 1) return 1f;
        float v = 1f - (float) (Math.exp(-6.2 * u) * Math.cos(2 * Math.PI * 1.08 * u));
        return lerp(v, 1f, (float) Math.pow(u, 6));
    }

    private static float EXPO_OUT(float x) { return bez(0.16f, 1f, 0.3f, 1f, x); }
    private static float EASE_IO(float x) { return bez(0.65f, 0f, 0.35f, 1f, x); }
    private static float FLOOD(float x) { return bez(0.6f, 0f, 0.15f, 1f, x); }
    private static float IRIS(float x) { return bez(0.68f, 0f, 0.22f, 1f, x); }
    private static float EASE_OUT(float x) { return bez(0.2f, 0.7f, 0.3f, 1f, x); }
    private static float EASE_IN(float x) { return bez(0.5f, 0f, 0.9f, 0.4f, x); }

    /** CSS-style cubic-bezier easing (same curve family as PathInterpolator, but allocation free). */
    private static float bez(float x1, float y1, float x2, float y2, float x) {
        x = clamp01(x);
        float lo = 0f, hi = 1f, t = x;
        for (int i = 0; i < 20; i++) {
            float it = 1f - t;
            float cxv = 3f * x1 * t * it * it + 3f * x2 * t * t * it + t * t * t;
            if (cxv < x) lo = t; else hi = t;
            t = (lo + hi) * 0.5f;
        }
        float it = 1f - t;
        return 3f * y1 * t * it * it + 3f * y2 * t * t * it + t * t * t;
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static float clamp01(float x) { return x < 0f ? 0f : x > 1f ? 1f : x; }
    private static float seg(float t, float a, float b) { return clamp01((t - a) / (b - a)); }
}

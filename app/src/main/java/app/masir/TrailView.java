package app.masir;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Login hero backdrop = "مسیر" (the path): a switchback trail climbing to a glowing star,
 * dashes marching toward the goal, milestones twinkling, a few drifting sparks.
 */
public class TrailView extends View {
    private final float d;
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow2 = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint node = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trail = new Path();
    private final Path starPath = new Path();
    private PathMeasure pm;
    private float len;
    private final float[] pos = new float[2];
    private final float[] nodesAt = {0.22f, 0.46f, 0.70f};
    private float t;                       // 0..1 looping clock
    private ValueAnimator anim;
    private final float[][] sparks = new float[16][4];   // x, phase, speed, size

    public TrailView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        mark.setStyle(Paint.Style.FILL);
        mark.setColor(0x10FFFFFF);
        Typeface tf;
        try { tf = Typeface.createFromAsset(c.getAssets(), "fonts/Vazirmatn-Black.ttf"); }
        catch (Exception e) { tf = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); }
        mark.setTypeface(tf);
        mark.setTextAlign(Paint.Align.CENTER);
        bed.setStyle(Paint.Style.STROKE);
        bed.setStrokeCap(Paint.Cap.ROUND);
        bed.setStrokeWidth(15f * d);
        bed.setColor(0x14FFFFFF);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeCap(Paint.Cap.ROUND);
        dash.setStrokeWidth(2.4f * d);
        dash.setColor(0x99FFE9D6);
        node.setStyle(Paint.Style.FILL);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.6f * d);
        star.setStyle(Paint.Style.FILL);
        spark.setStyle(Paint.Style.FILL);
        for (int i = 0; i < sparks.length; i++) {
            sparks[i][0] = (float) Math.random();
            sparks[i][1] = (float) Math.random();
            sparks[i][2] = 0.35f + (float) Math.random() * 0.6f;
            sparks[i][3] = (1f + (float) Math.random() * 1.8f) * d;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        glow.setShader(new RadialGradient(w * 0.5f, h * 0.78f, Math.max(w, h) * 0.8f,
                new int[]{0x6BE8574A, 0x22E8574A, 0x00E8574A}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        glow2.setShader(new RadialGradient(w * 0.08f, h * 0.04f, w * 0.6f,
                new int[]{0x38F5B14A, 0x00F5B14A}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        mark.setTextSize(w * 0.62f);

        // switchback road: bottom-centre -> up to the star at the top
        trail.reset();
        trail.moveTo(w * 0.50f, h * 0.90f);
        trail.cubicTo(w * 0.08f, h * 0.80f, w * 0.10f, h * 0.60f, w * 0.52f, h * 0.55f);
        trail.cubicTo(w * 0.94f, h * 0.50f, w * 0.92f, h * 0.30f, w * 0.48f, h * 0.27f);
        trail.cubicTo(w * 0.22f, h * 0.25f, w * 0.30f, h * 0.12f, w * 0.64f, h * 0.10f);
        pm = new PathMeasure(trail, false);
        len = pm.getLength();
        buildStar(w * 0.0f, 0f);   // shape only; positioned at draw time
    }

    private void buildStar(float cx, float cy) {
        starPath.reset();
        float R = 11f * d, r = 4.6f * d;
        for (int i = 0; i < 10; i++) {
            double a = -Math.PI / 2 + i * Math.PI / 5;
            float rad = (i % 2 == 0) ? R : r;
            float x = cx + (float) Math.cos(a) * rad;
            float y = cy + (float) Math.sin(a) * rad;
            if (i == 0) starPath.moveTo(x, y); else starPath.lineTo(x, y);
        }
        starPath.close();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(6000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                t = (float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawColor(0xFF1C140F);
        c.drawRect(0, 0, w, h, glow2);
        c.drawRect(0, 0, w, h, glow);
        c.drawText("مسیر", w * 0.5f, h * 0.46f, mark);

        // sparks drifting up
        for (float[] s : sparks) {
            float p = (t * s[2] + s[1]) % 1f;
            float x = s[0] * w + (float) Math.sin((p + s[0]) * 6.28f) * 10f * d;
            float y = h * (1f - p);
            int a = (int) (170 * Math.sin(p * Math.PI));
            spark.setColor((a << 24) | 0xFFD9B0);
            c.drawCircle(x, y, s[3], spark);
        }

        if (pm == null) return;
        // road bed + marching dashes
        c.drawPath(trail, bed);
        float period = 18f * d;
        dash.setPathEffect(new DashPathEffect(new float[]{8f * d, 10f * d}, -t * period * 3f));
        c.drawPath(trail, dash);

        // milestones
        for (int i = 0; i < nodesAt.length; i++) {
            pm.getPosTan(len * nodesAt[i], pos, null);
            float tw = 0.55f + 0.45f * (float) Math.sin((t * 6.28f * 2f) + i * 1.7f);
            node.setColor(((int) (255 * (0.55f + 0.45f * tw)) << 24) | 0xFFC9A8);
            c.drawCircle(pos[0], pos[1], 5f * d, node);
            ring.setColor(((int) (120 * tw) << 24) | 0xFFC9A8);
            c.drawCircle(pos[0], pos[1], 9f * d, ring);
        }

        // goal star with pulsing halo
        pm.getPosTan(len, pos, null);
        float pulse = 0.5f + 0.5f * (float) Math.sin(t * 6.28f * 2f);
        node.setColor(((int) (70 + 60 * pulse) << 24) | 0xF5B14A);
        c.drawCircle(pos[0], pos[1], (20f + 7f * pulse) * d, node);
        star.setColor(0xFFFFD27A);
        c.save();
        c.translate(pos[0], pos[1]);
        c.rotate((float) Math.sin(t * 6.28f) * 8f);
        c.drawPath(starPath, star);
        c.restore();
    }
}

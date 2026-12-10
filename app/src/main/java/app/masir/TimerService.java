package app.masir;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.RemoteViews;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the study timer alive in the background and shows it as a custom card
 * (mascot + live countdown + pause / skip / finish buttons) in the notification shade.
 * The web app is the source of truth: it pushes its state via AndroidBridge.timerUpdate().
 */
public class TimerService extends Service {
    static final String CHANNEL = "masir_timer";
    static final int ID = 7001;
    private static final String A_UPDATE = "app.masir.TIMER_UPDATE";
    static final String A_TOGGLE = "app.masir.TIMER_TOGGLE";
    static final String A_SKIP = "app.masir.TIMER_SKIP";
    static final String A_RESET = "app.masir.TIMER_RESET";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable endRunnable;
    private boolean foreground = false;
    private static volatile TimerService sInstance;

    static TimerService instance() { return sInstance; }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("masir_timer", Context.MODE_PRIVATE); }

    private static boolean hasPendingCmds(Context c) {
        String s = sp(c).getString("cmds", "[]");
        return s != null && s.length() > 2;
    }

    // ------------------------------------------------------------ entry point (from Bridge)
    static void update(Context c, String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (!o.optBoolean("active", false)) {
                sp(c).edit().remove("state").putString("cmds", "[]").apply();
                c.stopService(new Intent(c, TimerService.class));
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(ID);
                return;
            }
            /* دکمه‌های نوتیف وقتی برنامه بسته بود خودِ سرویس اجرا کرده؛ تا وب‌اپ همگام نشده، وضعیت قدیمیِ وب نباید روی آن بنویسد */
            if (hasPendingCmds(c)) return;
            sp(c).edit().putString("state", json).apply();
            Intent i = new Intent(c, TimerService.class).setAction(A_UPDATE).putExtra("state", json);
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            } catch (Exception e) {
                // background-start restriction: still show the card (without foreground protection)
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                ensureChannel(c);
                if (nm != null) nm.notify(ID, build(c, o));
            }
        } catch (Exception ignored) {}
    }

    private static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "تایمر مطالعه", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("نمایش و مدیریت تایمر مطالعه از نوار اعلان");
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    // ------------------------------------------------------------ service
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() { super.onCreate(); sInstance = this; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !A_UPDATE.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        try {
            JSONObject st = new JSONObject(intent.getStringExtra("state"));
            ensureChannel(this);
            Notification n = build(this, st);
            if (!foreground) {
                try {
                    if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                    else startForeground(ID, n);
                    foreground = true;
                } catch (Exception e) {
                    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    if (nm != null) nm.notify(ID, n);
                }
            } else {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(ID, n);
            }
            scheduleEnd(st);
        } catch (Exception e) { stopSelf(); }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        if (endRunnable != null) handler.removeCallbacks(endRunnable);
        super.onDestroy();
    }

    /** If the web page is dead when the phase ends, still tell the user (chime) and freeze the card at 00:00. */
    private void scheduleEnd(final JSONObject st) {
        if (endRunnable != null) handler.removeCallbacks(endRunnable);
        if (!st.optBoolean("running", false)) return;
        long delay = st.optLong("endTs") - System.currentTimeMillis() + 4000L;
        if (delay < 0) delay = 0;
        endRunnable = new Runnable() {
            @Override public void run() {
                try {
                    boolean focus = "focus".equals(st.optString("phase", "focus"));
                    NotifCenter.init(TimerService.this);
                    NotifCenter.postAdHoc(TimerService.this, focus ? "⏰ جلسه‌ی تمرکزت تموم شد!" : "☕ استراحت تموم شد!",
                            focus ? "آفرین! یه استراحت کوتاه بگیر و برگرد." : "آماده‌ای برای جلسه‌ی بعدی؟");
                    JSONObject done = new JSONObject(st.toString());
                    done.put("running", false); done.put("secondsLeft", 0); done.put("ended", true);
                    sp(TimerService.this).edit().putString("state", done.toString()).apply();
                    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                    if (nm != null) nm.notify(ID, build(TimerService.this, done));
                } catch (Exception ignored) {}
            }
        };
        handler.postDelayed(endRunnable, delay);
    }

    // ------------------------------------------------------------ native commands (app closed / in background)
    private static int phaseSecs(JSONObject st, boolean focus) {
        int f, b;
        String mode = st.optString("mode", "standard");
        f = "deep".equals(mode) ? 50 : "custom".equals(mode) ? 30 : 25;
        b = "deep".equals(mode) ? 10 : "custom".equals(mode) ? 7 : 5;
        int fs = st.optInt("focusSec", f * 60), bs = st.optInt("breakSec", b * 60);
        return Math.max(60, focus ? fs : bs);
    }

    private static void advancePhase(JSONObject st) throws Exception {
        boolean focus = "focus".equals(st.optString("phase", "focus"));
        int cycle = st.optInt("cycle", 0);
        if (focus) { st.put("phase", "break"); st.put("cycle", Math.min(4, cycle + 1)); }
        else { st.put("phase", "focus"); if (cycle >= 4) st.put("cycle", 0); }
        int secs = phaseSecs(st, "focus".equals(st.optString("phase")));
        st.put("running", false); st.put("endTs", 0); st.put("secondsLeft", secs); st.put("totalSeconds", secs);
        st.remove("ended");
    }

    private void stopCard() {
        if (endRunnable != null) handler.removeCallbacks(endRunnable);
        try { stopForeground(true); } catch (Exception ignored) {}
        foreground = false;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID);
        stopSelf();
    }

    /** Notification button pressed while the web page is not alive/visible: act on the card ourselves. */
    void command(String cmd) {
        try {
            SharedPreferences p = sp(this);
            String raw = p.getString("state", "");
            if (raw == null || raw.length() < 3) { stopCard(); return; }
            JSONObject st = new JSONObject(raw);
            if (!st.optBoolean("active", false)) { stopCard(); return; }
            long now = System.currentTimeMillis();
            boolean running = st.optBoolean("running", false);
            boolean ended = st.optBoolean("ended", false);

            if ("reset".equals(cmd)) {
                JSONArray cm = new JSONArray(p.getString("cmds", "[]")); cm.put("reset");
                p.edit().remove("state").putString("cmds", cm.toString()).apply();
                stopCard();
                return;
            }
            if ("toggle".equals(cmd)) {
                if (ended) {
                    advancePhase(st);
                    st.put("running", true);
                    st.put("endTs", now + st.optLong("secondsLeft", 0) * 1000L);
                } else if (running) {
                    long left = Math.max(0, (st.optLong("endTs", now) - now + 999) / 1000);
                    st.put("running", false); st.put("endTs", 0); st.put("secondsLeft", left);
                } else {
                    long left = st.optLong("secondsLeft", 0);
                    if (left <= 0) left = phaseSecs(st, "focus".equals(st.optString("phase", "focus")));
                    st.put("running", true); st.put("secondsLeft", left); st.put("endTs", now + left * 1000L);
                }
            } else if ("skip".equals(cmd)) {
                advancePhase(st);
            } else {
                return;
            }
            JSONArray cm = new JSONArray(p.getString("cmds", "[]"));
            if (!ended) cm.put(cmd);       // after a natural end the web page finishes the phase by itself
            p.edit().putString("state", st.toString()).putString("cmds", cm.toString()).apply();

            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            ensureChannel(this);
            Notification n = build(this, st);
            if (!foreground) {
                try {
                    if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                    else startForeground(ID, n);
                    foreground = true;
                } catch (Exception e) { if (nm != null) nm.notify(ID, n); }
            } else if (nm != null) nm.notify(ID, n);
            scheduleEnd(st);
        } catch (Exception ignored) {}
    }

    /** Called by the web page on start-up / resume: returns what the buttons did while it was away ("" = nothing). */
    static String takeSync(Context c) {
        try {
            SharedPreferences p = sp(c);
            JSONArray cm = new JSONArray(p.getString("cmds", "[]"));
            if (cm.length() == 0) return "";
            JSONObject o = new JSONObject();
            o.put("cmds", cm);
            String raw = p.getString("state", "");
            o.put("state", raw != null && raw.length() > 2 ? new JSONObject(raw) : new JSONObject());
            p.edit().putString("cmds", "[]").apply();
            return o.toString();
        } catch (Exception e) { return ""; }
    }

    // ------------------------------------------------------------ notification card
    private static String fa(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            b.append(ch >= '0' && ch <= '9' ? (char) ('۰' + (ch - '0')) : ch);
        }
        return b.toString();
    }

    private static final int PI_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

    private static PendingIntent action(Context c, String act, int rc) {
        return PendingIntent.getBroadcast(c, rc, new Intent(c, TimerActionReceiver.class).setAction(act), PI_FLAGS);
    }

    private static PendingIntent openApp(Context c, String route, int rc) {
        Intent i = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (route != null) i.putExtra("route", route);
        return PendingIntent.getActivity(c, rc, i, PI_FLAGS);
    }

    /** Status text shown as a chip (and in the system header via setSubText). */
    private static String statusOf(JSONObject st) {
        boolean running = st.optBoolean("running", false);
        boolean focus = "focus".equals(st.optString("phase", "focus"));
        boolean ended = !running && st.optLong("secondsLeft", 1) <= 0;
        if (ended) return "✓ تموم شد";
        if (running) return focus ? "● در حال مطالعه" : "● در حال استراحت";
        return "❚❚ متوقف";
    }

    private static void fill(Context c, RemoteViews rv, JSONObject st, boolean big) {
        boolean running = st.optBoolean("running", false);
        boolean focus = "focus".equals(st.optString("phase", "focus"));
        String subject = st.optString("subject", ""), topic = st.optString("topic", "");
        String title = subject.length() > 0 ? subject : (focus ? "جلسه‌ی مطالعه" : "استراحت");
        if (topic.length() > 0) title += " · " + topic;
        rv.setTextViewText(R.id.nt_title, title);
        rv.setTextViewText(R.id.nt_phase, focus ? "زمان باقی‌مانده تا پایان جلسه" : "زمان باقی‌مانده تا پایان استراحت");
        if (running) {
            long endTs = st.optLong("endTs", System.currentTimeMillis() + st.optLong("secondsLeft", 0) * 1000L);
            long base = SystemClock.elapsedRealtime() + (endTs - System.currentTimeMillis());
            rv.setViewVisibility(R.id.nt_chrono, android.view.View.VISIBLE);
            rv.setViewVisibility(R.id.nt_paused, android.view.View.GONE);
            if (Build.VERSION.SDK_INT >= 24) rv.setChronometerCountDown(R.id.nt_chrono, true);
            rv.setChronometer(R.id.nt_chrono, base, null, true);
        } else {
            long s = Math.max(0, st.optLong("secondsLeft", 0));
            rv.setViewVisibility(R.id.nt_chrono, android.view.View.GONE);
            rv.setViewVisibility(R.id.nt_paused, android.view.View.VISIBLE);
            rv.setTextViewText(R.id.nt_paused, String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60));
        }
        int toggleIcon = running ? R.drawable.ic_nt_pause : R.drawable.ic_nt_play;
        if (big) {
            int cycle = st.optInt("cycle", 0);
            rv.setTextViewText(R.id.nt_status, statusOf(st));
            rv.setTextViewText(R.id.nt_session, focus ? fa("جلسه‌ی " + (cycle + 1) + " از 4") : "استراحت کوتاه");
            rv.setImageViewResource(R.id.nt_b_toggle_ic, toggleIcon);
            rv.setTextViewText(R.id.nt_b_toggle_lb, running ? "مکث" : "ادامه");
            rv.setOnClickPendingIntent(R.id.nt_b_toggle, action(c, A_TOGGLE, 11));
            rv.setOnClickPendingIntent(R.id.nt_b_skip, action(c, A_SKIP, 12));
            rv.setOnClickPendingIntent(R.id.nt_b_finish, action(c, A_RESET, 13));
            rv.setOnClickPendingIntent(R.id.nt_b_stats, openApp(c, "stats", 31));
        } else {
            rv.setImageViewResource(R.id.nt_toggle_small, toggleIcon);
            rv.setOnClickPendingIntent(R.id.nt_toggle_small, action(c, A_TOGGLE, 11));
        }
    }

    static Notification build(Context c, JSONObject st) {
        RemoteViews small = new RemoteViews(c.getPackageName(), R.layout.notif_timer_small);
        RemoteViews big = new RemoteViews(c.getPackageName(), R.layout.notif_timer_big);
        fill(c, small, st, false);
        fill(c, big, st, true);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_stat_masir)
                .setColor(0xFFFFC933)
                .setSubText(statusOf(st))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openApp(c, null, 21));
        if (Build.VERSION.SDK_INT >= 26) b.setColorized(true);   /* پس‌زمینه‌ی نارنجی مثل نوتیف‌های رنگی */
        if (Build.VERSION.SDK_INT >= 24) {
            b.setStyle(new Notification.DecoratedCustomViewStyle()).setCustomContentView(small).setCustomBigContentView(big);
        } else {
            b.setContent(small);
        }
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        return b.build();
    }
}

package app.masir;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.RemoteViews;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Native reminders: differential alarm sync, catch-up posting, daily "friend" nudges. */
public final class NotifCenter {
    static final String CHANNEL = "masir_reminders_v2";      // HIGH importance + custom sound
    private static final String OLD_CHANNEL = "masir_reminders";
    private static final int CORAL = 0xFFE8574A;
    private static final int ORANGE = 0xFFFFC933;   // رنگ نوتیفیکیشن‌ها (زرد زعفرانیِ تخت)
    private static final long[] VIBE = new long[]{0, 280, 110, 280, 110, 420};
    private static Bitmap largeIcon;
    private static final Object LOCK = new Object();
    private static final AtomicLong ADHOC = new AtomicLong(1);
    private static final long KEEP_MS = 1209600000L; // 14 days
    private static final int FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

    private NotifCenter() {}

    // ---------- basics ----------
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("masir_native", Context.MODE_PRIVATE);
    }

    static boolean isUserEnabled(Context c) {
        return prefs(c).getBoolean("notif_enabled", true);
    }

    static Uri soundUri(Context c) {
        return Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.masir_chime);
    }

    static void init(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                try { nm.deleteNotificationChannel(OLD_CHANNEL); } catch (Exception ignored) {}
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "یادآوری‌های مسیر", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("یادآوری تکالیف، آزمون‌ها و برنامه‌ی روزانه");
                AudioAttributes aa = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                ch.setSound(soundUri(c), aa);
                ch.enableVibration(true);
                ch.setVibrationPattern(VIBE);
                ch.enableLights(true);
                ch.setLightColor(CORAL);
                ch.setShowBadge(true);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    /** Round dinosaur mascot used as the large notification icon. */
    static Bitmap largeIcon(Context c) {
        if (largeIcon != null) return largeIcon;
        try {
            Bitmap src = BitmapFactory.decodeResource(c.getResources(), R.drawable.dino_red);
            if (src == null) return null;
            int size = 192;
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            p.setColor(0xFFFFF1E4);
            cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
            // fit the mascot's head/shoulders inside the circle
            float scale = (size * 1.18f) / src.getWidth();
            float h = src.getHeight() * scale;
            RectF dst = new RectF(-size * 0.09f, size * 0.02f, -size * 0.09f + src.getWidth() * scale, size * 0.02f + h);
            cv.drawBitmap(src, null, dst, p);
            largeIcon = out;
        } catch (Throwable ignored) {}
        return largeIcon;
    }

    static void requestPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= 33) {
            a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2001);
        }
    }

    static String status(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.areNotificationsEnabled()) return "granted";
        return "denied";
    }

    static void setUserEnabled(Context c, boolean enabled) {
        synchronized (LOCK) {
            prefs(c).edit().putBoolean("notif_enabled", enabled).apply();
            if (!enabled) cancelAllLocked(c);
        }
    }

    // ---------- storage ----------
    private static JSONObject loadAlarms(Context c) {
        try {
            return new JSONObject(prefs(c).getString("alarms", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveAlarms(Context c, JSONObject o) {
        prefs(c).edit().putString("alarms", o.toString()).apply();
    }

    private static List<String> keysOf(JSONObject o) {
        List<String> l = new ArrayList<>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) l.add(it.next());
        return l;
    }

    private static void putRec(Context c, JSONObject all, String key, long ms, String[] tb, boolean posted) {
        try {
            JSONObject r = new JSONObject();
            r.put("ms", ms);
            r.put("t", tb[0]);
            r.put("b", tb[1]);
            r.put("posted", posted);
            all.put(key, r);
        } catch (Exception ignored) {}
    }

    // ---------- alarms ----------
    private static PendingIntent piFor(Context c, String tag) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("app.masir.ALARM:" + tag);
        i.putExtra("tag", tag);
        return PendingIntent.getBroadcast(c, tag.hashCode(), i, FLAGS);
    }

    private static void setAlarmLocked(Context c, String tag, long ms) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = piFor(c, tag);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi);
    }

    private static void cancelAlarmLocked(Context c, String tag) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(piFor(c, tag));
    }

    private static void cancelAllLocked(Context c) {
        JSONObject all = loadAlarms(c);
        for (String k : keysOf(all)) cancelAlarmLocked(c, k);
        saveAlarms(c, new JSONObject());
    }

    static void cancelAll(Context c) {
        synchronized (LOCK) { cancelAllLocked(c); }
    }

    // ---------- posting ----------
    private static String safeTag(String t) {
        if (t == null || t.length() == 0) return "masir";
        if (t.length() > 200) return t.substring(t.length() - 200);
        return t;
    }

    private static CharSequence bold(String t) {
        SpannableString sp = new SpannableString(t);
        sp.setSpan(new StyleSpan(Typeface.BOLD), 0, t.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    private static Notification build(Context c, String title, String body) {
        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(c, 0, open, FLAGS);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL)
                : new Notification.Builder(c);
        if (title == null || title.length() == 0) title = "مسیر";
        if (body == null) body = "";
        /* طرح مینیمال: ظاهر استاندارد سیستم (هم‌رنگ تم روشن/تیره‌ی گوشی، خوانا و تمیز)
           + دایناسور رنگی گرد به‌عنوان آیکن بزرگ؛ بدون کارت رنگیِ سنگین */
        b.setSmallIcon(R.drawable.ic_stat_masir)
                .setColor(ORANGE)
                .setContentTitle(bold(title))
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setAutoCancel(true)
                .setContentIntent(content);
        Bitmap li = largeIcon(c);
        if (li != null) b.setLargeIcon(li);
        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_HIGH)
                    .setSound(soundUri(c))
                    .setVibrate(VIBE)
                    .setLights(ORANGE, 800, 1200);
        }
        return b.build();
    }

    private static boolean postTagged(Context c, String tag, String title, String body) {
        if (!isUserEnabled(c)) return false;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        nm.notify(safeTag(tag), 1, build(c, title, body));
        return true;
    }

    static void postAdHoc(Context c, String title, String body) {
        postTagged(c, "adhoc:" + ADHOC.getAndIncrement(), title, body);
    }

    static String testPost(Context c) {
        if (!isUserEnabled(c)) return "disabled";
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return "no-permission";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
            if (ch != null && ch.getImportance() == NotificationManager.IMPORTANCE_NONE) return "channel-blocked";
        }
        boolean ok = postTagged(c, "test", "🔔 اعلان‌های مسیر فعاله!", "اینجوری یادآوری‌های تکلیف، آزمون و برنامه‌ی روزانه‌ت بهت می‌رسه");
        return ok ? "posted" : "no-permission";
    }

    // ---------- alarm fired / restore ----------
    static void onAlarmFired(Context c, String tag) {
        synchronized (LOCK) {
            JSONObject all = loadAlarms(c);
            JSONObject rec = all.optJSONObject(tag);
            if (rec == null) return;
            try {
                if (!rec.optBoolean("posted", false)) {
                    String t = rec.optString("t", "");
                    String b = rec.optString("b", "");
                    if (postTagged(c, tag, t, b)) {
                        rec.put("posted", true);
                        all.put(tag, rec);
                    }
                }
                if (tag.startsWith("friend:")) rollFriendLocked(c, all, tag, rec);
            } catch (Exception ignored) {}
            saveAlarms(c, all);
        }
    }

    static void restoreAlarms(Context c) {
        if (!isUserEnabled(c)) return;
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            JSONObject all = loadAlarms(c);
            for (String key : keysOf(all)) {
                JSONObject rec = all.optJSONObject(key);
                if (rec == null) continue;
                long ms = rec.optLong("ms", 0);
                if (ms > now) {
                    setAlarmLocked(c, key, ms);
                } else if (key.startsWith("friend:")) {
                    rollFriendLocked(c, all, key, rec);
                    all.remove(key);
                } else if (!rec.optBoolean("posted", false) && ms > now - KEEP_MS) {
                    String t = rec.optString("t", "");
                    String b = rec.optString("b", "");
                    if (postTagged(c, key, t, b)) {
                        try {
                            rec.put("posted", true);
                            all.put(key, rec);
                        } catch (Exception ignored) {}
                    }
                }
            }
            saveAlarms(c, all);
        }
    }

    // ---------- daily "friend" nudges ----------
    private static int[] slotTime(String slot) {
        if ("noon".equals(slot)) return new int[]{12, 30};
        if ("eve".equals(slot)) return new int[]{17, 0};
        return new int[]{20, 30};
    }

    private static void rollFriendLocked(Context c, JSONObject all, String tag, JSONObject rec) {
        String slot = tag.substring(tag.lastIndexOf(':') + 1);
        int[] hm = slotTime(slot);
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hm[0]);
        cal.set(Calendar.MINUTE, hm[1]);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1);
        long next = cal.getTimeInMillis();
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(next));
        String key = "friend:" + date + ":" + slot;
        if (all.optJSONObject(key) != null) return;
        String title;
        String body;
        if ("noon".equals(slot)) {
            title = "📚 مدرسه چطور بود؟";
            body = "وقتشه بری سراغ درس — برنامه‌ی امروزت توی مسیر منتظرته";
        } else if ("eve".equals(slot)) {
            title = "⏰ وقت مطالعه‌ست!";
            body = "یه نگاه به برنامه‌ی امروزت بنداز و شروع کن";
        } else {
            title = "🌙 شب بخیر!";
            body = "اگه چیزی از برنامه‌ی امروز مونده، یه شروع کوچیک هم حسابه";
        }
        setAlarmLocked(c, key, next);
        putRec(c, all, key, next, new String[]{title, body}, false);
    }

    static long nextFriendAlarmMs(Context c) {
        synchronized (LOCK) {
            JSONObject all = loadAlarms(c);
            long now = System.currentTimeMillis();
            long best = -1;
            for (String k : keysOf(all)) {
                if (!k.startsWith("friend:")) continue;
                JSONObject r = all.optJSONObject(k);
                if (r == null) continue;
                long ms = r.optLong("ms", 0);
                if (ms > now && (best < 0 || ms < best)) best = ms;
            }
            return best;
        }
    }

    // ---------- differential sync from the web app ----------
    static void syncAlarms(Context c, String json) {
        if (!isUserEnabled(c)) return;
        Map<String, long[]> desired = new HashMap<>();
        Map<String, String[]> texts = new HashMap<>();
        try {
            JSONArray arr = new JSONArray(json == null ? "[]" : json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String tag = o.optString("tag");
                long ms = o.optLong("ms", 0);
                if (tag == null || tag.length() == 0 || ms <= 0) continue;
                desired.put(tag, new long[]{ms});
                texts.put(tag, new String[]{o.optString("t", ""), o.optString("b", "")});
            }
        } catch (Exception e) {
            return;
        }
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            JSONObject all = loadAlarms(c);

            // drop alarms the app no longer wants
            List<String> gone = new ArrayList<>();
            for (String k : keysOf(all)) {
                if (!desired.containsKey(k)) {
                    cancelAlarmLocked(c, k);
                    gone.add(k);
                }
            }
            for (String k : gone) all.remove(k);

            for (Map.Entry<String, long[]> e : desired.entrySet()) {
                String tag = e.getKey();
                long ms = e.getValue()[0];
                String[] tb = texts.get(tag);
                JSONObject ex = all.optJSONObject(tag);
                try {
                    if (ex != null && ex.optLong("ms", 0) == ms) {
                        // unchanged time: never cancel; just refresh text / catch up
                        boolean changed = false;
                        if (!tb[0].equals(ex.optString("t", "")) || !tb[1].equals(ex.optString("b", ""))) {
                            ex.put("t", tb[0]);
                            ex.put("b", tb[1]);
                            changed = true;
                        }
                        if (!ex.optBoolean("posted", false) && ms <= now) {
                            if (postTagged(c, tag, tb[0], tb[1])) {
                                ex.put("posted", true);
                                changed = true;
                            }
                        }
                        if (changed) all.put(tag, ex);
                        continue;
                    }
                    if (ex != null) cancelAlarmLocked(c, tag);
                    if (ms > now) {
                        setAlarmLocked(c, tag, ms);
                        putRec(c, all, tag, ms, tb, false);
                    } else {
                        boolean posted = postTagged(c, tag, tb[0], tb[1]);
                        putRec(c, all, tag, ms, tb, posted);
                    }
                } catch (Exception ignored) {}
            }

            // sweep old delivered records
            List<String> old = new ArrayList<>();
            for (String k : keysOf(all)) {
                JSONObject r = all.optJSONObject(k);
                if (r != null && r.optBoolean("posted", false) && r.optLong("ms", 0) < now - KEEP_MS) old.add(k);
            }
            for (String k : old) all.remove(k);
            saveAlarms(c, all);
        }
    }
}

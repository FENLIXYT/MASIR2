package app.masir;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Daily coach: once a day, at the chosen time, sends a hidden request to the AI gateway with the
 * student's latest digest (saved by the web app) and posts the dinosaur's reply as a notification.
 * The same message is shown inside the app (dashboard bubble). The user never chats with the AI.
 */
public class CoachWorker extends Worker {
    private static final String TAG = "MasirCoach";
    static final String PREFS = "masir_coach";
    private static final String WORK = "masir_coach_daily";

    public CoachWorker(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()); }

    /** hour < 0 cancels. */
    static void schedule(Context c, int hour, int minute) {
        SharedPreferences sp = prefs(c);
        sp.edit().putInt("hour", hour).putInt("minute", minute).apply();
        WorkManager wm = WorkManager.getInstance(c);
        if (hour < 0) { wm.cancelUniqueWork(WORK); return; }

        Calendar now = Calendar.getInstance();
        Calendar t = (Calendar) now.clone();
        t.set(Calendar.HOUR_OF_DAY, hour); t.set(Calendar.MINUTE, minute); t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
        long delay;
        if (t.getTimeInMillis() <= now.getTimeInMillis()) {
            boolean missing = !today().equals(sp.getString("msgDate", ""));
            boolean recent = now.getTimeInMillis() - t.getTimeInMillis() < 4L * 3600000L;
            if (missing && recent && sp.getInt("tries_" + today(), 0) < 3) {
                delay = 60000L;                                   // today's message is still missing → try soon
            } else {
                t.add(Calendar.DAY_OF_YEAR, 1);
                delay = t.getTimeInMillis() - now.getTimeInMillis();
            }
        } else {
            delay = t.getTimeInMillis() - now.getTimeInMillis();
        }
        Constraints cons = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        OneTimeWorkRequest req = new OneTimeWorkRequest.Builder(CoachWorker.class)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setConstraints(cons)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES)
                .build();
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context c = getApplicationContext();
        SharedPreferences sp = prefs(c);
        try {
            if (sp.getInt("hour", -1) >= 0 && !today().equals(sp.getString("msgDate", ""))) {
                sp.edit().putInt("tries_" + today(), sp.getInt("tries_" + today(), 0) + 1).apply();
                JSONObject msg = generate(sp);
                msg.put("date", today());
                sp.edit().putString("message", msg.toString()).putString("msgDate", today()).apply();
                NotifCenter.init(c);
                NotifCenter.postAdHoc(c, "🦖 " + msg.optString("title", "پیام امروز"), msg.optString("body", ""));
            }
        } catch (Throwable t) {
            Log.e(TAG, "coach failed", t);
        }
        schedule(c, sp.getInt("hour", -1), sp.getInt("minute", 0));   // next run (tomorrow, or soon if still missing)
        return Result.success();
    }

    // ---------------------------------------------------------------- generation
    private JSONObject generate(SharedPreferences sp) throws Exception {
        JSONObject digest = new JSONObject(sp.getString("digest", "{}"));
        try {
            JSONObject ai = new JSONObject(sp.getString("ai", "{}"));
            String endpoint = ai.optString("endpoint", "");
            String key = ai.optString("key", "");
            String system = ai.optString("system", "");
            JSONArray models = ai.optJSONArray("models");
            if (endpoint.length() > 0 && system.length() > 0 && models != null && models.length() > 0) {
                String note = today().equals(digest.optString("date")) ? "" :
                        "\n(توجه: آخرین داده‌ی ذخیره‌شده مربوط به " + digest.optString("date", "چند روز پیش") + " است؛ امروز برنامه باز نشده. سرزنش نکن.)";
                String user = "داده‌های امروز دانش‌آموز (JSON):\n" + digest.toString() + note + "\n\nفقط JSON خواسته‌شده را بده.";
                Exception last = null;
                for (int i = 0; i < models.length(); i++) {
                    try {
                        JSONObject m = callAi(endpoint + models.getString(i) + ":generateContent", key, system, user);
                        m.put("source", "ai");
                        return m;
                    } catch (Exception e) { last = e; Log.w(TAG, "model " + i + " failed: " + e.getMessage()); }
                }
                if (last != null) Log.w(TAG, "all models failed → local fallback");
            }
        } catch (Exception e) { Log.w(TAG, "ai config problem", e); }
        return localFallback(digest);
    }

    private JSONObject callAi(String url, String key, String system, String user) throws Exception {
        HttpURLConnection cn = (HttpURLConnection) new URL(url).openConnection();
        try {
            cn.setRequestMethod("POST");
            cn.setConnectTimeout(15000);
            cn.setReadTimeout(40000);
            cn.setDoOutput(true);
            cn.setRequestProperty("Content-Type", "application/json");
            cn.setRequestProperty("x-goog-api-key", key);
            JSONObject body = new JSONObject();
            body.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))));
            body.put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", user)))));
            body.put("generationConfig", new JSONObject().put("temperature", 0.85).put("maxOutputTokens", 700)
                    .put("responseMimeType", "application/json"));
            OutputStream os = cn.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            int code = cn.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = cn.getInputStream();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            r.close();
            JSONObject resp = new JSONObject(sb.toString());
            JSONArray parts = resp.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) text.append(parts.getJSONObject(i).optString("text", "")).append('\n');
            return parse(text.toString());
        } finally {
            cn.disconnect();
        }
    }

    private static JSONObject parse(String text) throws Exception {
        text = text.replace("```json", "").replace("```", "").trim();
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) throw new Exception("no json");
        JSONObject o = new JSONObject(text.substring(a, b + 1));
        String body = o.optString("body", "");
        if (body.length() < 10) throw new Exception("empty body");
        JSONObject out = new JSONObject();
        out.put("title", clip(o.optString("title", "پیام امروز"), 60));
        out.put("body", clip(body, 520));
        return out;
    }

    private static String clip(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }

    /** Warm, data-aware message when the gateway is unreachable. */
    private JSONObject localFallback(JSONObject d) throws Exception {
        String name = d.optString("name", "دوست من");
        boolean fresh = today().equals(d.optString("date"));
        int t = fresh ? d.optInt("todayMin", 0) : 0;
        int goal = Math.max(30, d.optInt("dailyTargetMin", 180));
        double pct = (double) t / goal;
        String step;
        JSONObject hw = d.optJSONObject("homework");
        JSONArray ex = d.optJSONArray("exams");
        if (hw != null && hw.optInt("overdue", 0) > 0) step = "فردا اول از همه سراغ تکلیف عقب‌افتاده برو؛ ده دقیقه شروع کنی بقیه‌اش راحت‌تر می‌شه.";
        else if (ex != null && ex.length() > 0 && ex.getJSONObject(0).optInt("inDays", 99) <= 7)
            step = "آزمون " + ex.getJSONObject(0).optString("subject", "") + " نزدیکه؛ فردا یه جلسه‌ی ۲۵ دقیقه‌ای فقط برای همون بذار.";
        else step = "فردا فقط اولین جلسه‌ی ۲۵ دقیقه‌ای رو شروع کن؛ بقیه‌ی روز خودش جلو می‌ره.";
        String title, body;
        if (!fresh) { title = "دلم برات تنگ شد 💛"; body = name + "، چند روزه ندیدمت. اشکالی نداره، هر وقت آماده بودی با یه شروع کوچیک برگرد. " + step; }
        else if (pct >= 1) { title = name + "، امروز عالی بودی! 🌟"; body = "هدف امروزت رو گرفتی. مغز بعد از تلاش خوب، موقع خواب مطالب رو تثبیت می‌کنه، پس امشب کامل بخواب. " + step; }
        else if (pct >= 0.5) { title = "کارت درست بود، " + name + " 👏"; body = "بیشتر از نصف هدفت رو رفتی. پیوستگی از شدت مهم‌تره و لازم نیست هر روز بی‌نقص باشه. " + step; }
        else if (t > 0) { title = "همین‌که شروع کردی ارزش داره"; body = name + "، روزهای کم‌انرژی برای همه پیش میاد و نشونه‌ی ضعف نیست. ذهن با شروع‌های کوچیک گرم می‌شه. " + step; }
        else { title = "امروز سخت بود؟ اشکالی نداره 💛"; body = name + "، خودت رو سرزنش نکن؛ استراحتم جزو یادگیریه. اگه چند روزه خستگی سنگین داری، با یه نفر مورد اعتماد حرف بزن. " + step; }
        return new JSONObject().put("title", title).put("body", body).put("source", "local");
    }
}

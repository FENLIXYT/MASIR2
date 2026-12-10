package app.masir;

import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** window.AndroidBridge exposed to the web app. */
public class Bridge {
    private final MainActivity activity;

    Bridge(MainActivity activity) {
        this.activity = activity;
    }

    // ---------- notifications ----------
    @JavascriptInterface public void notify(String title, String body) {
        NotifCenter.postAdHoc(activity, title, body == null ? "" : body);
    }
    @JavascriptInterface public void syncAlarms(String json) { NotifCenter.syncAlarms(activity, json); }
    @JavascriptInterface public void setNotifEnabled(boolean on) { NotifCenter.setUserEnabled(activity, on); }
    @JavascriptInterface public void cancelAllAlarms() { NotifCenter.cancelAll(activity); }
    @JavascriptInterface public String notifStatus() { return NotifCenter.status(activity); }
    @JavascriptInterface public String testNotification() { return NotifCenter.testPost(activity); }

    @JavascriptInterface public void requestNotifPermission() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() { NotifCenter.requestPermission(activity); }
        });
    }

    @JavascriptInterface public String nextFriendAlarm() {
        try {
            return String.valueOf(NotifCenter.nextFriendAlarmMs(activity));
        } catch (Exception e) {
            return "-1";
        }
    }

    @JavascriptInterface public void openNotifSettings() {
        Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
        i.putExtra("android.provider.extra.APP_PACKAGE", activity.getPackageName());
        activity.startActivity(i);
    }

    @JavascriptInterface public boolean requestBatteryExemption() {
        try {
            Intent i = new Intent("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS");
            i.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- files ----------
    @JavascriptInterface public String saveDataFile(String dataUrl, String mime) {
        return saveInternal(dataUrl, mime, null);
    }

    @JavascriptInterface public String saveNamedFile(String dataUrl, String mime, String name) {
        String clean = null;
        if (name != null) {
            clean = name.replaceAll("[^A-Za-z0-9._-]", "-");
            if (clean.length() > 80) clean = clean.substring(0, 80);
            if (clean.isEmpty() || clean.startsWith(".")) clean = null;
        }
        return saveInternal(dataUrl, mime, clean);
    }

    private static String extFor(String mime) {
        if (mime == null) return ".bin";
        mime = mime.trim().toLowerCase(Locale.US);
        if (mime.contains("json")) return ".json";
        if (mime.contains("csv")) return ".csv";
        if (mime.contains("text/plain")) return ".txt";
        if (mime.contains("html")) return ".html";
        return ".bin";
    }

    private String saveInternal(String data, String mime, String name) {
        try {
            if (data == null || !data.startsWith("data:")) throw new Exception("bad data");
            int comma = data.indexOf(',');
            if (comma < 5) comma = data.length();
            String header = data.substring(5, comma);
            String payload = comma < data.length() ? data.substring(comma + 1) : "";
            byte[] bytes = header.contains("base64")
                    ? Base64.decode(payload, Base64.NO_WRAP)
                    : payload.getBytes("UTF-8");

            String ext;
            if (mime == null) ext = extFor("");
            else if (mime.contains("charset")) ext = extFor(mime.split(";")[0]);
            else ext = extFor(mime);

            final String fileName = name != null ? name
                    : "masir-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ext;

            Uri uri;
            OutputStream out;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE,
                        (mime == null || mime.isEmpty()) ? "application/octet-stream" : mime);
                uri = activity.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("insert failed");
                out = activity.getContentResolver().openOutputStream(uri);
            } else {
                File dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = activity.getFilesDir();
                File f = new File(dir, fileName);
                uri = Uri.fromFile(f);
                out = new FileOutputStream(f);
            }
            if (out == null) throw new Exception("stream failed");
            out.write(bytes);
            out.close();

            final String named = name;
            final Uri saved = uri;
            activity.runOnUiThread(new Runnable() {
                @Override public void run() {
                    String msg = (named != null ? "فایل ذخیره شد در دانلودها: " : "فایل پشتیبان ذخیره شد: ")
                            + saved.getLastPathSegment();
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                }
            });
            return fileName;
        } catch (Exception e) {
            activity.runOnUiThread(new Runnable() {
                @Override public void run() {
                    Toast.makeText(activity, "ذخیره فایل ناموفق بود", Toast.LENGTH_SHORT).show();
                }
            });
            return "";
        }
    }

    // ---------- app lifecycle / daily coach / timer notification ----------
    @JavascriptInterface public void appReady() {
        activity.runOnUiThread(new Runnable() { @Override public void run() { activity.hideSplash(); } });
    }

    @JavascriptInterface public void saveDigest(String json) {
        CoachWorker.prefs(activity).edit().putString("digest", json == null ? "{}" : json).apply();
    }

    @JavascriptInterface public void saveAiConfig(String json) {
        CoachWorker.prefs(activity).edit().putString("ai", json == null ? "{}" : json).apply();
    }

    @JavascriptInterface public void scheduleCoach(int hour, int minute) {
        CoachWorker.schedule(activity.getApplicationContext(), hour, minute);
    }

    @JavascriptInterface public String getCoachMessage() {
        return CoachWorker.prefs(activity).getString("message", "");
    }

    @JavascriptInterface public void saveCoachMessage(String json) {
        try {
            JSONObject o = new JSONObject(json);
            CoachWorker.prefs(activity).edit().putString("message", json).putString("msgDate", o.optString("date", "")).apply();
        } catch (Exception ignored) {}
    }

    @JavascriptInterface public void timerUpdate(String json) { TimerService.update(activity.getApplicationContext(), json); }

    @JavascriptInterface public String takeTimerSync() { return TimerService.takeSync(activity); }

    @JavascriptInterface public String takeTimerCommand() {
        android.content.SharedPreferences sp = activity.getSharedPreferences("masir_timer", android.content.Context.MODE_PRIVATE);
        String c = sp.getString("cmd", "");
        if (c.length() > 0) sp.edit().remove("cmd").apply();
        return c;
    }

    // ---------- account (new) ----------
    /** Returns account info as JSON, or "" if nobody is signed in:
     *  {uid, email, name, provider("google"|"email"), createdAt(ms), lastSignIn(ms)} */
    @JavascriptInterface public String getUser() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return "";
        try {
            String provider = "email";
            for (com.google.firebase.auth.UserInfo ui : u.getProviderData()) {
                if ("google.com".equals(ui.getProviderId())) provider = "google";
            }
            JSONObject o = new JSONObject();
            o.put("uid", u.getUid());
            o.put("email", u.getEmail() == null ? "" : u.getEmail());
            o.put("name", u.getDisplayName() == null ? "" : u.getDisplayName());
            o.put("provider", provider);
            if (u.getMetadata() != null) {
                o.put("createdAt", u.getMetadata().getCreationTimestamp());
                o.put("lastSignIn", u.getMetadata().getLastSignInTimestamp());
            }
            return o.toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------- cloud (per-account data) ----------
    @JavascriptInterface public void cloudPull() { CloudSync.pull(activity); }

    @JavascriptInterface public void cloudPush(String json, String ts) {
        long t;
        try { t = Long.parseLong(ts); } catch (Exception e) { t = System.currentTimeMillis(); }
        CloudSync.push(activity, json, t);
    }

    @JavascriptInterface public void signOut() {
        activity.runOnUiThread(new Runnable() {
            @Override public void run() {
                FirebaseAuth.getInstance().signOut();
                GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                        .requestIdToken(LoginActivity.WEB_CLIENT_ID)
                        .requestEmail()
                        .build();
                GoogleSignIn.getClient(activity, gso).signOut();
                activity.startActivity(new Intent(activity, LoginActivity.class));
                activity.finish();
            }
        });
    }
}

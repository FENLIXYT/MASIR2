package app.masir;

import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.android.gms.tasks.OnCompleteListener;
import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-account cloud copy of the app data.
 * Firestore path: users/{uid}/data/app  ->  { data: <json string>, ts: <ms>, size, device, updatedAt }
 * Results are delivered to the web app via window.__masirCloud.onPull / onPush.
 */
final class CloudSync {
    private static final String TAG = "MasirCloud";
    private static final int MAX_CHARS = 950000;   // Firestore document limit is 1 MiB

    private CloudSync() {}

    private static DocumentReference doc() {
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) return null;
        return FirebaseFirestore.getInstance()
                .collection("users").document(u.getUid())
                .collection("data").document("app");
    }

    private static void toJs(final MainActivity a, final String fn, final JSONObject payload) {
        final String js = "window.__masirCloud&&window.__masirCloud." + fn + "(" + JSONObject.quote(payload.toString()) + ")";
        a.runOnUiThread(new Runnable() {
            @Override public void run() {
                if (a.getWebView() != null) a.getWebView().evaluateJavascript(js, null);
            }
        });
    }

    private static JSONObject res(boolean ok, String err) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", ok);
            if (err != null) o.put("error", err);
        } catch (Exception ignored) {}
        return o;
    }

    static void pull(final MainActivity a) {
        DocumentReference d = doc();
        if (d == null) { toJs(a, "onPull", res(false, "no_user")); return; }
        d.get().addOnCompleteListener(new OnCompleteListener<DocumentSnapshot>() {
            @Override public void onComplete(@NonNull Task<DocumentSnapshot> t) {
                if (!t.isSuccessful()) {
                    Exception e = t.getException();
                    Log.e(TAG, "pull failed", e);
                    toJs(a, "onPull", res(false, e == null ? "unknown" : e.getMessage()));
                    return;
                }
                DocumentSnapshot s = t.getResult();
                JSONObject o = res(true, null);
                try {
                    if (s != null && s.exists()) {
                        o.put("exists", true);
                        Long ts = s.getLong("ts");
                        o.put("ts", ts == null ? 0 : ts);
                        String data = s.getString("data");
                        o.put("data", data == null ? "" : data);
                    } else {
                        o.put("exists", false);
                    }
                } catch (Exception ignored) {}
                toJs(a, "onPull", o);
            }
        });
    }

    static void push(final MainActivity a, String json, long ts) {
        DocumentReference d = doc();
        if (d == null) { toJs(a, "onPush", res(false, "no_user")); return; }
        if (json == null || json.length() == 0 || json.length() > MAX_CHARS) {
            toJs(a, "onPush", res(false, json == null || json.length() == 0 ? "empty" : "too_big"));
            return;
        }
        Map<String, Object> m = new HashMap<>();
        m.put("data", json);
        m.put("ts", ts);
        m.put("size", json.length());
        m.put("device", Build.MODEL == null ? "android" : Build.MODEL);
        m.put("updatedAt", FieldValue.serverTimestamp());
        final long sentTs = ts;
        d.set(m).addOnCompleteListener(new OnCompleteListener<Void>() {
            @Override public void onComplete(@NonNull Task<Void> t) {
                if (t.isSuccessful()) {
                    JSONObject o = res(true, null);
                    try { o.put("ts", sentTs); } catch (Exception ignored) {}
                    toJs(a, "onPush", o);
                } else {
                    Exception e = t.getException();
                    Log.e(TAG, "push failed", e);
                    toJs(a, "onPush", res(false, e == null ? "unknown" : e.getMessage()));
                }
            }
        });
    }
}

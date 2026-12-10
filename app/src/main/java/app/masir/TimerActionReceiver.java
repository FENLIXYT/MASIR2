package app.masir;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Buttons on the timer notification: toggle (pause/resume) / skip / reset. */
public class TimerActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (a == null) return;
        String cmd = a.endsWith("TOGGLE") ? "toggle" : a.endsWith("SKIP") ? "skip" : a.endsWith("RESET") ? "reset" : null;
        if (cmd == null) return;

        // App on screen: the web page owns the timer.
        final MainActivity m = MainActivity.instance();
        if (m != null && m.getWebView() != null && MainActivity.isForeground()) {
            final String js = "window.__masirTimerCmd&&window.__masirTimerCmd('" + cmd + "')";
            m.runOnUiThread(new Runnable() {
                @Override public void run() { m.getWebView().evaluateJavascript(js, null); }
            });
            return;
        }

        // App closed or in the background: the service acts on its own card (Android 10+ forbids opening the
        // app from here, and the old fallback just left a dead card). The web page catches up on next open.
        TimerService s = TimerService.instance();
        if (s != null) {
            s.command(cmd);
        } else {
            context.getSharedPreferences("masir_timer", Context.MODE_PRIVATE).edit().remove("state").putString("cmds", "[]").apply();
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(TimerService.ID);
        }
    }
}

package app.masir;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent == null ? null : intent.getAction();
        if (a == null) return;
        if (a.equals("android.intent.action.BOOT_COMPLETED")
                || a.equals("android.intent.action.MY_PACKAGE_REPLACED")
                || a.equals("android.intent.action.TIME_SET")
                || a.equals("android.intent.action.TIMEZONE_CHANGED")) {
            NotifCenter.restoreAlarms(context);
        }
    }
}

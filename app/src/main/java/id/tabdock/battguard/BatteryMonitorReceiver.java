package id.tabdock.battguard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Manifest-registered receiver for power plug/unplug and boot events only.
 */
public class BatteryMonitorReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
            BatteryPolicy.onPowerConnected(context);
        } else if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
            BatteryPolicy.onPowerDisconnected(context);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            BatteryPolicy.onBootCompleted(context);
        }
    }
}

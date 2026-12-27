package id.tabdock.battguard;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;

/**
 * Passive, zero-polling, anti-crash Charge Guard listener (v2.77 pattern).
 * Registers ACTION_BATTERY_CHANGED + USB_STATE once when !registered and returns START_NOT_STICKY.
 * NEVER calls BatteryPolicy.onBatteryChanged() from onStartCommand() to avoid recursive startService loops.
 */
public class BatteryGuardService extends Service {

    private static final String ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE";
    private boolean registered = false;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (ACTION_USB_STATE.equals(act)) {
                boolean connected = intent.getBooleanExtra("connected", false);
                if (connected) {
                    BatteryPolicy.onUsbConnected(context);
                } else {
                    BatteryPolicy.onUsbDisconnected(context);
                }
            } else {
                BatteryPolicy.onBatteryChanged(context, intent);
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (BatteryPolicy.getChargeLimit(this) <= 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!registered) {
            try {
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_BATTERY_CHANGED);
                f.addAction(ACTION_USB_STATE);
                registerReceiver(receiver, f);
                registered = true;
            } catch (Throwable ignored) {}
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (registered) {
            try { unregisterReceiver(receiver); } catch (Throwable ignored) {}
            registered = false;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

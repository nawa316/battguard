package id.tabdock.battguard;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;

/**
 * Zero-polling, event-driven, anti-crash Charge Guard listener (v2.78 pattern).
 * - Uses volatile sGuardRunning flag in BatteryPolicy to prevent redundant startService/stopService calls.
 * - NEVER calls BatteryPolicy.onBatteryChanged() from onStartCommand().
 * - Returns START_STICKY only while charging or while IC cutoff is active (so auto 2% top-up survives LMK).
 * - Immediately stops itself with START_NOT_STICKY when unplugged (0% CPU & battery).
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
    public void onCreate() {
        super.onCreate();
        BatteryPolicy.setGuardRunning(true);
    }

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
        BatteryPolicy.Snapshot snap = BatteryPolicy.readSnapshot(this, null);
        if (snap.isCharging || BatteryPolicy.isHwCutoffActive(this) || BatteryPolicy.isKernelSlateActive()) {
            return START_STICKY;
        }
        stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        BatteryPolicy.setGuardRunning(false);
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

package id.tabdock.battguard;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;

/**
 * Zero-polling, event-driven Charge Guard listener.
 * Uses no wakelocks, no timers, no polling threads.
 * Returns START_STICKY only while charging, hw_cutoff_active, or charging_cycle_active;
 * immediately stops itself with START_NOT_STICKY when unplugged (0% CPU & battery).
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
                Intent sticky = registerReceiver(receiver, f);
                registered = true;
                if (sticky != null) {
                    BatteryPolicy.onBatteryChanged(this, sticky);
                }
            } catch (Throwable ignored) {}
        } else {
            Intent sticky = BatteryPolicy.readStickyBatteryIntent(this);
            if (sticky != null) {
                BatteryPolicy.onBatteryChanged(this, sticky);
            }
        }

        BatteryPolicy.Snapshot snap = BatteryPolicy.readSnapshot(this, null);
        if (snap.isCharging
                || BatteryPolicy.isHwCutoffActive(this)
                || BatteryPolicy.isChargingCycleActive(this)) {
            return START_STICKY;
        }
        stopSelf();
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

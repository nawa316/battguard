package id.tabdock.battguard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;

public class BatteryControlService extends Service {

    public static final String PREFS = "battguard_prefs";
    public static final String KEY_AUTO = "auto_enabled";
    public static final String KEY_UPPER = "upper_limit";
    public static final String KEY_LOWER = "lower_limit";
    public static final String ACTION_UPDATE = "id.tabdock.battguard.ACTION_UPDATE";
    private static final String CHANNEL_ID = "battguard_channel";
    private static final int NOTIF_ID = 1001;

    private HandlerThread workerThread;
    private Handler workerHandler;
    private boolean running = false;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            scheduleCheck(200);
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            evaluateAndApply();
            workerHandler.postDelayed(this, 8000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("BattGuard aktif..."));

        workerThread = new HandlerThread("BattGuardWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        running = true;

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        registerReceiver(batteryReceiver, filter);

        scheduleCheck(100);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        scheduleCheck(100);
        return START_STICKY;
    }

    private void scheduleCheck(long delayMs) {
        if (workerHandler != null) {
            workerHandler.removeCallbacks(pollTask);
            workerHandler.postDelayed(pollTask, delayMs);
        }
    }

    private void evaluateAndApply() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean autoEnabled = sp.getBoolean(KEY_AUTO, true);
        int upper = sp.getInt(KEY_UPPER, 80);
        int lower = sp.getInt(KEY_LOWER, 40);

        SysfsBattery.Info info = SysfsBattery.readInfo(this);

        if (autoEnabled && info.capacity >= 0) {
            if (!info.plugged) {
                // If cable was physically disconnected while slate_mode=1, reset to 0 so next plug works immediately.
                // Note: On some Samsung kernels, slate_mode=1 makes online=0 while cable is still plugged.
                // So we only force-reset if capacity dropped to/below lower limit, OR if unplugged AND capacity < upper - 2.
                if (info.slateMode == 1 && info.capacity <= lower) {
                    SysfsBattery.setSlateMode(false);
                    info = SysfsBattery.readInfo(this);
                }
            } else {
                if (info.capacity >= upper && info.slateMode == 0) {
                    SysfsBattery.setSlateMode(true);
                    info = SysfsBattery.readInfo(this);
                } else if (info.capacity <= lower && info.slateMode == 1) {
                    SysfsBattery.setSlateMode(false);
                    info = SysfsBattery.readInfo(this);
                }
            }
        }

        SysfsBattery.writeSharedState(info, autoEnabled, upper, lower);

        String modeText = autoEnabled ? ("Batas " + lower + "%-" + upper + "%") : "Manual";
        String notifText = info.capacity + "% • " + String.format("%.1f°C", info.tempC) + " • " + info.stateLabel + " (" + modeText + ")";
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(notifText));
        }

        Intent update = new Intent(ACTION_UPDATE);
        update.setPackage(getPackageName());
        sendBroadcast(update);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "BattGuard Service", NotificationManager.IMPORTANCE_LOW
            );
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);

        return builder
            .setContentTitle("BattGuard")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
        if (workerHandler != null) workerHandler.removeCallbacksAndMessages(null);
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

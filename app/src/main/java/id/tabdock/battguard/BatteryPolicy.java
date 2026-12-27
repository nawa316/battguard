package id.tabdock.battguard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;
import android.os.Vibrator;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;

/**
 * Lightweight, 0%-polling, event-driven battery charge limiter for rooted Samsung tablets
 * (hardware-verified on SM-P355 max77849-charger via /sys/class/power_supply/battery/batt_slate_mode).
 *
 * Modeled after the proven ipod-launcher BatteryPolicy architecture:
 * - Strict hysteresis (startLimit -> stopLimit) with charging_cycle_active
 * - 8-second synthetic ACTION_POWER_DISCONNECTED guard when batt_slate_mode=1 cuts VBUS
 * - Never writes 0 to batt_slate_mode while unplugged (avoids fake "Charging (USB)" quirk)
 * - Persistent single `su` shell for writes (zero repeated Magisk toast spam)
 * - Exports lightweight JSON state for DockHome companion launcher on state transitions
 */
public final class BatteryPolicy {

    private static final String PREFS_BAT = "battery_policy_prefs";

    private static final String KEY_CHARGE_LIMIT = "charge_limit_pct";
    private static final String KEY_CHARGE_RESUME = "charge_resume_pct";
    private static final String KEY_HW_CUTOFF_ENABLED = "hw_cutoff_enabled";
    private static final String KEY_HW_CUTOFF_ACTIVE = "hw_cutoff_active";
    private static final String KEY_HW_CUTOFF_TS = "hw_cutoff_ts";
    private static final String KEY_HW_CUTOFF_LEVEL = "hw_cutoff_level";
    private static final String KEY_CHARGING_CYCLE = "charging_cycle_active";
    private static final String KEY_ALERT_FIRED = "charge_alert_fired";
    private static final String KEY_WAS_CHARGING = "was_charging";
    private static final String KEY_UNPLUG_ELAPSED = "unplug_elapsed_ms";
    private static final String KEY_UNPLUG_WALL = "unplug_wall_ms";
    private static final String KEY_UNPLUG_LEVEL = "unplug_level";
    private static final String KEY_LAST_FULL_WALL = "last_full_wall_ms";

    public static final String ACTION_STATE_CHANGED = "id.tabdock.battguard.BATTERY_POLICY_STATE";

    public static final String SLATE_MODE_PATH = "/sys/class/power_supply/battery/batt_slate_mode";
    private static final String CURRENT_NOW_PATH = "/sys/class/power_supply/battery/current_now";
    private static final String SHARED_STATE_PATH = "/data/local/tmp/battguard_state.json";
    private static final String CHANNEL_ALERT_ID = "battguard_alerts";
    private static final int NOTIF_CHARGE_LIMIT_ID = 42080;

    private static final Object SU_LOCK = new Object();
    private static Process suProcess;
    private static BufferedWriter suIn;
    private static BufferedReader suOut;

    public static class Snapshot {
        public int level = -1;
        public int status = BatteryManager.BATTERY_STATUS_UNKNOWN;
        public int plugged = 0;
        public int health = BatteryManager.BATTERY_HEALTH_UNKNOWN;
        public int voltageMv = 0;
        public float tempC = 0f;
        public int currentMa = Integer.MIN_VALUE;
        public String tech = "Li-ion";
        public boolean isCharging = false;
        public boolean isFull = false;
        public boolean slateModeActive = false;
    }

    private static SharedPreferences batPrefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_BAT, Context.MODE_PRIVATE);
    }

    public static boolean isRootBinaryPresent() {
        String[] paths = new String[]{"/sbin/su", "/su/bin/su", "/system/xbin/su", "/system/bin/su"};
        for (String p : paths) {
            if (new File(p).exists()) return true;
        }
        return false;
    }

    public static int getChargeLimit(Context ctx) {
        return batPrefs(ctx).getInt(KEY_CHARGE_LIMIT, 80);
    }

    public static int getChargeResumeLimit(Context ctx) {
        int stop = getChargeLimit(ctx);
        int saved = batPrefs(ctx).getInt(KEY_CHARGE_RESUME, 60);
        if (stop <= 0) return saved;
        int maxAllowed = Math.max(20, stop - 5);
        return Math.min(saved, maxAllowed);
    }

    public static int cycleChargeLimit(Context ctx) {
        int[] steps = new int[]{0, 70, 75, 80, 85, 90, 95};
        int cur = getChargeLimit(ctx);
        int next = steps[0];
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] == cur) {
                next = steps[(i + 1) % steps.length];
                break;
            }
        }
        setChargeLimit(ctx, next);
        return next;
    }

    public static int cycleChargeResumeLimit(Context ctx) {
        int stop = getChargeLimit(ctx);
        int maxAllowed = stop > 0 ? Math.max(20, stop - 5) : 85;
        int[] steps = new int[]{40, 50, 60, 65, 70, 75, 80, 85};
        int cur = getChargeResumeLimit(ctx);
        int next = steps[0];
        for (int s : steps) {
            if (s > cur && s <= maxAllowed) {
                next = s;
                break;
            }
        }
        if (next > maxAllowed) next = Math.min(steps[0], maxAllowed);
        setChargeResumeLimit(ctx, next);
        return next;
    }

    public static void setChargeResumeLimit(Context ctx, int pct) {
        int stop = getChargeLimit(ctx);
        int clamped = stop > 0 ? Math.min(pct, Math.max(20, stop - 5)) : pct;
        batPrefs(ctx).edit().putInt(KEY_CHARGE_RESUME, clamped).apply();
        Intent sticky = readStickyBatteryIntent(ctx);
        if (sticky != null) onBatteryChanged(ctx, sticky);
    }

    public static boolean isHwCutoffEnabled(Context ctx) {
        return batPrefs(ctx).getBoolean(KEY_HW_CUTOFF_ENABLED, isRootBinaryPresent());
    }

    public static void setHwCutoffEnabled(Context ctx, boolean enabled) {
        batPrefs(ctx).edit().putBoolean(KEY_HW_CUTOFF_ENABLED, enabled).apply();
        if (!enabled) {
            resumeHardwareCharging(ctx);
        } else {
            Intent sticky = readStickyBatteryIntent(ctx);
            if (sticky != null) onBatteryChanged(ctx, sticky);
        }
    }

    public static boolean isHwCutoffActive(Context ctx) {
        if (!batPrefs(ctx).getBoolean(KEY_HW_CUTOFF_ACTIVE, false)) {
            return false;
        }
        Integer slate = readSysfsInt(SLATE_MODE_PATH);
        if (slate != null) return slate == 1;
        return true;
    }

    public static boolean isKernelSlateActive() {
        Integer slate = readSysfsInt(SLATE_MODE_PATH);
        return slate != null && slate == 1;
    }

    public static boolean isChargingCycleActive(Context ctx) {
        return batPrefs(ctx).getBoolean(KEY_CHARGING_CYCLE, false);
    }

    public static void setChargeLimit(Context ctx, int pct) {
        SharedPreferences bp = batPrefs(ctx);
        int curResume = bp.getInt(KEY_CHARGE_RESUME, 60);
        SharedPreferences.Editor ed = bp.edit()
                .putInt(KEY_CHARGE_LIMIT, pct)
                .putBoolean(KEY_ALERT_FIRED, false);
        if (pct > 0 && curResume > pct - 5) {
            ed.putInt(KEY_CHARGE_RESUME, Math.max(20, pct - 10));
        }
        ed.apply();
        if (pct <= 0) {
            resumeHardwareCharging(ctx);
            cancelChargeAlert(ctx);
            stopGuardService(ctx);
        } else {
            Intent sticky = readStickyBatteryIntent(ctx);
            Snapshot s = readSnapshot(ctx, sticky);
            if (s.level >= 0 && s.level <= getChargeResumeLimit(ctx) && isHwCutoffActive(ctx)) {
                resumeHardwareCharging(ctx);
            }
            if (sticky != null) {
                onBatteryChanged(ctx, sticky);
            }
            if (s.isCharging || isHwCutoffActive(ctx)) {
                startGuardService(ctx);
            }
        }
    }

    public static boolean isChargeLimitReached(Context ctx, int level, boolean charging) {
        int limit = getChargeLimit(ctx);
        return limit > 0 && ((charging && level >= limit) || isHwCutoffActive(ctx));
    }

    public static void resumeHardwareCharging(final Context ctx) {
        batPrefs(ctx).edit()
                .putBoolean(KEY_HW_CUTOFF_ACTIVE, false)
                .putBoolean(KEY_CHARGING_CYCLE, getChargeLimit(ctx) > 0)
                .putBoolean(KEY_ALERT_FIRED, false)
                .apply();
        cancelChargeAlert(ctx);
        Integer cur = readSysfsInt(SLATE_MODE_PATH);
        if (cur == null || cur != 0) {
            writeSlateModeAsync(false);
        }
        exportSharedStateAsync(ctx, readSnapshot(ctx, null), false);
        notifyStateChanged(ctx);
    }

    private static void pauseHardwareCharging(final Context ctx, int level) {
        batPrefs(ctx).edit()
                .putBoolean(KEY_HW_CUTOFF_ACTIVE, true)
                .putBoolean(KEY_CHARGING_CYCLE, false)
                .putLong(KEY_HW_CUTOFF_TS, SystemClock.elapsedRealtime())
                .putInt(KEY_HW_CUTOFF_LEVEL, level)
                .apply();
        Integer cur = readSysfsInt(SLATE_MODE_PATH);
        if (cur == null || cur != 1) {
            writeSlateModeAsync(true);
        }
        exportSharedStateAsync(ctx, readSnapshot(ctx, null), true);
        notifyStateChanged(ctx);
    }

    private static void notifyStateChanged(Context ctx) {
        try {
            Intent i = new Intent(ACTION_STATE_CHANGED);
            i.setPackage(ctx.getPackageName());
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {}
    }

    /**
     * Physical USB unplug (USB_STATE connected=false).
     * Clears cutoff state cleanly without writing 0 to batt_slate_mode while unplugged.
     */
    public static void onUsbDisconnected(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences bp = batPrefs(app);
        if (!bp.getBoolean(KEY_HW_CUTOFF_ACTIVE, false) && !bp.getBoolean(KEY_CHARGING_CYCLE, false)) {
            return;
        }
        Snapshot s = readSnapshot(app, null);
        bp.edit()
                .putBoolean(KEY_HW_CUTOFF_ACTIVE, false)
                .putBoolean(KEY_CHARGING_CYCLE, false)
                .putBoolean(KEY_ALERT_FIRED, false)
                .putBoolean(KEY_WAS_CHARGING, false)
                .putLong(KEY_UNPLUG_ELAPSED, SystemClock.elapsedRealtime())
                .putLong(KEY_UNPLUG_WALL, System.currentTimeMillis())
                .putInt(KEY_UNPLUG_LEVEL, s.level >= 0 ? s.level : 100)
                .apply();
        cancelChargeAlert(app);
        stopGuardService(app);
        exportSharedStateAsync(app, s, false);
        notifyStateChanged(app);
    }

    /**
     * Physical USB plug (USB_STATE connected=true).
     * Strict hysteresis: only start charging when level <= startLimit;
     * if level > startLimit, immediately engage IC cutoff until level <= startLimit.
     */
    public static void onUsbConnected(Context ctx) {
        final Context app = ctx.getApplicationContext();
        Snapshot s = readSnapshot(app, null);
        int stopLimit = getChargeLimit(app);
        int startLimit = getChargeResumeLimit(app);
        boolean hwEnabled = isHwCutoffEnabled(app) && isRootBinaryPresent();
        if (stopLimit > 0 && hwEnabled && s.level > startLimit) {
            pauseHardwareCharging(app, s.level);
            startGuardService(app);
        } else if (stopLimit > 0 && s.level <= startLimit) {
            resumeHardwareCharging(app);
            startGuardService(app);
        } else if (isKernelSlateActive()) {
            resumeHardwareCharging(app);
            if (stopLimit > 0) startGuardService(app);
        }
    }

    private static boolean ensureSuSession() {
        if (suProcess != null && suIn != null && suOut != null) {
            try {
                suProcess.exitValue();
                closeSuSession();
            } catch (IllegalThreadStateException alive) {
                return true;
            }
        }
        try {
            suProcess = Runtime.getRuntime().exec("su");
            suIn = new BufferedWriter(new OutputStreamWriter(suProcess.getOutputStream()));
            suOut = new BufferedReader(new InputStreamReader(suProcess.getInputStream()));
            return true;
        } catch (Throwable e) {
            closeSuSession();
            return false;
        }
    }

    private static void closeSuSession() {
        try { if (suIn != null) suIn.close(); } catch (Throwable ignored) {}
        try { if (suOut != null) suOut.close(); } catch (Throwable ignored) {}
        try { if (suProcess != null) suProcess.destroy(); } catch (Throwable ignored) {}
        suIn = null;
        suOut = null;
        suProcess = null;
    }

    public static boolean runRootCommand(String cmd) {
        if (!isRootBinaryPresent()) return false;
        synchronized (SU_LOCK) {
            if (!ensureSuSession()) return false;
            String marker = "__BG_OK_" + System.nanoTime() + "__";
            try {
                suIn.write(cmd);
                suIn.write("\necho " + marker + "\n");
                suIn.flush();
                String line;
                while ((line = suOut.readLine()) != null) {
                    if (line.equals(marker)) return true;
                }
                closeSuSession();
                return false;
            } catch (Throwable e) {
                closeSuSession();
                return false;
            }
        }
    }

    private static void writeSlateModeAsync(final boolean cutCharging) {
        if (!isRootBinaryPresent()) return;
        new Thread(() -> runRootCommand("echo " + (cutCharging ? "1" : "0") + " > " + SLATE_MODE_PATH),
                "bg-slate").start();
    }

    private static void exportSharedStateAsync(final Context ctx, final Snapshot s, final boolean cutoffActive) {
        if (s == null || s.level < 0 || !isRootBinaryPresent()) return;
        final int upper = getChargeLimit(ctx);
        final int lower = getChargeResumeLimit(ctx);
        final boolean autoEnabled = upper > 0 && isHwCutoffEnabled(ctx);
        final String label;
        if (cutoffActive) {
            label = "IC Diputus (" + lower + "%-" + upper + "%)";
        } else if (s.isFull) {
            label = "Penuh (100%)";
        } else if (s.isCharging) {
            label = "Mengisi (" + plugLabel(s.plugged) + ")";
        } else {
            label = "Baterai";
        }
        final String json = String.format(Locale.US,
                "{\"capacity\":%d,\"plugged\":%b,\"slateMode\":%d,\"tempC\":%.1f,\"voltageMv\":%d,\"currentMa\":%d,\"autoEnabled\":%b,\"upper\":%d,\"lower\":%d,\"stateLabel\":\"%s\",\"ts\":%d}",
                s.level, s.isCharging || cutoffActive, cutoffActive ? 1 : 0,
                s.tempC, s.voltageMv, s.currentMa == Integer.MIN_VALUE ? 0 : s.currentMa,
                autoEnabled, upper, lower, label.replace("\"", "'"), System.currentTimeMillis());
        new Thread(() -> runRootCommand("printf '%s' '" + json.replace("'", "") + "' > " + SHARED_STATE_PATH + " && chmod 644 " + SHARED_STATE_PATH),
                "bg-export").start();
    }

    public static String plugLabel(int plugged) {
        if (plugged == BatteryManager.BATTERY_PLUGGED_AC) return "Charger AC";
        if (plugged == BatteryManager.BATTERY_PLUGGED_USB) return "USB";
        if (plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS) return "Wireless";
        return "Baterai";
    }

    public static Intent readStickyBatteryIntent(Context ctx) {
        try {
            return ctx.getApplicationContext().registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Snapshot readSnapshot(Context ctx, Intent intent) {
        if (intent == null) intent = readStickyBatteryIntent(ctx);
        Snapshot s = new Snapshot();
        if (intent != null) {
            int rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (rawLevel >= 0 && scale > 0) s.level = (rawLevel * 100) / scale;
            s.status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            s.plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            s.health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN);
            s.voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            s.tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            String t = intent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
            if (t != null && !t.isEmpty()) s.tech = t;
            s.isFull = (s.status == BatteryManager.BATTERY_STATUS_FULL);
            s.isCharging = (s.plugged != 0)
                    || (s.status == BatteryManager.BATTERY_STATUS_CHARGING)
                    || s.isFull;
        }
        s.currentMa = readCurrentMa(ctx);
        Integer slate = readSysfsInt(SLATE_MODE_PATH);
        s.slateModeActive = (slate != null && slate == 1);
        return s;
    }

    private static int readCurrentMa(Context ctx) {
        Integer sysVal = readSysfsInt(CURRENT_NOW_PATH);
        if (sysVal != null) {
            int v = sysVal;
            if (Math.abs(v) > 20000) v = v / 1000;
            return v;
        }
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int v = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                if (v != Integer.MIN_VALUE && v != 0) {
                    if (Math.abs(v) > 20000) v = v / 1000;
                    return v;
                }
            }
        } catch (Throwable ignored) {}
        return Integer.MIN_VALUE;
    }

    public static Integer readSysfsInt(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line = br.readLine();
            if (line != null) return Integer.parseInt(line.trim());
        } catch (Throwable ignored) {}
        return null;
    }

    public static void onBatteryChanged(Context ctx, Intent intent) {
        if (intent == null) return;
        Snapshot s = readSnapshot(ctx, intent);
        if (s.level < 0) return;

        SharedPreferences bp = batPrefs(ctx);
        boolean prevCharging = bp.getBoolean(KEY_WAS_CHARGING, s.isCharging);
        SharedPreferences.Editor ed = null;

        if (prevCharging && !s.isCharging && !s.slateModeActive) {
            ed = bp.edit();
            ed.putBoolean(KEY_WAS_CHARGING, false);
            ed.putLong(KEY_UNPLUG_ELAPSED, SystemClock.elapsedRealtime());
            ed.putLong(KEY_UNPLUG_WALL, System.currentTimeMillis());
            ed.putInt(KEY_UNPLUG_LEVEL, s.level);
            ed.putBoolean(KEY_ALERT_FIRED, false);
        } else if (!prevCharging && s.isCharging) {
            ed = bp.edit();
            ed.putBoolean(KEY_WAS_CHARGING, true);
            ed.putBoolean(KEY_ALERT_FIRED, false);
        }

        if (s.isFull || (s.isCharging && s.level >= 100)) {
            long lastFull = bp.getLong(KEY_LAST_FULL_WALL, 0L);
            if (System.currentTimeMillis() - lastFull > 600000L) {
                if (ed == null) ed = bp.edit();
                ed.putLong(KEY_LAST_FULL_WALL, System.currentTimeMillis());
            }
        }

        if (!s.isCharging && bp.getLong(KEY_UNPLUG_ELAPSED, 0L) <= 0L) {
            if (ed == null) ed = bp.edit();
            ed.putLong(KEY_UNPLUG_ELAPSED, SystemClock.elapsedRealtime());
            ed.putLong(KEY_UNPLUG_WALL, System.currentTimeMillis());
            ed.putInt(KEY_UNPLUG_LEVEL, s.level);
        }

        if (ed != null) ed.apply();

        // Strict Hysteresis Charge Guard
        int stopLimit = getChargeLimit(ctx);
        int startLimit = getChargeResumeLimit(ctx);
        boolean hwEnabled = isHwCutoffEnabled(ctx) && isRootBinaryPresent();
        boolean hwActive = isHwCutoffActive(ctx);
        boolean cycleActive = bp.getBoolean(KEY_CHARGING_CYCLE, false);
        boolean fired = bp.getBoolean(KEY_ALERT_FIRED, false);

        if (stopLimit <= 0) {
            if (hwActive) resumeHardwareCharging(ctx);
            cancelChargeAlert(ctx);
            stopGuardService(ctx);
            return;
        }

        if (s.isCharging && s.level <= startLimit) {
            if (!cycleActive) {
                bp.edit().putBoolean(KEY_CHARGING_CYCLE, true).apply();
            }
            if (fired) {
                bp.edit().putBoolean(KEY_ALERT_FIRED, false).apply();
            }
            cancelChargeAlert(ctx);
            exportSharedStateAsync(ctx, s, false);
            startGuardService(ctx);
        } else if (s.isCharging && (s.level >= stopLimit || !cycleActive)) {
            if (hwEnabled && (!s.slateModeActive || !hwActive)) {
                pauseHardwareCharging(ctx, s.level);
                startGuardService(ctx);
            } else if (!hwEnabled) {
                bp.edit().putBoolean(KEY_CHARGING_CYCLE, false).apply();
            }
            if (!fired && s.level >= stopLimit) {
                bp.edit().putBoolean(KEY_ALERT_FIRED, true).apply();
                postChargeLimitAlert(ctx, s.level, stopLimit, startLimit, s.voltageMv, hwEnabled);
            }
            if (!hwEnabled) {
                stopGuardService(ctx);
            }
        } else if (hwActive) {
            if (s.level <= startLimit) {
                resumeHardwareCharging(ctx);
                startGuardService(ctx);
            } else {
                exportSharedStateAsync(ctx, s, true);
                startGuardService(ctx);
            }
        } else if (s.isCharging) {
            exportSharedStateAsync(ctx, s, false);
            startGuardService(ctx);
        } else {
            if (cycleActive || fired) {
                bp.edit()
                        .putBoolean(KEY_CHARGING_CYCLE, false)
                        .putBoolean(KEY_ALERT_FIRED, false)
                        .apply();
            }
            cancelChargeAlert(ctx);
            exportSharedStateAsync(ctx, s, false);
            stopGuardService(ctx);
        }
    }

    public static void onBootCompleted(Context ctx) {
        Intent sticky = readStickyBatteryIntent(ctx);
        if (sticky != null) onBatteryChanged(ctx, sticky);
    }

    public static void onPowerConnected(Context ctx) {
        batPrefs(ctx).edit()
                .putBoolean(KEY_WAS_CHARGING, true)
                .putBoolean(KEY_ALERT_FIRED, false)
                .apply();
        Intent sticky = readStickyBatteryIntent(ctx);
        if (sticky != null) onBatteryChanged(ctx, sticky);
        if (getChargeLimit(ctx) > 0) startGuardService(ctx);
    }

    public static void onPowerDisconnected(Context ctx) {
        SharedPreferences bp = batPrefs(ctx);
        Snapshot s = readSnapshot(ctx, null);
        // Ignore synthetic ACTION_POWER_DISCONNECTED sent by sec-battery within 8s of batt_slate_mode=1
        boolean hwActive = isHwCutoffActive(ctx);
        long cutAge = SystemClock.elapsedRealtime() - bp.getLong(KEY_HW_CUTOFF_TS, 0L);
        int stopLimit = getChargeLimit(ctx);
        int startLimit = getChargeResumeLimit(ctx);
        if (hwActive && stopLimit > 0 && s.level > startLimit && cutAge < 8000L) {
            startGuardService(ctx);
            return;
        }
        bp.edit()
                .putBoolean(KEY_HW_CUTOFF_ACTIVE, false)
                .putBoolean(KEY_CHARGING_CYCLE, false)
                .putBoolean(KEY_WAS_CHARGING, false)
                .putLong(KEY_UNPLUG_ELAPSED, SystemClock.elapsedRealtime())
                .putLong(KEY_UNPLUG_WALL, System.currentTimeMillis())
                .putInt(KEY_UNPLUG_LEVEL, s.level >= 0 ? s.level : 100)
                .putBoolean(KEY_ALERT_FIRED, false)
                .apply();
        cancelChargeAlert(ctx);
        stopGuardService(ctx);
        exportSharedStateAsync(ctx, s, false);
        notifyStateChanged(ctx);
    }

    public static void startGuardService(Context ctx) {
        try {
            ctx.getApplicationContext().startService(new Intent(ctx.getApplicationContext(), BatteryGuardService.class));
        } catch (Throwable ignored) {}
    }

    public static void stopGuardService(Context ctx) {
        try {
            ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), BatteryGuardService.class));
        } catch (Throwable ignored) {}
    }

    public static long getOnBatteryDurationMs(Context ctx) {
        long start = batPrefs(ctx).getLong(KEY_UNPLUG_ELAPSED, 0L);
        long now = SystemClock.elapsedRealtime();
        if (start <= 0L || now < start) return 0L;
        return now - start;
    }

    public static int getUnplugLevel(Context ctx) {
        return batPrefs(ctx).getInt(KEY_UNPLUG_LEVEL, -1);
    }

    public static long getLastFullWallMs(Context ctx) {
        return batPrefs(ctx).getLong(KEY_LAST_FULL_WALL, 0L);
    }

    public static void resetSessionStats(Context ctx, int currentLevel) {
        batPrefs(ctx).edit()
                .putLong(KEY_UNPLUG_ELAPSED, SystemClock.elapsedRealtime())
                .putLong(KEY_UNPLUG_WALL, System.currentTimeMillis())
                .putInt(KEY_UNPLUG_LEVEL, currentLevel)
                .apply();
    }

    private static void postChargeLimitAlert(Context ctx, int level, int stopLimit, int startLimit, int voltageMv, boolean hwCut) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ALERT_ID, "BattGuard Alerts", NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(ctx, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(ctx, 80, open, flags);

            String title = hwCut
                    ? ("Cas Diputus di " + level + "% (IC Cutoff)")
                    : ("Batas Cas " + stopLimit + "% Tercapai!");
            String text = hwCut
                    ? ("IC max77849 diputus di " + level + "% (" + voltageMv + " mV). Lanjut cas otomatis saat <= " + startLimit + "%.")
                    : ("Baterai " + level + "% (" + voltageMv + " mV). Cabut charger untuk menjaga kesehatan baterai.");

            Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(ctx, CHANNEL_ALERT_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(Notification.PRIORITY_HIGH);
            if (sound != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                b.setSound(sound);
            }
            nm.notify(NOTIF_CHARGE_LIMIT_ID, b.build());
        } catch (Throwable ignored) {}
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                long[] pattern = new long[]{0L, 180L, 120L, 180L};
                AudioAttributes aa = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                v.vibrate(pattern, -1, aa);
            }
        } catch (Throwable ignored) {}
    }

    public static void cancelChargeAlert(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_CHARGE_LIMIT_ID);
        } catch (Throwable ignored) {}
    }
}

package id.tabdock.battguard;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;

public class SysfsBattery {

    public static final String BASE = "/sys/class/power_supply/battery/";
    public static final String SLATE_MODE_PATH = BASE + "batt_slate_mode";
    public static final String SHARED_STATE_PATH = "/data/local/tmp/battguard_state.json";

    private static final Object SU_LOCK = new Object();
    private static Process suProcess;
    private static BufferedWriter suIn;
    private static BufferedReader suOut;
    private static volatile boolean rootGranted = false;

    public static class Info {
        public int capacity = -1;
        public String status = "Unknown";
        public int online = 0;
        public int chargingSource = 0;
        public int slateMode = 0;
        public int currentMa = 0;
        public int voltageMv = 0;
        public float tempC = 0f;
        public boolean plugged = false;
        public String powerSourceLabel = "Baterai";
        public String stateLabel = "Tidak Terhubung Charger";
        public boolean rootAvailable = false;
    }

    public static String readFile(String path) {
        try {
            File f = new File(path);
            if (!f.canRead()) {
                return null;
            }
            try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                String line = br.readLine();
                return line != null ? line.trim() : null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    public static int parseIntSafe(String s, int def) {
        if (s == null || s.isEmpty()) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static boolean ensureSuSession() {
        if (suProcess != null && suIn != null && suOut != null) {
            try {
                suProcess.exitValue();
                // Process exited, clean up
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
        } catch (Exception e) {
            closeSuSession();
            return false;
        }
    }

    private static void closeSuSession() {
        try { if (suIn != null) suIn.close(); } catch (Exception ignored) {}
        try { if (suOut != null) suOut.close(); } catch (Exception ignored) {}
        try { if (suProcess != null) suProcess.destroy(); } catch (Exception ignored) {}
        suIn = null;
        suOut = null;
        suProcess = null;
    }

    /**
     * Runs a command inside a single persistent `su` session so Magisk only
     * grants/toasts superuser once instead of on every poll interval.
     */
    public static String runSu(String cmd) {
        synchronized (SU_LOCK) {
            if (!ensureSuSession()) return null;
            String marker = "__BG_END_" + System.nanoTime() + "__";
            try {
                suIn.write(cmd);
                suIn.write("\necho " + marker + "\n");
                suIn.flush();

                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = suOut.readLine()) != null) {
                    if (line.equals(marker)) {
                        rootGranted = true;
                        return sb.toString().trim();
                    }
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
                // EOF reached -> shell died
                closeSuSession();
                return null;
            } catch (Exception e) {
                closeSuSession();
                return null;
            }
        }
    }

    public static boolean checkRoot() {
        if (rootGranted && suProcess != null) return true;
        String out = runSu("id");
        boolean ok = out != null && out.contains("uid=0");
        rootGranted = ok;
        return ok;
    }

    public static boolean setSlateMode(boolean stopCharging) {
        String val = stopCharging ? "1" : "0";
        String out = runSu("echo " + val + " > " + SLATE_MODE_PATH + " && cat " + SLATE_MODE_PATH);
        return val.equals(out);
    }

    public static Info readInfo(Context ctx) {
        Info info = new Info();

        IntentFilter ifilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent batt = ctx.registerReceiver(null, ifilter);
        int androidPlugged = 0;
        if (batt != null) {
            int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                info.capacity = (int) ((level * 100f) / scale);
            }
            info.voltageMv = batt.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            info.tempC = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            androidPlugged = batt.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int st = batt.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            switch (st) {
                case BatteryManager.BATTERY_STATUS_CHARGING: info.status = "Charging"; break;
                case BatteryManager.BATTERY_STATUS_DISCHARGING: info.status = "Discharging"; break;
                case BatteryManager.BATTERY_STATUS_FULL: info.status = "Full"; break;
                case BatteryManager.BATTERY_STATUS_NOT_CHARGING: info.status = "Not charging"; break;
                default: info.status = "Unknown"; break;
            }
        }

        // Read Samsung SM-P355 sysfs directly (fallback to persistent su if needed)
        String capStr = readFile(BASE + "capacity");
        if (capStr != null) info.capacity = parseIntSafe(capStr, info.capacity);

        String stStr = readFile(BASE + "status");
        if (stStr != null && !stStr.isEmpty()) info.status = stStr;

        String onlineStr = readFile(BASE + "online");
        String srcStr = readFile(BASE + "batt_charging_source");
        String slateStr = readFile(SLATE_MODE_PATH);
        String currUaStr = readFile(BASE + "batt_current_ua_now");
        String currNowStr = readFile(BASE + "current_now");
        String voltStr = readFile(BASE + "voltage_now");
        String tempStr = readFile(BASE + "temp");

        if (slateStr == null || srcStr == null) {
            String batch = runSu(
                "echo online=$(cat " + BASE + "online 2>/dev/null); " +
                "echo src=$(cat " + BASE + "batt_charging_source 2>/dev/null); " +
                "echo slate=$(cat " + SLATE_MODE_PATH + " 2>/dev/null); " +
                "echo curr=$(cat " + BASE + "batt_current_ua_now 2>/dev/null); " +
                "echo volt=$(cat " + BASE + "voltage_now 2>/dev/null); " +
                "echo temp=$(cat " + BASE + "temp 2>/dev/null)"
            );
            if (batch != null && !batch.isEmpty()) {
                info.rootAvailable = true;
                for (String line : batch.split("\n")) {
                    if (line.startsWith("online=")) onlineStr = line.substring(7);
                    else if (line.startsWith("src=")) srcStr = line.substring(4);
                    else if (line.startsWith("slate=")) slateStr = line.substring(6);
                    else if (line.startsWith("curr=")) currUaStr = line.substring(5);
                    else if (line.startsWith("volt=")) voltStr = line.substring(5);
                    else if (line.startsWith("temp=")) tempStr = line.substring(5);
                }
            }
        } else {
            info.rootAvailable = rootGranted;
        }

        info.online = parseIntSafe(onlineStr, 0);
        info.chargingSource = parseIntSafe(srcStr, info.online);
        info.slateMode = parseIntSafe(slateStr, 0);

        if (currUaStr != null) {
            info.currentMa = parseIntSafe(currUaStr, 0) / 1000;
        } else if (currNowStr != null) {
            int raw = parseIntSafe(currNowStr, 0);
            info.currentMa = Math.abs(raw) > 10000 ? raw / 1000 : raw;
        }

        if (voltStr != null) {
            int rawV = parseIntSafe(voltStr, 0);
            if (rawV > 10000) info.voltageMv = rawV / 1000;
            else if (rawV > 0) info.voltageMv = rawV;
        }

        if (tempStr != null) {
            info.tempC = parseIntSafe(tempStr, (int) (info.tempC * 10)) / 10f;
        }

        // Samsung SM-P355 charging_source / online codes:
        // 0 or 1 = Battery (unplugged), 3 = AC/TA, 4 = USB, 10+ = Wireless/HV/Dock
        boolean sysfsPlugged = (info.chargingSource > 1) || (info.online > 1);
        info.plugged = sysfsPlugged || (androidPlugged != 0);

        if (info.chargingSource == 3 || androidPlugged == BatteryManager.BATTERY_PLUGGED_AC) {
            info.powerSourceLabel = "Charger AC";
        } else if (info.chargingSource == 4 || androidPlugged == BatteryManager.BATTERY_PLUGGED_USB) {
            info.powerSourceLabel = "USB";
        } else if (info.plugged) {
            info.powerSourceLabel = "Charger (" + info.chargingSource + ")";
        } else {
            info.powerSourceLabel = "Baterai";
        }

        if (info.slateMode == 1 && info.plugged) {
            info.stateLabel = "Ditahan (Bypass) • " + info.powerSourceLabel;
        } else if (info.slateMode == 1 && !info.plugged) {
            info.stateLabel = "Ditahan (Mode Slate Aktif)";
        } else if (info.plugged) {
            if ("Full".equalsIgnoreCase(info.status)) {
                info.stateLabel = "Penuh • " + info.powerSourceLabel;
            } else {
                info.stateLabel = "Mengisi Daya • " + info.powerSourceLabel;
            }
        } else {
            info.stateLabel = "Tidak Terhubung Charger";
        }

        return info;
    }

    public static void writeSharedState(Info info, boolean autoEnabled, int upper, int lower) {
        String json = String.format(
            "{\"capacity\":%d,\"plugged\":%b,\"slateMode\":%d,\"tempC\":%.1f,\"voltageMv\":%d,\"currentMa\":%d,\"autoEnabled\":%b,\"upper\":%d,\"lower\":%d,\"stateLabel\":\"%s\",\"ts\":%d}",
            info.capacity, info.plugged, info.slateMode, info.tempC, info.voltageMv, info.currentMa,
            autoEnabled, upper, lower,
            info.stateLabel.replace("\"", "'"),
            System.currentTimeMillis()
        );
        runSu("printf '%s' '" + json.replace("'", "") + "' > " + SHARED_STATE_PATH + " && chmod 644 " + SHARED_STATE_PATH);
    }
}

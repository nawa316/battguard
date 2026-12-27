# BattGuard

Lightweight Android root battery charge limiter and live telemetry app designed for rooted Samsung devices (tested on Samsung Galaxy Tab A 8.0 `SM-P355`, Android 7.1.1 with Magisk).

## Features
- **Automatic Upper & Lower Charge Limits (Hysteresis):** Stops charging via `/sys/class/power_supply/battery/batt_slate_mode` (`1`) when reaching the upper limit (default `80%`) and resumes (`0`) at the lower limit (default `40%`).
- **Live Telemetry:** Real-time battery percentage, voltage (mV), current (mA), temperature (°C), power source (`AC` / `USB` / `Battery`), and `batt_slate_mode` state.
- **Foreground Service & Auto-Start on Boot:** Keeps charge limits active in the background and restarts automatically after reboot.
- **Manual Override:** Quick Stop Charge / Resume Charge buttons for testing.
- **Adaptive UI:** Landscape 2-column and Portrait vertical layouts.
- **DockHome Integration:** Exports live state to `/data/local/tmp/battguard_state.json` for companion dock launchers.

## Build
```bash
# Set Android SDK path in local.properties: sdk.dir=/path/to/Android/Sdk
gradle :app:assembleDebug
```

package id.tabdock.battguard;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView tvPercent, tvStatePill, tvVoltage, tvCurrent, tvTemp, tvSource, tvSlate, tvRootBadge;
    private TextView tvUpperVal, tvLowerVal;
    private ProgressBar progressBar;
    private Switch swAuto;
    private SeekBar sbUpper, sbLower;
    private LinearLayout rootContainer;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;

    private final BroadcastReceiver updateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshAsync();
        }
    };

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            refreshAsync();
            uiHandler.postDelayed(this, 3000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(BatteryControlService.PREFS, MODE_PRIVATE);
        buildUi();
        startBatteryService();
        refreshAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(BatteryControlService.ACTION_UPDATE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(updateReceiver, f, RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(updateReceiver, f);
        }
        uiHandler.removeCallbacks(uiTicker);
        uiHandler.post(uiTicker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(updateReceiver); } catch (Exception ignored) {}
        uiHandler.removeCallbacks(uiTicker);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildUi();
        refreshAsync();
    }

    private void startBatteryService() {
        Intent svc = new Intent(this, BatteryControlService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable cardBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private void buildUi() {
        boolean isLand = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0B1220"));
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(20), dp(16), dp(20), dp(20));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("BattGuard");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        tvRootBadge = new TextView(this);
        tvRootBadge.setText("ROOT: ...");
        tvRootBadge.setTextSize(12);
        tvRootBadge.setTextColor(Color.WHITE);
        tvRootBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        tvRootBadge.setBackground(cardBg(Color.parseColor("#1E293B"), 12));
        header.addView(tvRootBadge);

        outer.addView(header);

        // Main responsive container
        rootContainer = new LinearLayout(this);
        rootContainer.setOrientation(isLand ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rcLp.topMargin = dp(14);
        outer.addView(rootContainer, rcLp);

        // LEFT CARD: Telemetry
        LinearLayout leftCard = new LinearLayout(this);
        leftCard.setOrientation(LinearLayout.VERTICAL);
        leftCard.setBackground(cardBg(Color.parseColor("#111B2E"), 16));
        leftCard.setPadding(dp(18), dp(18), dp(18), dp(18));

        tvPercent = new TextView(this);
        tvPercent.setText("--%");
        tvPercent.setTextColor(Color.WHITE);
        tvPercent.setTextSize(54);
        tvPercent.setTypeface(null, Typeface.BOLD);
        leftCard.addView(tvPercent);

        tvStatePill = new TextView(this);
        tvStatePill.setText("Membaca status...");
        tvStatePill.setTextColor(Color.parseColor("#0B1220"));
        tvStatePill.setTextSize(14);
        tvStatePill.setTypeface(null, Typeface.BOLD);
        tvStatePill.setPadding(dp(12), dp(6), dp(12), dp(6));
        tvStatePill.setBackground(cardBg(Color.parseColor("#10B981"), 20));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.topMargin = dp(6);
        leftCard.addView(tvStatePill, pillLp);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        pbLp.topMargin = dp(14);
        leftCard.addView(progressBar, pbLp);

        // Telemetry grid (2 rows x 2 cols)
        LinearLayout row1 = makeMetricRow();
        tvVoltage = addMetricBox(row1, "TEGANGAN", "-- mV");
        tvCurrent = addMetricBox(row1, "ARUS", "-- mA");
        leftCard.addView(row1);

        LinearLayout row2 = makeMetricRow();
        tvTemp = addMetricBox(row2, "SUHU", "-- °C");
        tvSource = addMetricBox(row2, "SUMBER", "--");
        leftCard.addView(row2);

        tvSlate = new TextView(this);
        tvSlate.setText("batt_slate_mode: --");
        tvSlate.setTextColor(Color.parseColor("#94A3B8"));
        tvSlate.setTextSize(12);
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slLp.topMargin = dp(10);
        leftCard.addView(tvSlate, slLp);

        // RIGHT CARD: Auto Limit Controls
        LinearLayout rightCard = new LinearLayout(this);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        rightCard.setBackground(cardBg(Color.parseColor("#111B2E"), 16));
        rightCard.setPadding(dp(18), dp(18), dp(18), dp(18));

        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView autoTitle = new TextView(this);
        autoTitle.setText("Kontrol Otomatis");
        autoTitle.setTextColor(Color.WHITE);
        autoTitle.setTextSize(18);
        autoTitle.setTypeface(null, Typeface.BOLD);
        autoRow.addView(autoTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swAuto = new Switch(this);
        swAuto.setChecked(sp.getBoolean(BatteryControlService.KEY_AUTO, true));
        swAuto.setOnCheckedChangeListener((buttonView, isChecked) -> {
            sp.edit().putBoolean(BatteryControlService.KEY_AUTO, isChecked).apply();
            startBatteryService();
        });
        autoRow.addView(swAuto);
        rightCard.addView(autoRow);

        int upper = sp.getInt(BatteryControlService.KEY_UPPER, 80);
        int lower = sp.getInt(BatteryControlService.KEY_LOWER, 40);

        tvUpperVal = new TextView(this);
        tvUpperVal.setText("Batas Atas (Stop Charge): " + upper + "%");
        tvUpperVal.setTextColor(Color.parseColor("#E2E8F0"));
        tvUpperVal.setTextSize(15);
        LinearLayout.LayoutParams upLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        upLp.topMargin = dp(18);
        rightCard.addView(tvUpperVal, upLp);

        sbUpper = new SeekBar(this);
        sbUpper.setMax(45); // 50..95
        sbUpper.setProgress(Math.max(0, Math.min(45, upper - 50)));
        rightCard.addView(sbUpper);

        tvLowerVal = new TextView(this);
        tvLowerVal.setText("Batas Bawah (Mulai Charge): " + lower + "%");
        tvLowerVal.setTextColor(Color.parseColor("#E2E8F0"));
        tvLowerVal.setTextSize(15);
        LinearLayout.LayoutParams loLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        loLp.topMargin = dp(14);
        rightCard.addView(tvLowerVal, loLp);

        sbLower = new SeekBar(this);
        sbLower.setMax(60); // 15..75
        sbLower.setProgress(Math.max(0, Math.min(60, lower - 15)));
        rightCard.addView(sbLower);

        sbUpper.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int newUpper = 50 + progress;
                int curLower = 15 + sbLower.getProgress();
                if (curLower > newUpper - 5) {
                    curLower = Math.max(15, newUpper - 5);
                    sbLower.setProgress(curLower - 15);
                }
                tvUpperVal.setText("Batas Atas (Stop Charge): " + newUpper + "%");
                tvLowerVal.setText("Batas Bawah (Mulai Charge): " + curLower + "%");
                sp.edit().putInt(BatteryControlService.KEY_UPPER, newUpper)
                        .putInt(BatteryControlService.KEY_LOWER, curLower).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { startBatteryService(); }
        });

        sbLower.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int newLower = 15 + progress;
                int curUpper = 50 + sbUpper.getProgress();
                if (newLower > curUpper - 5) {
                    newLower = Math.max(15, curUpper - 5);
                    sbLower.setProgress(newLower - 15);
                }
                tvLowerVal.setText("Batas Bawah (Mulai Charge): " + newLower + "%");
                sp.edit().putInt(BatteryControlService.KEY_LOWER, newLower).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { startBatteryService(); }
        });

        // Manual buttons
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(20);

        Button btnStop = new Button(this);
        btnStop.setText("Stop Charge");
        btnStop.setTextColor(Color.WHITE);
        btnStop.setBackground(cardBg(Color.parseColor("#EF4444"), 10));
        btnStop.setOnClickListener(v -> manualToggle(true));

        Button btnResume = new Button(this);
        btnResume.setText("Lanjut Charge");
        btnResume.setTextColor(Color.parseColor("#0B1220"));
        btnResume.setBackground(cardBg(Color.parseColor("#10B981"), 10));
        btnResume.setOnClickListener(v -> manualToggle(false));

        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        b1.rightMargin = dp(8);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        b2.leftMargin = dp(8);
        btnRow.addView(btnStop, b1);
        btnRow.addView(btnResume, b2);
        rightCard.addView(btnRow, brLp);

        if (isLand) {
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lLp.rightMargin = dp(10);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rLp.leftMargin = dp(10);
            rootContainer.addView(leftCard, lLp);
            rootContainer.addView(rightCard, rLp);
        } else {
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(14);
            rootContainer.addView(leftCard, lLp);
            rootContainer.addView(rightCard, rLp);
        }

        scroll.addView(outer);
        setContentView(scroll);
    }

    private LinearLayout makeMetricRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);
        return row;
    }

    private TextView addMetricBox(LinearLayout parent, String label, String initialVal) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(cardBg(Color.parseColor("#1E293B"), 10));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView tvL = new TextView(this);
        tvL.setText(label);
        tvL.setTextColor(Color.parseColor("#94A3B8"));
        tvL.setTextSize(11);
        box.addView(tvL);

        TextView tvV = new TextView(this);
        tvV.setText(initialVal);
        tvV.setTextColor(Color.WHITE);
        tvV.setTextSize(16);
        tvV.setTypeface(null, Typeface.BOLD);
        box.addView(tvV);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (parent.getChildCount() > 0) lp.leftMargin = dp(8);
        parent.addView(box, lp);
        return tvV;
    }

    private void manualToggle(boolean stop) {
        new Thread(() -> {
            boolean ok = SysfsBattery.setSlateMode(stop);
            uiHandler.post(() -> {
                Toast.makeText(this, ok
                    ? (stop ? "Charging dihentikan (batt_slate_mode=1)" : "Charging dilanjutkan (batt_slate_mode=0)")
                    : "Gagal mengubah batt_slate_mode (cek izin root Magisk)", Toast.LENGTH_SHORT).show();
                refreshAsync();
            });
        }).start();
    }

    private void refreshAsync() {
        new Thread(() -> {
            SysfsBattery.Info info = SysfsBattery.readInfo(this);
            boolean rootOk = info.rootAvailable || SysfsBattery.checkRoot();
            uiHandler.post(() -> {
                tvPercent.setText(info.capacity + "%");
                progressBar.setProgress(Math.max(0, Math.min(100, info.capacity)));
                tvStatePill.setText(info.stateLabel);

                int pillColor;
                if (info.slateMode == 1) {
                    pillColor = Color.parseColor("#F59E0B"); // Amber: Bypass/Held
                } else if (info.plugged) {
                    pillColor = Color.parseColor("#10B981"); // Green: Charging
                } else {
                    pillColor = Color.parseColor("#64748B"); // Slate: Unplugged
                }
                tvStatePill.setBackground(cardBg(pillColor, 20));
                tvStatePill.setTextColor(info.plugged || info.slateMode == 1 ? Color.parseColor("#0B1220") : Color.WHITE);

                tvVoltage.setText(info.voltageMv + " mV");
                tvCurrent.setText(info.currentMa + " mA");
                tvTemp.setText(String.format("%.1f °C", info.tempC));
                tvSource.setText(info.powerSourceLabel);
                tvSlate.setText("batt_slate_mode: " + info.slateMode + "  |  status: " + info.status + "  |  src: " + info.chargingSource);

                tvRootBadge.setText(rootOk ? "ROOT: AKTIF" : "ROOT: BELUM DIIZINKAN");
                tvRootBadge.setBackground(cardBg(Color.parseColor(rootOk ? "#059669" : "#DC2626"), 12));
            });
        }).start();
    }
}

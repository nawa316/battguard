package id.tabdock.battguard;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Event-driven Battery Info & Hardware IC Charger Cutoff UI (0% background polling).
 * Registers ACTION_BATTERY_CHANGED + ACTION_STATE_CHANGED only while visible.
 */
public class MainActivity extends Activity {

    private TextView tvLevelBig;
    private TextView tvStatusPill;
    private View gaugeFill;
    private TextView tvMetricsGrid;
    private TextView tvStatsBody;
    private TextView btnLimitToggle;
    private TextView btnResumeLimitToggle;
    private TextView btnHwCutToggle;
    private TextView btnResumeCharge;
    private TextView tvLimitNote;

    private boolean receiverRegistered = false;
    private final BroadcastReceiver liveReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (BatteryPolicy.ACTION_STATE_CHANGED.equals(act)) {
                updatePolicyButtons();
                renderSnapshot(BatteryPolicy.readSnapshot(context, null));
            } else {
                BatteryPolicy.onBatteryChanged(context, intent);
                renderSnapshot(BatteryPolicy.readSnapshot(context, intent));
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        updatePolicyButtons();
        Intent sticky = BatteryPolicy.readStickyBatteryIntent(this);
        if (sticky != null) BatteryPolicy.onBatteryChanged(this, sticky);
        renderSnapshot(BatteryPolicy.readSnapshot(this, sticky));
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildUi();
        updatePolicyButtons();
        renderSnapshot(BatteryPolicy.readSnapshot(this, null));
    }

    private void buildUi() {
        boolean isLand = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#070D19"));
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(16), dp(14), dp(16), dp(18));

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("BattGuard — IC Charger Cutoff");
        title.setTextColor(Color.parseColor("#4ADE80"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        topBar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnRefresh = makeActionButton("\u21BB Refresh", "#1E293B");
        btnRefresh.setOnClickListener(v -> {
            updatePolicyButtons();
            renderSnapshot(BatteryPolicy.readSnapshot(this, null));
        });
        topBar.addView(btnRefresh);
        outer.addView(topBar);

        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(isLand ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        colsLp.topMargin = dp(12);
        outer.addView(cols, colsLp);

        // LEFT COLUMN: Live Status + Session Stats
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout statusCard = makeCard();
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        tvLevelBig = new TextView(this);
        tvLevelBig.setText("--%");
        tvLevelBig.setTextColor(Color.WHITE);
        tvLevelBig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
        tvLevelBig.setTypeface(Typeface.DEFAULT_BOLD);

        tvStatusPill = new TextView(this);
        tvStatusPill.setText("Membaca...");
        tvStatusPill.setTextColor(Color.parseColor("#4ADE80"));
        tvStatusPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvStatusPill.setTypeface(Typeface.DEFAULT_BOLD);
        tvStatusPill.setGravity(Gravity.END);

        headRow.addView(tvLevelBig);
        headRow.addView(tvStatusPill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusCard.addView(headRow);

        LinearLayout gaugeTrack = new LinearLayout(this);
        gaugeTrack.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#1E293B"));
        trackBg.setCornerRadius(dp(6));
        gaugeTrack.setBackground(trackBg);
        gaugeTrack.setPadding(dp(2), dp(2), dp(2), dp(2));

        gaugeFill = new View(this);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setColor(Color.parseColor("#22C55E"));
        fillBg.setCornerRadius(dp(4));
        gaugeFill.setBackground(fillBg);
        gaugeTrack.addView(gaugeFill, new LinearLayout.LayoutParams(0, dp(12), 1f));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = dp(10);
        gLp.bottomMargin = dp(12);
        statusCard.addView(gaugeTrack, gLp);

        tvMetricsGrid = new TextView(this);
        tvMetricsGrid.setTextColor(Color.parseColor("#CBD5E1"));
        tvMetricsGrid.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvMetricsGrid.setLineSpacing(dp(3), 1f);
        statusCard.addView(tvMetricsGrid);
        leftCol.addView(statusCard, cardLp());

        // Session Stats Card
        LinearLayout statsCard = makeCard();
        statsCard.addView(makeSectionTitle("Statistik Sesi Baterai (0% Polling)", "#A78BFA"));
        tvStatsBody = new TextView(this);
        tvStatsBody.setTextColor(Color.parseColor("#CBD5E1"));
        tvStatsBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvStatsBody.setLineSpacing(dp(3), 1f);
        statsCard.addView(tvStatsBody, marginTop(dp(6)));

        TextView btnReset = makeActionButton("Reset Statistik Sesi", "#1E293B");
        btnReset.setOnClickListener(v -> {
            BatteryPolicy.Snapshot s = BatteryPolicy.readSnapshot(this, null);
            BatteryPolicy.resetSessionStats(this, s.level >= 0 ? s.level : 100);
            renderSnapshot(s);
            Toast.makeText(this, "Statistik sesi direset", Toast.LENGTH_SHORT).show();
        });
        statsCard.addView(btnReset, marginTop(dp(10)));
        leftCol.addView(statsCard, cardLp());

        // RIGHT COLUMN: Charge Limit Policy Controls
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout limitCard = makeCard();
        limitCard.addView(makeSectionTitle("Pembatas Cas Kesehatan (max77849 IC)", "#FACC15"));

        tvLimitNote = new TextView(this);
        tvLimitNote.setTextColor(Color.parseColor("#94A3B8"));
        tvLimitNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvLimitNote.setLineSpacing(dp(2), 1f);
        limitCard.addView(tvLimitNote, marginTop(dp(6)));

        btnLimitToggle = makeActionButton("", "#1E293B");
        btnLimitToggle.setOnClickListener(v -> {
            int next = BatteryPolicy.cycleChargeLimit(this);
            updatePolicyButtons();
            renderSnapshot(BatteryPolicy.readSnapshot(this, null));
            Toast.makeText(this, next > 0 ? ("Batas Atas (Stop Cas): >= " + next + "%") : "Batas Cas dimatikan", Toast.LENGTH_SHORT).show();
        });
        limitCard.addView(btnLimitToggle, marginTop(dp(12)));

        btnResumeLimitToggle = makeActionButton("", "#1E293B");
        btnResumeLimitToggle.setOnClickListener(v -> {
            int next = BatteryPolicy.cycleChargeResumeLimit(this);
            updatePolicyButtons();
            renderSnapshot(BatteryPolicy.readSnapshot(this, null));
            Toast.makeText(this, "Batas Bawah (Mulai Cas): <= " + next + "%", Toast.LENGTH_SHORT).show();
        });
        limitCard.addView(btnResumeLimitToggle, marginTop(dp(8)));

        btnHwCutToggle = makeActionButton("", "#1E293B");
        btnHwCutToggle.setOnClickListener(v -> {
            boolean next = !BatteryPolicy.isHwCutoffEnabled(this);
            BatteryPolicy.setHwCutoffEnabled(this, next);
            updatePolicyButtons();
            renderSnapshot(BatteryPolicy.readSnapshot(this, null));
            Toast.makeText(this, next ? "Pemutus Fisik IC Charger (Root) AKTIF" : "Mode Pengingat Saja (IC tidak diputus)", Toast.LENGTH_SHORT).show();
        });
        limitCard.addView(btnHwCutToggle, marginTop(dp(8)));

        btnResumeCharge = makeActionButton("Lanjut Cas Sekarang (Reset IC Cutoff)", "#14532D");
        btnResumeCharge.setOnClickListener(v -> {
            BatteryPolicy.resumeHardwareCharging(this);
            updatePolicyButtons();
            renderSnapshot(BatteryPolicy.readSnapshot(this, null));
            Toast.makeText(this, "IC Charger diaktifkan kembali", Toast.LENGTH_SHORT).show();
        });
        limitCard.addView(btnResumeCharge, marginTop(dp(10)));
        rightCol.addView(limitCard, cardLp());

        if (isLand) {
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lLp.rightMargin = dp(8);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rLp.leftMargin = dp(8);
            cols.addView(leftCol, lLp);
            cols.addView(rightCol, rLp);
        } else {
            cols.addView(leftCol, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            cols.addView(rightCol, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        scroll.addView(outer);
        setContentView(scroll);
    }

    private void updatePolicyButtons() {
        int limit = BatteryPolicy.getChargeLimit(this);
        int resumeLimit = BatteryPolicy.getChargeResumeLimit(this);
        boolean hasRoot = BatteryPolicy.isRootBinaryPresent();
        boolean hwCutOn = BatteryPolicy.isHwCutoffEnabled(this) && hasRoot;
        boolean hwCutNow = BatteryPolicy.isHwCutoffActive(this);

        if (tvLimitNote != null) {
            if (hasRoot && hwCutOn) {
                tvLimitNote.setText("Root aktif (0% polling): memutus IC max77849 saat >= " + limit
                        + "%, lanjut cas otomatis saat <= " + resumeLimit
                        + "%, dan kembali normal saat kabel dicabut.\nStatus IC: "
                        + (hwCutNow ? "DIPUTUS (batt_slate_mode=1)" : "Normal (batt_slate_mode=0)"));
            } else if (hasRoot) {
                tvLimitNote.setText("Mode Pengingat saja (IC fisik tidak diputus). Aktifkan Pemutus Fisik di bawah untuk memutus cas otomatis via Root.");
            } else {
                tvLimitNote.setText("Root tidak terdeteksi: bekerja sebagai peringatan notif + getar saat menyentuh batas.");
            }
        }

        if (btnLimitToggle != null) {
            btnLimitToggle.setText(limit > 0
                    ? ("Batas Atas (Stop Cas): >= " + limit + "%  (Tap ubah)")
                    : "Batas Atas (Stop Cas): MATI  (Tap aktifkan)");
            ((GradientDrawable) btnLimitToggle.getBackground()).setColor(Color.parseColor(limit > 0 ? "#854D0E" : "#1E293B"));
        }

        if (btnResumeLimitToggle != null) {
            btnResumeLimitToggle.setVisibility(limit > 0 ? View.VISIBLE : View.GONE);
            btnResumeLimitToggle.setText("Batas Bawah (Mulai Cas): <= " + resumeLimit + "%  (Tap ubah)");
            ((GradientDrawable) btnResumeLimitToggle.getBackground()).setColor(Color.parseColor("#1E3A5F"));
        }

        if (btnHwCutToggle != null) {
            btnHwCutToggle.setVisibility(hasRoot ? View.VISIBLE : View.GONE);
            btnHwCutToggle.setText(hwCutOn
                    ? "Pemutus Fisik IC Charger (Root): AKTIF"
                    : "Pemutus Fisik IC Charger (Root): MATI");
            ((GradientDrawable) btnHwCutToggle.getBackground()).setColor(Color.parseColor(hwCutOn ? "#065F46" : "#1E293B"));
        }

        if (btnResumeCharge != null) {
            boolean showBtn = hwCutNow || BatteryPolicy.isKernelSlateActive();
            btnResumeCharge.setVisibility(showBtn ? View.VISIBLE : View.GONE);
            btnResumeCharge.setText(hwCutNow
                    ? "Lanjut Cas Sekarang (Reset IC Cutoff)"
                    : "Aktifkan IC Cas (Tap saat colok charger)");
        }
    }

    private void renderSnapshot(BatteryPolicy.Snapshot s) {
        if (s == null) return;
        int lvl = Math.max(0, Math.min(100, s.level));
        tvLevelBig.setText(lvl + "%");

        boolean cutoffActive = BatteryPolicy.isHwCutoffActive(this);
        String statusTxt;
        if (cutoffActive) statusTxt = "\u26A1 IC DIPUTUS (" + BatteryPolicy.getChargeLimit(this) + "% Limit)";
        else if (s.isFull) statusTxt = "Penuh (100%)";
        else if (s.isCharging) statusTxt = "Mengisi (" + BatteryPolicy.plugLabel(s.plugged) + ")";
        else statusTxt = "Baterai";

        if (cutoffActive || BatteryPolicy.isChargeLimitReached(this, lvl, s.isCharging)) {
            if (!cutoffActive) statusTxt = "\u26A1 " + BatteryPolicy.getChargeLimit(this) + "% CABUT CHARGER!";
            tvStatusPill.setTextColor(Color.parseColor("#FACC15"));
        } else if (s.isCharging) {
            tvStatusPill.setTextColor(Color.parseColor("#38BDF8"));
        } else if (lvl <= 20) {
            tvStatusPill.setTextColor(Color.parseColor("#F87171"));
        } else {
            tvStatusPill.setTextColor(Color.parseColor("#4ADE80"));
        }
        tvStatusPill.setText(statusTxt);
        updatePolicyButtons();

        LinearLayout.LayoutParams fillLp = (LinearLayout.LayoutParams) gaugeFill.getLayoutParams();
        View parent = (View) gaugeFill.getParent();
        if (parent instanceof LinearLayout) ((LinearLayout) parent).setWeightSum(100f);
        fillLp.weight = Math.max(2f, lvl);
        gaugeFill.setLayoutParams(fillLp);
        int barColor = lvl <= 20 ? Color.parseColor("#EF4444")
                : (lvl <= 45 ? Color.parseColor("#F59E0B") : Color.parseColor("#22C55E"));
        ((GradientDrawable) gaugeFill.getBackground()).setColor(barColor);

        String voltStr = s.voltageMv > 0
                ? String.format(Locale.US, "%.3f V (%d mV)", s.voltageMv / 1000f, s.voltageMv) : "-";
        String currStr = (s.currentMa != Integer.MIN_VALUE)
                ? ((s.currentMa > 0 ? "+" : "") + s.currentMa + " mA") : "-";
        String tempStr = String.format(Locale.US, "%.1f \u00B0C", s.tempC);

        tvMetricsGrid.setText(
                "Tegangan  : " + voltStr + "\n"
                + "Arus      : " + currStr + "\n"
                + "Suhu      : " + tempStr + "   \u2022   Kesehatan: " + healthLabel(s.health) + "\n"
                + "Sumber    : " + BatteryPolicy.plugLabel(s.plugged) + "   \u2022   slate: " + (s.slateModeActive ? "1" : "0")
        );

        long onBatMs = BatteryPolicy.getOnBatteryDurationMs(this);
        int startLvl = BatteryPolicy.getUnplugLevel(this);
        long lastFull = BatteryPolicy.getLastFullWallMs(this);
        StringBuilder sb = new StringBuilder();
        if (s.isCharging || cutoffActive) {
            sb.append("Status sesi : ").append(cutoffActive ? "IC Diputus (Siklus selesai)" : "Sedang tercolok (" + BatteryPolicy.plugLabel(s.plugged) + ")").append("\n");
        } else {
            sb.append("Sejak cabut : ").append(formatDuration(onBatMs)).append("\n");
            if (startLvl >= 0) {
                int drop = Math.max(0, startLvl - lvl);
                sb.append("Pemakaian   : ").append(startLvl).append("% \u2192 ").append(lvl).append("% (-").append(drop).append("%)\n");
                if (onBatMs >= 300000L && drop > 0) {
                    double rate = drop / (onBatMs / 3600000.0);
                    double estHours = rate > 0.1 ? (lvl / rate) : 0.0;
                    sb.append(String.format(Locale.US, "Rata-rata   : %.1f%%/jam (~%s tersisa)\n", rate, formatDuration((long) (estHours * 3600000.0))));
                }
            }
        }
        sb.append("Penuh akhir : ").append(lastFull > 0L
                ? new SimpleDateFormat("d MMM HH:mm", new Locale("id", "ID")).format(new Date(lastFull))
                : "Belum tercatat");
        tvStatsBody.setText(sb.toString());
    }

    private static String healthLabel(int health) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "Baik";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "Panas";
            case BatteryManager.BATTERY_HEALTH_COLD: return "Dingin";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "Overvolt";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "Rusak";
            default: return "Normal";
        }
    }

    private static String formatDuration(long ms) {
        if (ms <= 0L) return "Baru saja";
        long totalMin = ms / 60000L;
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        return h <= 0L ? (m + " menit") : (h + " jam " + m + " mnt");
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePolicyButtons();
        if (!receiverRegistered) {
            try {
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_BATTERY_CHANGED);
                f.addAction(BatteryPolicy.ACTION_STATE_CHANGED);
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(liveReceiver, f, RECEIVER_NOT_EXPORTED);
                } else {
                    registerReceiver(liveReceiver, f);
                }
                receiverRegistered = true;
                Intent sticky = BatteryPolicy.readStickyBatteryIntent(this);
                if (sticky != null) renderSnapshot(BatteryPolicy.readSnapshot(this, sticky));
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onPause() {
        if (receiverRegistered) {
            try { unregisterReceiver(liveReceiver); } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
        super.onPause();
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0F172A"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor("#1E293B"));
        card.setBackground(bg);
        return card;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        return lp;
    }

    private LinearLayout.LayoutParams marginTop(int topPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topPx;
        return lp;
    }

    private TextView makeSectionTitle(String label, String colorHex) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.parseColor(colorHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView makeActionButton(String label, String bgHex) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.parseColor("#334155"));
        tv.setBackground(bg);
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}

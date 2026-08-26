package com.termux.x11;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.termux.x11.utils.SystemInfoHelper;

import java.util.List;
import java.util.Locale;

/**
 * Task Manager: shows live system info and running processes.
 * Accessible from Diagnostics or Preferences.
 */
public class TaskManagerActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private boolean running = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        scroll.addView(root);
        setContentView(scroll);

        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        running = true;
        handler.postDelayed(refreshRunnable, 2000);
    }

    @Override
    protected void onPause() {
        running = false;
        handler.removeCallbacks(refreshRunnable);
        super.onPause();
    }

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            if (running) { refresh(); handler.postDelayed(this, 2000); }
        }
    };

    private void refresh() {
        root.removeAllViews();

        // ── System overview ──────────────────────────────────────────────
        root.addView(sectionHeader("System Overview"));

        // CPU
        float cpuPct = SystemInfoHelper.getCpuUsagePercent();
        int cpuFreq = SystemInfoHelper.getCpuFreqKHz();
        int cpuMax = SystemInfoHelper.getCpuFreqMaxKHz();
        int cpuCores = SystemInfoHelper.getCpuCores();
        int cpuTemp = SystemInfoHelper.getCpuTempMilliC();
        root.addView(infoRow("CPU",
            String.format(Locale.US, "%.1f%% @ %d/%d MHz (%d cores%s)",
                cpuPct,
                cpuFreq > 0 ? cpuFreq / 1000 : 0,
                cpuMax > 0 ? cpuMax / 1000 : 0,
                cpuCores,
                cpuTemp > 0 ? String.format(Locale.US, ", %d°C", cpuTemp / 1000) : "")));

        // Memory
        long[] mem = SystemInfoHelper.getMemoryInfo();
        long totalMB = mem[0] / 1024;
        long usedMB = mem[2] / 1024;
        long availMB = mem[1] / 1024;
        float memPct = mem[0] > 0 ? (float) usedMB / totalMB * 100 : 0;
        root.addView(infoRow("RAM",
            String.format(Locale.US, "%d / %d MB (%.0f%% used, %d MB free)",
                usedMB, totalMB, memPct, availMB)));

        // GPU
        int gpuTemp = SystemInfoHelper.getGpuTempMilliC();
        String gpuInfo = gpuTemp > 0 ? String.format(Locale.US, "%d°C", gpuTemp / 1000) : "unavailable";
        root.addView(infoRow("GPU Temp", gpuInfo));

        // Battery
        int batTemp = SystemInfoHelper.getBatteryTempMilliC(this);
        String batInfo = batTemp > 0 ? String.format(Locale.US, "%.1f°C", batTemp / 10.0) : "unavailable";
        root.addView(infoRow("Battery Temp", batInfo));

        // Storage
        long[] storage = SystemInfoHelper.getStorageInfo();
        root.addView(infoRow("Storage",
            String.format(Locale.US, "%d / %d MB used", storage[2], storage[0])));

        // ── Process list ─────────────────────────────────────────────────
        root.addView(sectionHeader("Processes"));

        int procCount = SystemInfoHelper.getProcessCount();
        root.addView(infoRow("Total processes", String.valueOf(procCount)));

        List<SystemInfoHelper.ProcessInfo> procs = SystemInfoHelper.getProcessListJava(null);
        // Sort by RSS descending
        procs.sort((a, b) -> Long.compare(b.rssKB, a.rssKB));

        // Show top 40 processes
        int limit = Math.min(procs.size(), 40);
        for (int i = 0; i < limit; i++) {
            SystemInfoHelper.ProcessInfo p = procs.get(i);
            String memStr = p.rssKB > 1024 * 1024 ?
                    String.format(Locale.US, "%.1f GB", p.rssKB / (1024.0 * 1024.0)) :
                    String.format(Locale.US, "%.0f MB", p.rssKB / 1024.0);

            String stateColor;
            switch (p.state) {
                case "R": stateColor = "\u001b[32m"; break; // running = green
                case "S": stateColor = "\u001b[36m"; break; // sleeping = cyan
                case "D": stateColor = "\u001b[33m"; break; // disk sleep = yellow
                default:  stateColor = "\u001b[0m"; break;
            }

            root.addView(procRow(p.pid, p.cmd, memStr, p.state));
        }

        if (procs.size() > limit) {
            root.addView(infoRow("", "... and " + (procs.size() - limit) + " more"));
        }
    }

    // ── UI Helpers ──────────────────────────────────────────────────────

    private View sectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF4488FF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(16), 0, dp(8));
        return tv;
    }

    private View infoRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, dp(4));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(0xFFAAAAAA);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        lbl.setTypeface(null, Typeface.BOLD);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(lbl);

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(0xFFEEEEEE);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        val.setTypeface(Typeface.MONOSPACE);
        row.addView(val);

        return row;
    }

    private View procRow(int pid, String cmd, String mem, String state) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(2), dp(8), dp(2));

        // State badge
        TextView stateTv = new TextView(this);
        stateTv.setText(state);
        stateTv.setTextColor(Color.WHITE);
        stateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        stateTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        stateTv.setGravity(Gravity.CENTER);
        GradientDrawable stateBg = new GradientDrawable();
        stateBg.setCornerRadius(dp(4));
        switch (state) {
            case "R": stateBg.setColor(0xFF228833); break;
            case "S": stateBg.setColor(0xFF226688); break;
            case "D": stateBg.setColor(0xFF886622); break;
            default:  stateBg.setColor(0xFF555555); break;
        }
        stateTv.setBackground(stateBg);
        stateTv.setPadding(dp(6), dp(2), dp(6), dp(2));
        row.addView(stateTv);

        // PID
        TextView pidTv = new TextView(this);
        pidTv.setText(String.format(Locale.US, "%6d", pid));
        pidTv.setTextColor(0xFF888888);
        pidTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pidTv.setTypeface(Typeface.MONOSPACE);
        pidTv.setPadding(dp(8), 0, 0, 0);
        row.addView(pidTv);

        // Command
        TextView cmdTv = new TextView(this);
        // Truncate long commands
        String shortCmd = cmd.length() > 48 ? cmd.substring(0, 45) + "..." : cmd;
        cmdTv.setText(shortCmd);
        cmdTv.setTextColor(0xFFDDDDDD);
        cmdTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        cmdTv.setTypeface(Typeface.MONOSPACE);
        cmdTv.setMaxLines(1);
        cmdTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cmdTv.setPadding(dp(8), 0, 0, 0);
        row.addView(cmdTv);

        // Memory
        TextView memTv = new TextView(this);
        memTv.setText(mem);
        memTv.setTextColor(0xFFAAAAFF);
        memTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        memTv.setTypeface(Typeface.MONOSPACE);
        memTv.setPadding(dp(8), 0, 0, 0);
        row.addView(memTv);

        return row;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, getResources().getDisplayMetrics());
    }
}

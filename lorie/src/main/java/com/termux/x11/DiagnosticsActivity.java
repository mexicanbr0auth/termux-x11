package com.termux.x11;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Fork: real device diagnostics screen.
 *
 * Everything shown is queried at runtime: Vulkan devices through libvulkan.so, EGL/GLES
 * strings through the renderer's own context, CPU architecture, Android version, memory,
 * and the current rendering-related preferences. Export shares a plain-text report via the
 * system share sheet and keeps a copy in the app's external files directory.
 */
public class DiagnosticsActivity extends AppCompatActivity {
    private TextView reportView;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        setContentView(scroll);

        reportView = new TextView(this);
        reportView.setTextIsSelectable(true);
        reportView.setTypeface(android.graphics.Typeface.MONOSPACE);
        reportView.setPadding(32, 32, 32, 32);
        reportView.setTextSize(12f);
        scroll.addView(reportView);

        android.widget.LinearLayout buttons = new android.widget.LinearLayout(this);
        buttons.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        Button refresh = new Button(this);
        refresh.setText(R.string.lorie_pref_diagnostics_refresh);
        refresh.setOnClickListener(v -> loadReport());
        Button copy = new Button(this);
        copy.setText(R.string.lorie_pref_diagnostics_copy);
        copy.setOnClickListener(v -> copyReport());
        Button export = new Button(this);
        export.setText(R.string.lorie_pref_diagnostics_export);
        export.setOnClickListener(v -> exportReport());
        buttons.addView(refresh);
        buttons.addView(copy);
        buttons.addView(export);
        scroll.addView(buttons);

        loadReport();
    }

    private void loadReport() {
        reportView.setText(R.string.lorie_pref_diagnostics_loading);
        // Detection touches dlopen/Vulkan instance creation; keep that off the UI thread.
        new Thread(() -> {
            final String report = buildReport();
            runOnUiThread(() -> reportView.setText(report));
        }, "tx11-diagnostics").start();
    }

    private String buildReport() {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("Termux:X11 fork - device diagnostics\n");
        sb.append("====================================\n\n");

        sb.append("[Device]\n");
        sb.append("Model: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Board: ").append(Build.BOARD).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("ABI: ").append(android.text.TextUtils.join(", ", Build.SUPPORTED_ABIS)).append('\n');

        sb.append("\n[App]\n");
        try {
            sb.append("Version: ").append(getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName).append('\n');
        } catch (Exception ignored) {}

        sb.append("\n[GPU / Vulkan / EGL / GLES - native detection]\n");
        sb.append(LorieView.getNativeDiagnostics()).append('\n');

        sb.append("\n[Live renderer]\n");
        sb.append("FPS now: ").append(String.format(java.util.Locale.US, "%.1f", LorieView.getRendererFps())).append('\n');
        sb.append("Average frame time: ").append(String.format(java.util.Locale.US, "%.1f ms", LorieView.getRendererAvgFrameMs())).append('\n');
        sb.append("Active backend: ").append(LorieView.getRendererBackendName()).append('\n');

        sb.append("\n[Memory]\n");
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mem);
            sb.append("Total device RAM: ").append(mem.totalMem / (1024 * 1024)).append(" MB\n");
            sb.append("Available now: ").append(mem.availMem / (1024 * 1024)).append(" MB\n");
            sb.append("Threshold (low memory): ").append(mem.threshold / (1024 * 1024)).append(" MB\n");
        }

        sb.append("\n[Rendering preferences]\n");
        Prefs prefs = MainActivity.getPrefs();
        for (String key : new String[]{"renderBackend", "framePacing", "fpsLimit", "renderScale",
                "perfProfile", "gameMode", "hudEnabled", "hudMode",
                "displayResolutionMode", "displayScale", "displayFilteringMode"}) {
            Object value = prefs.get().getAll().get(key);
            sb.append(key).append(": ").append(value != null ? value : "<default>").append('\n');
        }
        sb.append("\nX screen: ");
        MainActivity activity = MainActivity.getInstance();
        if (activity != null && activity.getLorieView() != null) {
            android.graphics.Point p = activity.getLorieView().getScreenSize();
            sb.append(p != null ? p.x + "x" + p.y : "not connected");
        } else
            sb.append("activity unavailable");
        sb.append('\n');
        sb.append("Connected to X server: ")
          .append(activity != null && activity.getLorieView() != null && activity.getLorieView().connected())
          .append('\n');

        return sb.toString();
    }

    private void copyReport() {
        CharSequence text = reportView.getText();
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("Termux:X11 diagnostics", text));
        Toast.makeText(this, R.string.lorie_pref_diagnostics_copied, Toast.LENGTH_SHORT).show();
    }

    private void exportReport() {
        String text = reportView.getText().toString();
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null)
                dir = getFilesDir();
            File file = new File(dir, "termux-x11-diagnostics-" + System.currentTimeMillis() + ".txt");
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }

            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.lorie_pref_diagnostics_export_subject));
            share.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(share, getString(R.string.lorie_pref_diagnostics_export)));
            Toast.makeText(this, getString(R.string.lorie_pref_diagnostics_saved_to, file.getAbsolutePath()),
                    Toast.LENGTH_LONG).show();
        } catch (IOException e) {
            Toast.makeText(this, getString(R.string.lorie_pref_diagnostics_export_failed, e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }
}

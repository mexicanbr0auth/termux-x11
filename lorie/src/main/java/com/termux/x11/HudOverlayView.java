package com.termux.x11;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.x11.utils.HudConfig;
import com.termux.x11.utils.SystemInfoHelper;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.List;
import java.util.Locale;

/**
 * Fork: real on-screen performance HUD, drawn over the LorieView surface.
 *
 * Every value shown is actually measured:
 *  - FPS and frame time come from the native renderer (LorieView.getRendererFps()...),
 *  - CPU% is the process's own jiffies delta from /proc/self/stat,
 *  - RAM comes from ActivityManager.MemoryInfo (device-wide available memory),
 *  - battery temperature from BatteryManager.
 *
 * Values that cannot be obtained without privileges (per-application GPU usage) are
 * deliberately not displayed.
 */
public class HudOverlayView extends View {
    private static final int UPDATE_INTERVAL_MS = 250;

    private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder lines = new StringBuilder();

    private String mode = HudConfig.MODE_BASIC;
    private String position = HudConfig.POSITION_TOP_LEFT;
    private float textSizeSp = HudConfig.textSizeSp(HudConfig.SIZE_MEDIUM);
    private float alpha = 0.8f;
    private boolean running = false;

    // Previous /proc/self/stat sample for the CPU% delta.
    private long prevWorkJiffies = -1;
    private long prevSampleElapsedMs = -1;
    private float cpuUsagePercent = -1f;
    private float batteryTemp = -1f;
    private long lastBatteryReadMs = 0;

    private final Runnable updateTick = new Runnable() {
        @Override public void run() {
            refreshValues();
            invalidate();
            if (running)
                handler.postDelayed(this, UPDATE_INTERVAL_MS);
        }
    };

    public HudOverlayView(@NonNull Context context) {
        super(context);
        init();
    }

    public HudOverlayView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setColor(Color.rgb(0xC8, 0xE6, 0xC9)); // light green, readable over dark content
        backgroundPaint.setColor(Color.argb(140, 0, 0, 0));
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void configure(@NonNull String mode, @NonNull String position, @NonNull String size, int transparencyPercent) {
        this.mode = HudConfig.isValidMode(mode) ? mode : HudConfig.MODE_BASIC;
        this.position = HudConfig.isValidPosition(position) ? position : HudConfig.POSITION_TOP_LEFT;
        this.textSizeSp = HudConfig.textSizeSp(HudConfig.isValidSize(size) ? size : HudConfig.SIZE_MEDIUM);
        this.alpha = HudConfig.alphaForTransparency(transparencyPercent);
        invalidate();
    }

    public void start() {
        if (running)
            return;
        running = true;
        handler.post(updateTick);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(updateTick);
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void refreshValues() {
        List<String> fields = HudConfig.fieldsForMode(mode);
        lines.setLength(0);

        for (String field : fields) {
            switch (field) {
                case HudConfig.FIELD_FPS:
                    lines.append("FPS: ").append(String.format(Locale.US, "%.1f", LorieView.getRendererFps())).append('\n');
                    break;
                case HudConfig.FIELD_FRAMETIME:
                    lines.append("Frame: ").append(String.format(Locale.US, "%.1f ms", LorieView.getRendererAvgFrameMs())).append('\n');
                    break;
                case HudConfig.FIELD_BACKEND:
                    lines.append("GPU: ").append(LorieView.getRendererBackendName()).append('\n');
                    break;
                case HudConfig.FIELD_RESOLUTION:
                    MainActivity activity = MainActivity.getInstance();
                    if (activity != null && activity.getLorieView() != null) {
                        android.graphics.Point p = activity.getLorieView().getScreenSize();
                        if (p != null)
                            lines.append("Res: ").append(p.x).append('x').append(p.y).append('\n');
                    }
                    break;
                case HudConfig.FIELD_TOTAL_FRAMES:
                    lines.append("Total: ").append(LorieView.getRendererTotalFrames()).append('\n');
                    break;
                case HudConfig.FIELD_CPU:
                    sampleCpuUsage();
                    if (cpuUsagePercent >= 0)
                        lines.append("CPU: ").append(String.format(Locale.US, "%.0f%%", cpuUsagePercent)).append('\n');
                    break;
                case HudConfig.FIELD_CPU_FREQ: {
                    int freq = SystemInfoHelper.getCpuFreqKHz();
                    int maxFreq = SystemInfoHelper.getCpuFreqMaxKHz();
                    if (freq > 0)
                        lines.append("Freq: ").append(freq / 1000).append('/').append(maxFreq / 1000).append(" MHz").append('\n');
                    break;
                }
                case HudConfig.FIELD_CPU_TEMP: {
                    int temp = SystemInfoHelper.getCpuTempMilliC();
                    if (temp > 0)
                        lines.append("CPU temp: ").append(String.format(Locale.US, "%d°C", temp / 1000)).append('\n');
                    break;
                }
                case HudConfig.FIELD_RAM: {
                    ActivityManager am = (ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
                    ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
                    if (am != null) {
                        am.getMemoryInfo(mem);
                        lines.append("RAM free: ").append(mem.availMem / (1024 * 1024)).append(" MB").append('\n');
                    }
                    break;
                }
                case HudConfig.FIELD_BATTERY_TEMP:
                    sampleBatteryTemp();
                    if (batteryTemp >= 0)
                        lines.append("Batt: ").append(String.format(Locale.US, "%.1f°C", batteryTemp)).append('\n');
                    break;
                case HudConfig.FIELD_GPU_TEMP: {
                    int gpuTemp = SystemInfoHelper.getGpuTempMilliC();
                    if (gpuTemp > 0)
                        lines.append("GPU: ").append(String.format(Locale.US, "%d°C", gpuTemp / 1000)).append('\n');
                    break;
                }
                case HudConfig.FIELD_PROCS: {
                    int count = SystemInfoHelper.getProcessCount();
                    if (count > 0)
                        lines.append("Procs: ").append(count).append('\n');
                    break;
                }
                default:
                    break;
            }
        }

        if (lines.length() > 0 && lines.charAt(lines.length() - 1) == '\n')
            lines.setLength(lines.length() - 1);
    }

    /**
     * CPU% of our own process across all cores: (utime+stime jiffies delta) divided by the
     * wall-clock budget of the interval, i.e. elapsed_seconds * USER_HZ(100) * core_count.
     */
    private void sampleCpuUsage() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String[] parts = reader.readLine().trim().split("\\s+");
            // fields: pid(0) comm(1) state(2) ppid(3) pgrp(4) session(5) tty(6) tpgid(7) flags(8)
            //         minflt(9) cminflt(10) majflt(11) cmajflt(12) utime(13) stime(14) ...
            long work = Long.parseLong(parts[13]) + Long.parseLong(parts[14]);
            long nowMs = SystemClock.elapsedRealtime();

            if (prevWorkJiffies >= 0 && nowMs > prevSampleElapsedMs) {
                double budget = (nowMs - prevSampleElapsedMs) * 100.0 * Runtime.getRuntime().availableProcessors() / 1000.0;
                cpuUsagePercent = budget > 0 ? (float) Math.min(100f, 100f * (work - prevWorkJiffies) / budget) : -1f;
            }
            prevWorkJiffies = work;
            prevSampleElapsedMs = nowMs;
        } catch (Exception ignored) {
            cpuUsagePercent = -1f;
        }
    }

    private void sampleBatteryTemp() {
        long now = System.currentTimeMillis();
        if (now - lastBatteryReadMs < 5000)
            return; // battery polls are not free; a second-resolution value is plenty.
        lastBatteryReadMs = now;
        // BATTERY_PROPERTY_TEMPERATURE is not in the public android.jar; the sticky
        // ACTION_BATTERY_CHANGED broadcast is the guaranteed-public way to read it.
        Intent intent = getContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent != null) {
            int tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            batteryTemp = tenths != Integer.MIN_VALUE ? tenths / 10f : -1f;
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (lines.length() == 0)
            return;

        textPaint.setTextSize(textSizeSp * getResources().getDisplayMetrics().scaledDensity);
        textPaint.setShadowLayer(2f, 0, 0, Color.BLACK);
        textPaint.setAlpha((int) (255 * alpha));

        float lineSpacing = textPaint.getTextSize() * 0.25f;
        float pad = textPaint.getTextSize() * 0.5f;
        float textWidth = 0;
        String[] split = lines.toString().split("\n");
        for (String line : split)
            textWidth = Math.max(textWidth, textPaint.measureText(line));
        float height = split.length * textPaint.getTextSize() + (split.length - 1) * lineSpacing;

        boolean right = position.equals(HudConfig.POSITION_TOP_RIGHT) || position.equals(HudConfig.POSITION_BOTTOM_RIGHT);
        boolean bottom = position.equals(HudConfig.POSITION_BOTTOM_LEFT) || position.equals(HudConfig.POSITION_BOTTOM_RIGHT);

        float left = right ? getWidth() - getPaddingLeft() - textWidth - 2 * pad : getPaddingLeft();
        float top = bottom ? getHeight() - getPaddingBottom() - height - 2 * pad : getPaddingTop();

        bounds.set(Math.max(0, left - pad), Math.max(0, top - pad),
                Math.min(getWidth(), left + textWidth + pad), Math.min(getHeight(), top + height + pad));
        backgroundPaint.setAlpha((int) (140 * alpha));
        canvas.drawRoundRect(bounds, 8, 8, backgroundPaint);

        float y = top + textPaint.getTextSize();
        for (String line : split) {
            canvas.drawText(line, left, y, textPaint);
            y += textPaint.getTextSize() + lineSpacing;
        }
    }
}

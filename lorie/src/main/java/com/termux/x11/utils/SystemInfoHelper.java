package com.termux.x11.utils;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native + Java system info for the fork's Task Manager, Diagnostics, and HUD.
 *
 * Native methods (JNI in activity.cpp) provide Vulkan/EGL/GLES/CPU/device detection
 * and live process enumeration.  Java helpers add RAM, storage, and battery via
 * standard Android APIs.
 */
public final class SystemInfoHelper {
    private static final String TAG = "SystemInfoHelper";

    private SystemInfoHelper() {}

    // ── Native methods (registered in activity.cpp JNI_OnLoad) ──────────

    /** Full JSON diagnostics (Vulkan, EGL, GLES, CPU, device, memory, GPU temp). */
    public static native String getSystemInfoJson();

    /** Instantaneous aggregate CPU usage percent (0-100) from /proc/stat. */
    public static native float getCpuUsagePercent();

    /** JSON array of all processes: [{pid,cmd,rssKB,cpuTicks}, ...]. */
    public static native String getProcessList();

    /** Total number of processes. */
    public static native int getProcessCount();

    // ── Java-side live data ─────────────────────────────────────────────

    /** Reads /proc/meminfo and returns [totalKB, availKB, usedKB]. */
    public static long[] getMemoryInfo() {
        long total = 0, avail = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("MemTotal:"))
                    total = parseKB(line);
                else if (line.startsWith("MemAvailable:")) {
                    avail = parseKB(line);
                    break;
                }
            }
        } catch (IOException ignored) {}
        if (total == 0) total = Runtime.getRuntime().maxMemory() / 1024;
        return new long[]{total, avail, total - avail};
    }

    /** Current CPU frequency in KHz for cpu0, or -1 if unreadable. */
    public static int getCpuFreqKHz() {
        return readIntFile("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq");
    }

    /** Max CPU frequency in KHz for cpu0, or -1 if unreadable. */
    public static int getCpuFreqMaxKHz() {
        return readIntFile("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");
    }

    /** GPU temperature in millidegrees Celsius, or -1 if unavailable. */
    public static int getGpuTempMilliC() {
        String[] paths = {
            "/sys/class/thermal/thermal_zone0/temp",
            "/sys/class/thermal/thermal_zone1/temp",
            "/sys/class/kgsl/kgsl-3d0/temp",
        };
        for (String path : paths) {
            int v = readIntFile(path);
            if (v > 0) return v;
        }
        return -1;
    }

    /** CPU temperature from thermal zones, or -1. */
    public static int getCpuTempMilliC() {
        // Read all thermal zones, find one named "cpu" or "tsens"
        try {
            File dir = new File("/sys/class/thermal");
            File[] zones = dir.listFiles();
            if (zones != null) {
                for (File zone : zones) {
                    String type = readFile(zone + "/type").trim().toLowerCase();
                    if (type.contains("cpu") || type.contains("tsens_tz_sensor")) {
                        int temp = readIntFile(zone + "/temp");
                        if (temp > 0) return temp;
                    }
                }
            }
        } catch (Exception ignored) {}
        return -1;
    }

    /** Battery temperature in degrees Celsius (×10 for one decimal), or -1. */
    public static int getBatteryTempMilliC(@NonNull Context ctx) {
        try {
            android.content.Intent intent = ctx.registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int temp = intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1);
                return temp; // already in tenths of degrees
            }
        } catch (Exception ignored) {}
        return -1;
    }

    /** Storage info: [totalMB, freeMB, usedMB]. */
    public static long[] getStorageInfo() {
        StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
        long total = stat.getBlockCountLong() * stat.getBlockSizeLong() / (1024 * 1024);
        long free = stat.getAvailableBlocksLong() * stat.getBlockSizeLong() / (1024 * 1024);
        return new long[]{total, free, total - free};
    }

    /** Number of CPU cores. */
    public static int getCpuCores() {
        return Runtime.getRuntime().availableProcessors();
    }

    /** Reads a simple int from a sysfs/procfs file. */
    public static int readIntFile(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line = br.readLine();
            if (line != null) return Integer.parseInt(line.trim());
        } catch (Exception ignored) {}
        return -1;
    }

    /** Parsed process info from /proc/[pid]/stat. */
    public static class ProcessInfo {
        public final int pid;
        public final String cmd;
        public final long rssKB;
        public final long cpuTicks;
        public final String state;

        public ProcessInfo(int pid, String cmd, long rssKB, long cpuTicks, String state) {
            this.pid = pid;
            this.cmd = cmd;
            this.rssKB = rssKB;
            this.cpuTicks = cpuTicks;
            this.state = state;
        }
    }

    /** Reads live process list from /proc, filtered by optional name substring. */
    @NonNull
    public static List<ProcessInfo> getProcessListJava(@Nullable String filter) {
        List<ProcessInfo> result = new ArrayList<>();
        File procDir = new File("/proc");
        File[] entries = procDir.listFiles();
        if (entries == null) return result;

        for (File entry : entries) {
            int pid;
            try { pid = Integer.parseInt(entry.getName()); } catch (NumberFormatException e) { continue; }

            // Read cmdline
            String cmdline = readFile(entry + "/cmdline").replace("\0", " ").trim();
            if (cmdline.isEmpty()) continue;
            if (filter != null && !cmdline.toLowerCase().contains(filter.toLowerCase())) continue;

            // Read status
            String state = "";
            long rssKB = 0;
            long cpuTicks = 0;
            try (BufferedReader br = new BufferedReader(new FileReader(entry + "/status"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("State:")) state = line.substring(6).trim().split("\\s+")[0];
                    if (line.startsWith("VmRSS:")) rssKB = parseKB(line);
                }
            } catch (IOException ignored) {}

            // Read stat for cpu ticks
            try (BufferedReader br = new BufferedReader(new FileReader(entry + "/stat"))) {
                String line = br.readLine();
                if (line != null) {
                    int closeParen = line.lastIndexOf(')');
                    if (closeParen > 0) {
                        String[] fields = line.substring(closeParen + 2).split("\\s+");
                        if (fields.length >= 13) {
                            cpuTicks = Long.parseLong(fields[11]) + Long.parseLong(fields[12]);
                        }
                    }
                }
            } catch (Exception ignored) {}

            result.add(new ProcessInfo(pid, cmdline, rssKB, cpuTicks, state));
        }
        return result;
    }

    private static long parseKB(String line) {
        String[] parts = line.split("\\s+");
        if (parts.length >= 2) {
            try { return Long.parseLong(parts[1]); } catch (NumberFormatException e) { /* ignore */ }
        }
        return 0;
    }

    private static String readFile(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        } catch (IOException e) { return ""; }
    }
}

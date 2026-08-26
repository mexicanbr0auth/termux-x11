package com.termux.x11.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * Generic named-profile storage for the fork (performance profiles, sessions).
 *
 * A profile is a flat set of key=value pairs - a subset of preference keys - stored as one
 * {@link Properties} file per profile under a dedicated directory. Deliberately based on
 * java.util.Properties instead of org.json so it works in plain JVM unit tests without any
 * Android stubs.
 */
public final class ProfileStore {
    /** Preference keys a profile is allowed to capture. Everything else is ignored. */
    public static final List<String> CAPTURABLE_KEYS = Collections.unmodifiableList(new ArrayList<>(List.of(
            "renderBackend", "framePacing", "fpsLimit", "renderScale", "perfProfile",
            "displayResolutionMode", "displayScale", "displayResolutionExact", "displayResolutionCustom",
            "displayFilteringMode", "adjustResolution", "displayStretch",
            "fullscreen", "pointerCapture", "showAdditionalKbd", "useTerminalStyling"
    )));

    private final File dir;

    public ProfileStore(@NonNull File profilesDir) {
        dir = profilesDir;
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    @NonNull
    public File getDirectory() {
        return dir;
    }

    /** @return sorted list of existing profile names (file names minus the .profile suffix). */
    @NonNull
    public List<String> list() {
        String[] files = dir.list((d, name) -> name.endsWith(".profile"));
        if (files == null)
            return new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (String file : files)
            names.add(file.substring(0, file.length() - ".profile".length()));
        Collections.sort(names);
        return names;
    }

    public boolean exists(@NonNull String name) {
        return fileFor(name).exists();
    }

    /**
     * Writes a profile atomically (temp file + rename) so a crash mid-write cannot truncate
     * an existing profile.
     */
    public void save(@NonNull String name, @NonNull Properties properties) throws IOException {
        if (!isValidName(name))
            throw new IllegalArgumentException("Invalid profile name: " + name);
        File target = fileFor(name);
        File tmp = new File(dir, name + ".profile.tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            properties.store(out, "Termux:X11 fork profile");
        }
        if (!tmp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            if (!tmp.renameTo(target))
                throw new IOException("Could not move " + tmp + " to " + target);
        }
    }

    /** @return the stored properties, or an empty set when the profile does not exist. */
    @NonNull
    public Properties load(@NonNull String name) throws IOException {
        Properties result = new Properties();
        File file = fileFor(name);
        if (file.exists()) {
            try (InputStream in = new FileInputStream(file)) {
                result.load(in);
            }
        }
        return result;
    }

    public boolean delete(@NonNull String name) {
        return fileFor(name).delete();
    }

    /**
     * Filters arbitrary preference key/value pairs down to the capturable subset.
     * Used when snapshotting current settings into a profile.
     */
    @NonNull
    public static Properties capture(@Nullable java.util.Map<String, String> source) {
        Properties result = new Properties();
        if (source == null)
            return result;
        for (String key : CAPTURABLE_KEYS) {
            String value = source.get(key);
            if (value != null)
                result.setProperty(key, value);
        }
        return result;
    }

    public static boolean isValidName(@Nullable String name) {
        if (name == null || name.isEmpty())
            return false;
        return name.matches("[A-Za-z0-9 _()\\-]{1,64}");
    }

    @NonNull
    private File fileFor(@NonNull String name) {
        return new File(dir, isValidName(name) ? name + ".profile" : "_invalid_.profile");
    }
}

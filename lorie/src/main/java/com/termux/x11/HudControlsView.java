package com.termux.x11;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.EditText;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.x11.utils.HudConfig;
import com.termux.x11.utils.Presets;
import com.termux.x11.utils.ProfileStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

/**
 * Floating HUD Controls panel: 3 built-in profiles (GAME / PC / FPS) with
 * edit, export and import support.
 *
 * Attach to an Activity's content FrameLayout.  The small handle is draggable;
 * tap it to expand the panel with profile buttons and actions.
 */
public class HudControlsView extends FrameLayout {

    private static final String PREF_HUD_CONTROLS = "hudControlsEnabled";
    private static final String PREF_HUD_POSITION  = "hudControlsPosition";
    private static final String HANDLE_TAG = "hud_handle";

    private SharedPreferences prefs;
    private ProfileStore profileStore;

    // Panel state
    private boolean expanded = false;
    private LinearLayout panel;

    // Draggable handle
    private View handle;
    private float touchOffsetX, touchOffsetY;
    private boolean dragging = false;

    // Currently selected profile for edit actions
    private String selectedProfile = "game";

    // Callback when profile is applied (MainActivity hooks into native)
    public interface ProfileListener {
        void onProfileApplied(String name);
    }
    private ProfileListener listener;

    public HudControlsView(@NonNull Context context) {
        super(context);
        init();
    }

    public HudControlsView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setTag(HANDLE_TAG);
        setClipChildren(false);

        prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
        profileStore = new ProfileStore(new java.io.File(
                getContext().getFilesDir(), "profiles/hud"));

        seedDefaults();
        buildHandle();
        buildPanel();
        restorePosition();
        setVisibility(View.GONE);
    }

    public void setProfileListener(@Nullable ProfileListener l) {
        listener = l;
    }

    /** Call from MainActivity.onResume() to re-apply visibility. */
    public void refreshVisibility() {
        boolean enabled = prefs.getBoolean(PREF_HUD_CONTROLS, false);
        setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled) expanded = false;
        updatePanelVisibility();
    }

    // ── Default profiles ───────────────────────────────────────────────────

    private void seedDefaults() {
        try {
            if (!profileStore.exists("game"))
                profileStore.save("game", buildDefaultProps("game"));
            if (!profileStore.exists("pc"))
                profileStore.save("pc", buildDefaultProps("pc"));
            if (!profileStore.exists("fps"))
                profileStore.save("fps", buildDefaultProps("fps"));
        } catch (Exception ignored) {
        }
    }

    private Properties buildDefaultProps(String name) {
        Properties p = new Properties();
        switch (name) {
            case "game":
                p.setProperty("renderBackend", "auto");
                p.setProperty("framePacing", "auto");
                p.setProperty("fpsLimit", "off");
                p.setProperty("renderScale", "100");
                p.setProperty("fullscreen", "true");
                p.setProperty("pointerCapture", "true");
                break;
            case "pc":
                p.setProperty("renderBackend", "auto");
                p.setProperty("framePacing", "vsync");
                p.setProperty("fpsLimit", "60");
                p.setProperty("renderScale", "100");
                p.setProperty("fullscreen", "false");
                p.setProperty("pointerCapture", "false");
                break;
            case "fps":
                p.setProperty("renderBackend", "auto");
                p.setProperty("framePacing", "immediate");
                p.setProperty("fpsLimit", "off");
                p.setProperty("renderScale", "80");
                p.setProperty("fullscreen", "true");
                p.setProperty("pointerCapture", "true");
                break;
        }
        return p;
    }

    // ── Handle (small draggable button) ────────────────────────────────────

    private void buildHandle() {
        handle = new View(getContext());
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xDD4488FF);
        bg.setStroke(dp(2), 0xFFFFFFFF);
        handle.setBackground(bg);
        handle.setLayoutParams(new LayoutParams(dp(44), dp(44)));
        handle.setContentDescription("HUD Controls");
        handle.setAlpha(0.85f);

        LayoutParams lp = (LayoutParams) handle.getLayoutParams();
        lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        lp.setMarginEnd(dp(4));
        handle.setLayoutParams(lp);

        handle.setOnClickListener(v -> {
            if (!dragging) togglePanel();
        });
        handle.setOnTouchListener(this::onHandleTouch);

        addView(handle);
    }

    private boolean onHandleTouch(View v, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchOffsetX = event.getRawX() - v.getLeft();
                touchOffsetY = event.getRawY() - v.getTop();
                dragging = false;
                return false; // let click listener fire

            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - touchOffsetX - v.getLeft();
                float dy = event.getRawY() - touchOffsetY - v.getTop();
                if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8))
                    dragging = true;
                if (dragging) {
                    FrameLayout.LayoutParams lp = (LayoutParams) v.getLayoutParams();
                    lp.setMargins(0, 0, 0, 0);
                    lp.gravity = Gravity.NO_GRAVITY;
                    v.setLayoutParams(lp);
                    v.setX(v.getX() + dx);
                    v.setY(v.getY() + dy);
                    savePosition();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return false;
        }
        return false;
    }

    // ── Panel ──────────────────────────────────────────────────────────────

    private void buildPanel() {
        panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));

        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setCornerRadius(dp(12));
        panelBg.setColor(0xF0222222);
        panelBg.setStroke(dp(1), 0xFF555555);
        panel.setBackground(panelBg);

        LayoutParams panelLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        panelLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        panelLp.setMarginEnd(dp(44));
        panel.setLayoutParams(panelLp);

        // Profile buttons row
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);

        String[] labels = {"GAME", "PC", "FPS"};
        String[] colors = {"#FF4444", "#4488FF", "#44BB44"};
        for (int i = 0; i < 3; i++) {
            String profile = Presets.HUD_PROFILES[i];
            TextView btn = makeButton(labels[i], colors[i]);
            btn.setOnClickListener(v -> applyProfile(profile));
            btn.setOnLongClickListener(v -> {
                selectedProfile = profile;
                showEditDialog(profile);
                return true;
            });
            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            btnLp.setMarginEnd(dp(6));
            row.addView(btn, btnLp);
        }
        panel.addView(row);

        // Actions row: Edit | Export | Import
        LinearLayout actions = new LinearLayout(getContext());
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(0, dp(6), 0, 0);

        TextView editBtn = makeSmallButton("Edit");
        editBtn.setOnClickListener(v -> showEditDialog(selectedProfile));

        TextView exportBtn = makeSmallButton("Export");
        exportBtn.setOnClickListener(v -> exportProfiles());

        TextView importBtn = makeSmallButton("Import");
        importBtn.setOnClickListener(v -> importProfiles());

        LinearLayout.LayoutParams smallLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        smallLp.setMarginEnd(dp(8));
        actions.addView(editBtn, smallLp);
        actions.addView(exportBtn, smallLp);
        actions.addView(importBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        panel.addView(actions);
        addView(panel);
        panel.setVisibility(View.GONE);
    }

    private TextView makeButton(String text, String colorHex) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setPadding(dp(16), dp(8), dp(16), dp(8));
        tv.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(8));
        bg.setColor(Color.parseColor(colorHex));
        tv.setBackground(bg);
        return tv;
    }

    private TextView makeSmallButton(String text) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextColor(0xFFBBBBBB);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setGravity(Gravity.CENTER);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(0xFF3A3A3A);
        bg.setStroke(dp(1), 0xFF666666);
        tv.setBackground(bg);
        return tv;
    }

    // ── Apply profile ──────────────────────────────────────────────────────

    private void applyProfile(String name) {
        try {
            Properties props = profileStore.load(name);
            Presets.applySession(prefs, props);
            Toast.makeText(getContext(), "Applied: " + name.toUpperCase(), Toast.LENGTH_SHORT).show();
            if (listener != null) listener.onProfileApplied(name);
        } catch (Exception e) {
            Toast.makeText(getContext(), "Failed to apply profile", Toast.LENGTH_SHORT).show();
        }
    }

    // ── Edit dialog ────────────────────────────────────────────────────────

    private void showEditDialog(String profileName) {
        try {
            Properties props = profileStore.load(profileName);

            Activity activity = (Activity) getContext();
            ScrollView scroll = new ScrollView(getContext());
            LinearLayout layout = new LinearLayout(getContext());
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(dp(20), dp(16), dp(20), dp(16));

            // Profile name
            TextView nameLabel = new TextView(getContext());
            nameLabel.setText("Profile Name");
            nameLabel.setTextColor(0xFFBBBBBB);
            layout.addView(nameLabel);

            EditText nameEdit = new EditText(getContext());
            nameEdit.setText(profileName);
            nameEdit.setEnabled(false); // built-in names are not renameable
            layout.addView(nameEdit);

            // Render backend spinner
            layout.addView(makeLabel("Render Backend"));
            Spinner backendSpinner = makeSpinner(
                    new String[]{"Auto", "Native (GLES)", "Vulkan (diag)", "Software"},
                    new String[]{"auto", "native", "gles", "software"},
                    props.getProperty("renderBackend", "auto"));
            layout.addView(backendSpinner);

            // Frame pacing spinner
            layout.addView(makeLabel("Frame Pacing"));
            Spinner pacingSpinner = makeSpinner(
                    new String[]{"Auto", "VSync", "Adaptive", "Immediate"},
                    new String[]{"auto", "vsync", "adaptive", "immediate"},
                    props.getProperty("framePacing", "auto"));
            layout.addView(pacingSpinner);

            // FPS limit
            layout.addView(makeLabel("FPS Limit: " + props.getProperty("fpsLimit", "off")));
            Spinner fpsSpinner = makeSpinner(
                    new String[]{"Off", "30", "60", "90", "120", "144"},
                    new String[]{"off", "30", "60", "90", "120", "144"},
                    props.getProperty("fpsLimit", "off"));
            layout.addView(fpsSpinner);

            // Render scale
            int scale = 100;
            try { scale = Integer.parseInt(props.getProperty("renderScale", "100")); } catch (Exception ignored) {}
            layout.addView(makeLabel("Render Scale: " + scale + "%"));
            final int[] scaleValue = {scale};
            SeekBar scaleBar = new SeekBar(getContext());
            scaleBar.setMax(75); // 25% to 100%
            scaleBar.setProgress(scale - 25);
            final TextView scaleLabel = (TextView) layout.getChildAt(layout.getChildCount() - 1);
            scaleBar.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    scaleValue[0] = progress + 25;
                    scaleLabel.setText("Render Scale: " + scaleValue[0] + "%");
                }
            });
            layout.addView(scaleBar);

            // Fullscreen toggle
            Switch fsSwitch = new Switch(getContext());
            fsSwitch.setText("Fullscreen");
            fsSwitch.setTextColor(0xFFBBBBBB);
            fsSwitch.setChecked(Boolean.parseBoolean(props.getProperty("fullscreen", "false")));
            layout.addView(fsSwitch);

            // Pointer capture toggle
            Switch pcSwitch = new Switch(getContext());
            pcSwitch.setText("Pointer Capture");
            pcSwitch.setTextColor(0xFFBBBBBB);
            pcSwitch.setChecked(Boolean.parseBoolean(props.getProperty("pointerCapture", "false")));
            layout.addView(pcSwitch);

            new AlertDialog.Builder(activity)
                    .setTitle("Edit: " + profileName.toUpperCase())
                    .setView(scroll)
                    .setPositiveButton("Save", (d, w) -> {
                        Properties newProps = new Properties();
                        newProps.setProperty("renderBackend", (String) backendSpinner.getSelectedItem());
                        newProps.setProperty("framePacing", (String) pacingSpinner.getSelectedItem());
                        newProps.setProperty("fpsLimit", (String) fpsSpinner.getSelectedItem());
                        newProps.setProperty("renderScale", String.valueOf(scaleValue[0]));
                        newProps.setProperty("fullscreen", String.valueOf(fsSwitch.isChecked()));
                        newProps.setProperty("pointerCapture", String.valueOf(pcSwitch.isChecked()));
                        try {
                            profileStore.save(profileName, newProps);
                            Toast.makeText(getContext(), "Saved: " + profileName.toUpperCase(),
                                    Toast.LENGTH_SHORT).show();
                        } catch (Exception e) {
                            Toast.makeText(getContext(), "Save failed", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(getContext(), "Could not load profile", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextColor(0xFFBBBBBB);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(0, dp(12), 0, dp(4));
        return tv;
    }

    private Spinner makeSpinner(String[] labels, String[] values, String current) {
        Spinner spinner = new Spinner(getContext());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(getContext(),
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                spinner.setSelection(i);
                break;
            }
        }
        return spinner;
    }

    // ── Export / Import ─────────────────────────────────────────────────────

    private void exportProfiles() {
        try {
            JSONObject root = new JSONObject();
            for (String name : Presets.HUD_PROFILES) {
                Properties props = profileStore.load(name);
                JSONObject obj = new JSONObject();
                for (String key : props.stringPropertyNames())
                    obj.put(key, props.getProperty(key));
                root.put(name, obj);
            }
            byte[] json = root.toString(2).getBytes(StandardCharsets.UTF_8);

            Activity activity = (Activity) getContext();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "termux-x11-hud-profiles.json");
            activity.startActivityForResult(intent, 1001);
            // Store bytes temporarily for the result handler
            pendingExportBytes = json;
        } catch (Exception e) {
            Toast.makeText(getContext(), "Export failed: " + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private byte[] pendingExportBytes;

    /** Called from MainActivity.onActivityResult when request == 1001. */
    public void onExportResult(int resultCode, @Nullable Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        try {
            Uri uri = data.getData();
            OutputStream out = getContext().getContentResolver().openOutputStream(uri);
            if (out != null && pendingExportBytes != null) {
                out.write(pendingExportBytes);
                out.close();
                Toast.makeText(getContext(), "Exported " + Presets.HUD_PROFILES.length + " profiles",
                        Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(getContext(), "Write failed", Toast.LENGTH_SHORT).show();
        }
        pendingExportBytes = null;
    }

    private void importProfiles() {
        Activity activity = (Activity) getContext();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        activity.startActivityForResult(intent, 1002);
    }

    /** Called from MainActivity.onActivityResult when request == 1002. */
    public void onImportResult(int resultCode, @Nullable Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        try {
            Uri uri = data.getData();
            InputStream in = getContext().getContentResolver().openInputStream(uri);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();

            JSONObject root = new JSONObject(sb.toString());
            int count = 0;
            for (String name : Presets.HUD_PROFILES) {
                if (root.has(name)) {
                    JSONObject obj = root.getJSONObject(name);
                    Properties props = new Properties();
                    for (java.util.Iterator<String> keys = obj.keys(); keys.hasNext(); ) {
                        String k = keys.next();
                        props.setProperty(k, obj.getString(k));
                    }
                    profileStore.save(name, props);
                    count++;
                }
            }
            Toast.makeText(getContext(), "Imported " + count + " profiles",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(getContext(), "Import failed: " + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    // ── Panel visibility ───────────────────────────────────────────────────

    private void togglePanel() {
        expanded = !expanded;
        updatePanelVisibility();
    }

    private void updatePanelVisibility() {
        panel.setVisibility(expanded ? View.VISIBLE : View.GONE);
    }

    // ── Position persistence ───────────────────────────────────────────────

    private void savePosition() {
        prefs.edit()
                .putString(PREF_HUD_POSITION,
                        handle.getX() + "," + handle.getY())
                .apply();
    }

    private void restorePosition() {
        String pos = prefs.getString(PREF_HUD_POSITION, null);
        if (pos != null) {
            String[] parts = pos.split(",");
            if (parts.length == 2) {
                try {
                    float x = Float.parseFloat(parts[0]);
                    float y = Float.parseFloat(parts[1]);
                    post(() -> {
                        handle.setX(x);
                        handle.setY(y);
                    });
                } catch (NumberFormatException ignored) {
                }
            }
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, getResources().getDisplayMetrics());
    }

    /** Simple no-op SeekBar listener for compile compatibility. */
    private static class SimpleSeekBarListener implements SeekBar.OnSeekBarChangeListener {
        @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {}
        @Override public void onStartTrackingTouch(SeekBar sb) {}
        @Override public void onStopTrackingTouch(SeekBar sb) {}
    }
}

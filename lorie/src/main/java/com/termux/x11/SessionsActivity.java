package com.termux.x11;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.termux.x11.utils.Presets;
import com.termux.x11.utils.ProfileStore;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Properties;

/**
 * Fork: sessions manager.
 *
 * A session is a named snapshot of rendering/output/input preferences captured from the
 * current settings. Applying a session writes its values back and re-applies them live.
 * Quick preset buttons expose the four performance profiles (balanced/performance/extreme/
 * battery) without needing to snapshot anything first.
 */
public class SessionsActivity extends AppCompatActivity {
    private ProfileStore store;
    private ArrayAdapter<String> adapter;
    private final ArrayList<String> sessionNames = new ArrayList<>();

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle(R.string.lorie_pref_sessions);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        setContentView(root);

        TextView hint = new TextView(this);
        hint.setText(R.string.lorie_pref_sessions_hint);
        hint.setPadding(32, 24, 32, 8);
        root.addView(hint);

        LinearLayout presetsRow = new LinearLayout(this);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] preset : new String[][]{
                {"Balanced", "balanced"}, {"Performance", "performance"},
                {"Extreme", "extreme"}, {"Battery", "battery"}}) {
            Button b = new Button(this);
            b.setText(preset[0]);
            b.setOnClickListener(v -> {
                Presets.applyPerformanceProfile(MainActivity.getPrefs().get(), preset[1]);
                triggerPreferenceRefresh();
                Toast.makeText(this, getString(R.string.lorie_pref_sessions_applied, preset[0]), Toast.LENGTH_SHORT).show();
            });
            presetsRow.addView(b);
        }
        root.addView(presetsRow);

        ListView list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, sessionNames);
        list.setAdapter(adapter);
        list.setOnItemClickListener(this::onItemClicked);
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmDelete(sessionNames.get(position));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        Button saveCurrent = new Button(this);
        saveCurrent.setText(R.string.lorie_pref_sessions_save_current);
        saveCurrent.setOnClickListener(v -> promptSaveCurrent());
        Button refresh = new Button(this);
        refresh.setText(R.string.lorie_pref_diagnostics_refresh);
        refresh.setOnClickListener(v -> reloadList());
        bottom.addView(saveCurrent);
        bottom.addView(refresh);
        root.addView(bottom);

        store = MainActivity.getProfileStore();
        reloadList();
    }

    private void reloadList() {
        sessionNames.clear();
        for (String name : store.list())
            if (!name.startsWith("_")) // internal snapshots (e.g. Game Mode backup) stay hidden
                sessionNames.add(name);
        adapter.notifyDataSetChanged();
    }

    private void promptSaveCurrent() {
        EditText input = new EditText(this);
        input.setHint(R.string.lorie_pref_sessions_name_hint);
        new AlertDialog.Builder(this)
                .setTitle(R.string.lorie_pref_sessions_save_current)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!ProfileStore.isValidName(name)) {
                        Toast.makeText(this, R.string.lorie_pref_sessions_invalid_name, Toast.LENGTH_LONG).show();
                        return;
                    }
                    try {
                        store.save(name, Presets.captureCurrent(MainActivity.getPrefs().get()));
                        reloadList();
                    } catch (IOException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void onItemClicked(AdapterView<?> parent, View view, int position, long id) {
        String name = sessionNames.get(position);
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage(R.string.lorie_pref_sessions_apply_confirm)
                .setPositiveButton(R.string.lorie_pref_sessions_apply, (dialog, which) -> {
                    try {
                        Properties session = store.load(name);
                        Presets.applySession(MainActivity.getPrefs().get(), session);
                        triggerPreferenceRefresh();
                        Toast.makeText(this, getString(R.string.lorie_pref_sessions_applied, name), Toast.LENGTH_SHORT).show();
                    } catch (IOException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmDelete(String name) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.lorie_pref_sessions_delete_confirm, name))
                .setPositiveButton(R.string.lorie_pref_sessions_delete, (dialog, which) -> {
                    store.delete(name);
                    reloadList();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The running activity re-reads all preferences on this broadcast-less hook. */
    private void triggerPreferenceRefresh() {
        MainActivity activity = MainActivity.getInstance();
        if (activity != null)
            activity.onPreferencesChanged("session");
    }
}

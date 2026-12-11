package com.hirakox.hvcam;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import rikka.shizuku.Shizuku;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final int REQUEST_PICK_VIDEO = 1001;
    private static final int REQUEST_STORAGE = 1002;
    private static final int REQUEST_SHIZUKU_PERMISSION = 77;
    private static final String PREF_ENGINE_SHIZUKU = "engine_shizuku";

    private HVcamConfig.Data config;
    private boolean updatingUi;
    private boolean copyingVideo;
    private boolean useShizukuEngine;
    private boolean fridaBusy;
    private boolean pendingFridaStart;
    private MaterialButton startFridaButton;
    private View lsposedButtonsRow;
    private View fridaButtonsRow;
    private boolean applyingScope;
    private MaterialButton applyScopeButton;
    private final ExecutorService background = Executors.newSingleThreadExecutor();

    private TextView statusText;
    private TextView statusInjectText;
    private View statusDot;
    private MaterialButton targetButton;
    private MaterialButton targetClearButton;
    private TextView targetSummary;
    private TextView videoNameText;
    private MaterialButton chooseVideoButton;
    private ChipGroup resPresetGroup;
    private Chip chipCustom;
    private TextInputLayout widthInputLayout;
    private TextInputLayout heightInputLayout;
    private TextInputEditText widthEdit;
    private TextInputEditText heightEdit;
    private SwitchMaterial switchModule;
    private SwitchMaterial switchAudio;
    private SwitchMaterial switchToast;
    private SwitchMaterial switchForceShow;
    private SwitchMaterial switchPrivateDir;

    private Chip[] presetChips;
    private int[][] presetValues;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.statusText);
        statusInjectText = findViewById(R.id.statusInjectText);
        statusDot = findViewById(R.id.statusDot);
        targetButton = findViewById(R.id.targetButton);
        targetClearButton = findViewById(R.id.targetClearButton);
        targetSummary = findViewById(R.id.targetSummary);
        videoNameText = findViewById(R.id.videoNameText);
        chooseVideoButton = findViewById(R.id.chooseVideoButton);
        resPresetGroup = findViewById(R.id.resPresetGroup);
        chipCustom = findViewById(R.id.chipCustom);
        widthInputLayout = findViewById(R.id.widthInputLayout);
        heightInputLayout = findViewById(R.id.heightInputLayout);
        widthEdit = findViewById(R.id.widthEdit);
        heightEdit = findViewById(R.id.heightEdit);
        switchModule = findViewById(R.id.switchModule);
        switchAudio = findViewById(R.id.switchAudio);
        switchToast = findViewById(R.id.switchToast);
        switchForceShow = findViewById(R.id.switchForceShow);
        switchPrivateDir = findViewById(R.id.switchPrivateDir);

        TextView versionText = findViewById(R.id.versionText);
        try {
            versionText.setText("HVcam " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
        } catch (Exception ignored) {
            versionText.setText("HVcam");
        }

        presetChips = new Chip[]{
                findViewById(R.id.chip480),
                findViewById(R.id.chip720),
                findViewById(R.id.chip1080),
                findViewById(R.id.chip1440),
                findViewById(R.id.chip4k)};
        presetValues = new int[][]{
                {854, 480}, {1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}};
        for (int i = 0; i < presetChips.length; i++) {
            final int index = i;
            presetChips[i].setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (isChecked && !updatingUi) {
                    int[] value = presetValues[index];
                    updatingUi = true;
                    widthEdit.setText(String.valueOf(value[0]));
                    heightEdit.setText(String.valueOf(value[1]));
                    updatingUi = false;
                    saveConfig(config.withResolution(value[0], value[1]));
                }
            });
        }
        chipCustom.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && !updatingUi) {
                applyResolutionFromFields();
            }
        });

        TextWatcher fieldWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!updatingUi) {
                    widthInputLayout.setError(null);
                    heightInputLayout.setError(null);
                    selectCustomChip();
                }
            }
        };
        widthEdit.addTextChangedListener(fieldWatcher);
        heightEdit.addTextChangedListener(fieldWatcher);
        View.OnFocusChangeListener focusListener = (view, hasFocus) -> {
            if (!hasFocus && !updatingUi) {
                applyResolutionFromFields();
            }
        };
        widthEdit.setOnFocusChangeListener(focusListener);
        heightEdit.setOnFocusChangeListener(focusListener);
        TextView.OnEditorActionListener editorAction = (view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyResolutionFromFields();
                view.clearFocus();
                return true;
            }
            return false;
        };
        widthEdit.setOnEditorActionListener(editorAction);
        heightEdit.setOnEditorActionListener(editorAction);

        switchModule.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingUi) saveConfig(config.withModuleEnabled(isChecked));
        });
        switchAudio.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingUi) saveConfig(config.withAudioEnabled(isChecked));
        });
        switchToast.setOnCheckedChangeListener((buttonView, isChecked) -> {
            // This switch is "Disable toast messages": checked == toasts off.
            if (!updatingUi) saveConfig(config.withToastEnabled(!isChecked));
        });
        switchForceShow.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingUi) saveConfig(config.withForceShow(isChecked));
        });
        switchPrivateDir.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!updatingUi) saveConfig(config.withPrivateDir(isChecked));
        });

        lsposedButtonsRow = findViewById(R.id.lsposedButtonsRow);
        fridaButtonsRow = findViewById(R.id.fridaButtonsRow);
        startFridaButton = findViewById(R.id.startFridaButton);
        startFridaButton.setOnClickListener(v -> startFridaViaRoot());
        findViewById(R.id.stopFridaButton).setOnClickListener(v -> stopFridaViaRoot());
        initEngineToggle();
        findViewById(R.id.openLsposedButton).setOnClickListener(v -> openLsposedManager());
        applyScopeButton = findViewById(R.id.applyScopeButton);
        applyScopeButton.setOnClickListener(v -> applyScopeViaRoot());
        targetButton.setOnClickListener(v -> showTargetPicker());
        targetClearButton.setOnClickListener(v -> {
            saveConfig(config.withTargetPackage(""));
            dispatchEngineApply();
        });
        chooseVideoButton.setOnClickListener(v -> openVideoPicker());

        config = HVcamConfig.loadFromPreferences(this);
        refreshUi();
        requestStorageAccessIfNeeded(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (config != null) {
            config = HVcamConfig.loadFromPreferences(this);
            refreshUi();
        }
    }

    @Override
    protected void onDestroy() {
        background.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // Config + UI refresh
    // ------------------------------------------------------------------

    private void saveConfig(HVcamConfig.Data data) {
        config = data;
        boolean sharedOk = HVcamConfig.save(this, data);
        if (!sharedOk) {
            Toast.makeText(this, R.string.permission_title, Toast.LENGTH_SHORT).show();
        }
        refreshUi();
    }

    private void refreshUi() {
        if (config == null) {
            return;
        }
        updatingUi = true;
        switchModule.setChecked(config.moduleEnabled);
        switchAudio.setChecked(config.audioEnabled);
        switchToast.setChecked(!config.toastEnabled);
        switchForceShow.setChecked(config.forceShow);
        switchPrivateDir.setChecked(config.privateDir);

        updateTargetUi();
        updateVideoUi();
        updateResolutionUi(config.resWidth, config.resHeight);
        updateStatusUi();
        updatingUi = false;
    }

    private void updateTargetUi() {
        String pkg = config.targetPackage;
        if (pkg == null || pkg.isEmpty()) {
            targetButton.setText(R.string.target_choose);
            targetSummary.setText(R.string.target_all_apps);
            targetClearButton.setVisibility(View.GONE);
        } else {
            targetButton.setText(appLabel(pkg));
            targetSummary.setText(pkg);
            targetClearButton.setVisibility(View.VISIBLE);
        }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return label != null && label.length() > 0 ? label.toString() : pkg;
        } catch (Exception e) {
            return pkg;
        }
    }

    private void updateVideoUi() {
        String name = config.videoName;
        if (name != null && !name.isEmpty()) {
            videoNameText.setText(name);
        } else if (HVcamConfig.sharedVideoFile().exists()) {
            videoNameText.setText(HVcamConfig.VIDEO_FILE_NAME);
        } else {
            videoNameText.setText(R.string.video_none);
        }
    }

    private void updateResolutionUi(int width, int height) {
        widthEdit.setText(String.valueOf(width));
        heightEdit.setText(String.valueOf(height));
        widthInputLayout.setError(null);
        heightInputLayout.setError(null);
        boolean matched = false;
        for (int i = 0; i < presetChips.length; i++) {
            boolean checked = presetValues[i][0] == width && presetValues[i][1] == height;
            presetChips[i].setChecked(checked);
            if (checked) {
                matched = true;
            }
        }
        chipCustom.setChecked(!matched);
    }

    private void selectCustomChip() {
        updatingUi = true;
        for (Chip chip : presetChips) {
            chip.setChecked(false);
        }
        chipCustom.setChecked(true);
        updatingUi = false;
    }

    private void updateStatusUi() {
        boolean videoReady = HVcamConfig.sharedVideoFile().exists();
        statusDot.setBackgroundResource(config.moduleEnabled && videoReady
                ? R.drawable.ic_status_ready : R.drawable.ic_status_idle);
        String module = getString(config.moduleEnabled ? R.string.status_module_on : R.string.status_module_off);
        String video = getString(videoReady ? R.string.status_ready : R.string.status_missing_video);
        statusText.setText(module + " · " + video + " · " + config.resWidth + "×" + config.resHeight);

        HVcamConfig.Status injected = HVcamConfig.loadStatus();
        if (injected == null) {
            statusInjectText.setText(useShizukuEngine ? R.string.status_never_injected_shizuku : R.string.status_never_injected);
        } else {
            CharSequence when = android.text.format.DateUtils.getRelativeTimeSpanString(
                    injected.timeMs, System.currentTimeMillis(),
                    android.text.format.DateUtils.MINUTE_IN_MILLIS);
            statusInjectText.setText(getString(R.string.status_injected, injected.packageName, when.toString()));
        }
    }

    private void openLsposedManager() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("org.lsposed.manager");
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(launch);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent explicit = new Intent(Intent.ACTION_MAIN);
            explicit.setClassName("org.lsposed.manager", "org.lsposed.manager.ui.activity.MainActivity");
            explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(explicit);
        } catch (Exception e) {
            Toast.makeText(this, R.string.lsposed_not_found, Toast.LENGTH_LONG).show();
        }
    }

    private void applyScopeViaRoot() {
        if (applyingScope || config == null) {
            return;
        }
        applyingScope = true;
        if (applyScopeButton != null) {
            applyScopeButton.setEnabled(false);
            applyScopeButton.setText(R.string.lsposed_scope_applying);
        }
        final String specificTarget = config.targetPackage == null ? "" : config.targetPackage;
        final List<String> targets = specificTarget.isEmpty()
                ? Arrays.asList(getResources().getStringArray(R.array.scope_recommended))
                : Collections.singletonList(specificTarget);
        background.execute(() -> {
            RootScopeHelper.Result result = RootScopeHelper.applyScope(
                    getPackageName(), targets, specificTarget);
            runOnUiThread(() -> {
                applyingScope = false;
                if (applyScopeButton != null) {
                    applyScopeButton.setEnabled(true);
                    applyScopeButton.setText(R.string.lsposed_apply_root);
                }
                showScopeResult(result, specificTarget);
            });
        });
    }

    private void showScopeResult(RootScopeHelper.Result result, String specificTarget) {
        int messageRes;
        switch (result) {
            case SUCCESS:
                messageRes = specificTarget.isEmpty()
                        ? R.string.lsposed_scope_applied_all
                        : R.string.lsposed_scope_applied;
                String text = specificTarget.isEmpty()
                        ? getString(messageRes)
                        : getString(messageRes, specificTarget);
                Toast.makeText(this, text, Toast.LENGTH_LONG).show();
                return;
            case ROOT_FAILED:
                messageRes = R.string.root_denied;
                break;
            default:
                messageRes = R.string.root_scope_failed;
                break;
        }
        new AlertDialog.Builder(this)
                .setMessage(messageRes)
                .setPositiveButton(R.string.positive, null)
                .setNeutralButton(R.string.lsposed_open, (dialog, which) -> openLsposedManager())
                .show();
    }

    private void dispatchEngineApply() {
        if (useShizukuEngine) {
            startFridaViaRoot();
        } else {
            applyScopeViaRoot();
        }
    }

    private void initEngineToggle() {
        MaterialButtonToggleGroup toggle = findViewById(R.id.engineToggle);
        useShizukuEngine = getSharedPreferences(HVcamConfig.PREFS_NAME, MODE_PRIVATE)
                .getBoolean(PREF_ENGINE_SHIZUKU, false);
        toggle.check(useShizukuEngine ? R.id.engineShizukuButton : R.id.engineRootButton);
        toggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            useShizukuEngine = checkedId == R.id.engineShizukuButton;
            getSharedPreferences(HVcamConfig.PREFS_NAME, MODE_PRIVATE)
                    .edit().putBoolean(PREF_ENGINE_SHIZUKU, useShizukuEngine).apply();
            updateEngineUi();
        });
        updateEngineUi();
        Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
            if (requestCode != REQUEST_SHIZUKU_PERMISSION) {
                return;
            }
            boolean pending = pendingFridaStart;
            pendingFridaStart = false;
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                if (pending) {
                    runOnUiThread(this::doStartFrida);
                }
            } else {
                runOnUiThread(() -> Toast.makeText(this, R.string.shizuku_permission_denied, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void updateEngineUi() {
        if (lsposedButtonsRow != null) {
            lsposedButtonsRow.setVisibility(useShizukuEngine ? View.GONE : View.VISIBLE);
        }
        if (fridaButtonsRow != null) {
            fridaButtonsRow.setVisibility(useShizukuEngine ? View.VISIBLE : View.GONE);
        }
        if (config != null) {
            updateStatusUi();
        }
    }

    private void startFridaViaRoot() {
        if (fridaBusy || config == null) {
            return;
        }
        if (!config.moduleEnabled) {
            saveConfig(config.withModuleEnabled(true));
        }
        if (useShizukuEngine) {
            boolean running;
            try {
                running = Shizuku.pingBinder();
            } catch (Exception e) {
                running = false;
            }
            if (!running) {
                showShizukuNotRunning();
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                pendingFridaStart = true;
                Shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION);
                return;
            }
        }
        doStartFrida();
    }

    private void doStartFrida() {
        if (fridaBusy || config == null) {
            return;
        }
        fridaBusy = true;
        if (startFridaButton != null) {
            startFridaButton.setEnabled(false);
            startFridaButton.setText(R.string.frida_starting);
        }
        final String specificTarget = config.targetPackage == null ? "" : config.targetPackage;
        final List<String> targets = specificTarget.isEmpty()
                ? Arrays.asList(getResources().getStringArray(R.array.scope_recommended))
                : Collections.singletonList(specificTarget);
        final HVcamConfig.Data cfgSnapshot = config;
        background.execute(() -> {
            FridaRootManager.Result result = FridaRootManager.start(MainActivity.this, targets, cfgSnapshot, useShizukuEngine);
            runOnUiThread(() -> {
                fridaBusy = false;
                if (startFridaButton != null) {
                    startFridaButton.setEnabled(true);
                    startFridaButton.setText(R.string.frida_start);
                }
                showFridaResult(result, specificTarget);
            });
        });
    }

    private void stopFridaViaRoot() {
        if (fridaBusy) {
            return;
        }
        fridaBusy = true;
        background.execute(() -> {
            FridaRootManager.Result result = FridaRootManager.stop(useShizukuEngine);
            runOnUiThread(() -> {
                fridaBusy = false;
                if (result == FridaRootManager.Result.SUCCESS) {
                    Toast.makeText(this, R.string.frida_stopped, Toast.LENGTH_SHORT).show();
                } else {
                    showFridaResult(result, "");
                }
            });
        });
    }

    private void showFridaResult(FridaRootManager.Result result, String specificTarget) {
        int messageRes;
        switch (result) {
            case SUCCESS:
                String text = specificTarget.isEmpty()
                        ? getString(R.string.frida_started)
                        : getString(R.string.frida_started_target, specificTarget);
                Toast.makeText(this, text, Toast.LENGTH_LONG).show();
                return;
            case ROOT_FAILED:
                messageRes = R.string.root_denied;
                break;
            case SHIZUKU_UNAVAILABLE:
                showShizukuNotRunning();
                return;
            default:
                messageRes = R.string.frida_failed;
                break;
        }
        String debug = FridaRootManager.getLastOutput().trim();
        String message = getString(messageRes);
        if (!debug.isEmpty()) {
            if (debug.length() > 450) {
                debug = debug.substring(debug.length() - 450);
            }
            message = message + "\n\n" + debug;
        }
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(R.string.positive, null)
                .show();
    }

    private void showShizukuNotRunning() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.shizuku_not_running)
                .setPositiveButton(R.string.positive, null)
                .setNegativeButton(R.string.shizuku_open, (dialog, which) -> openShizukuApp())
                .show();
    }

    private void openShizukuApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch == null) {
            Toast.makeText(this, R.string.shizuku_not_found, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(launch);
        } catch (Exception e) {
            Toast.makeText(this, R.string.shizuku_not_found, Toast.LENGTH_LONG).show();
        }
    }

    private boolean applyResolutionFromFields() {
        Integer width = parsePositive(widthEdit.getText());
        Integer height = parsePositive(heightEdit.getText());
        if (width == null || height == null) {
            widthInputLayout.setError(width == null ? getString(R.string.res_invalid) : null);
            heightInputLayout.setError(height == null ? getString(R.string.res_invalid) : null);
            return false;
        }
        int w = width;
        int h = height;
        boolean adjusted = false;
        if (w % 2 != 0) { w = Math.max(2, w - 1); adjusted = true; }
        if (h % 2 != 0) { h = Math.max(2, h - 1); adjusted = true; }
        if (adjusted) {
            updatingUi = true;
            widthEdit.setText(String.valueOf(w));
            heightEdit.setText(String.valueOf(h));
            updatingUi = false;
            Toast.makeText(this, R.string.res_even_note, Toast.LENGTH_SHORT).show();
        }
        saveConfig(config.withResolution(w, h));
        return true;
    }

    private Integer parsePositive(Editable editable) {
        if (editable == null) {
            return null;
        }
        String text = editable.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Target app picker
    // ------------------------------------------------------------------

    private static final class AppEntry {
        final String label;
        final String pkg;
        Drawable icon;

        AppEntry(String label, String pkg) {
            this.label = label;
            this.pkg = pkg;
        }
    }

    private void showTargetPicker() {
        final List<AppEntry> all = loadInstalledApps();

        LayoutInflater inflater = LayoutInflater.from(this);
        View content = inflater.inflate(R.layout.dialog_target_picker, null);
        EditText search = content.findViewById(R.id.targetSearch);
        ListView list = content.findViewById(R.id.targetList);

        final List<AppEntry> filtered = new ArrayList<>(all);
        final TargetAdapter adapter = new TargetAdapter(filtered);
        list.setAdapter(adapter);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.target_choose)
                .setView(content)
                .setNegativeButton(R.string.negative, null)
                .create();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String query = s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for (AppEntry entry : all) {
                    if (query.isEmpty()
                            || entry.label.toLowerCase(Locale.ROOT).contains(query)
                            || entry.pkg.toLowerCase(Locale.ROOT).contains(query)) {
                        filtered.add(entry);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        list.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry selected = filtered.get(position);
            saveConfig(config.withTargetPackage(selected.pkg));
            dialog.dismiss();
            dispatchEngineApply();
        });
        dialog.show();
    }

    private List<AppEntry> loadInstalledApps() {
        List<AppEntry> entries = new ArrayList<>();
        entries.add(new AppEntry(getString(R.string.target_all_apps), ""));
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);
        for (ApplicationInfo info : installed) {
            if (info.packageName.equals(getPackageName())) {
                continue;
            }
            String label = pm.getApplicationLabel(info).toString();
            entries.add(new AppEntry(label, info.packageName));
        }
        Collections.sort(entries.subList(1, entries.size()), new Comparator<AppEntry>() {
            @Override public int compare(AppEntry a, AppEntry b) {
                return String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label);
            }
        });
        return entries;
    }

    private final class TargetAdapter extends BaseAdapter {
        private final List<AppEntry> entries;

        TargetAdapter(List<AppEntry> entries) {
            this.entries = entries;
        }

        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_target_app, parent, false);
            }
            AppEntry entry = entries.get(position);
            ImageView icon = row.findViewById(R.id.appIcon);
            TextView name = row.findViewById(R.id.appName);
            TextView pkg = row.findViewById(R.id.appPackage);
            name.setText(entry.label);
            Drawable drawable = entry.icon;
            if (drawable == null && !entry.pkg.isEmpty()) {
                try {
                    drawable = getPackageManager().getApplicationIcon(entry.pkg);
                } catch (Exception ignored) {
                    drawable = null;
                }
                entry.icon = drawable;
            }
            if (entry.pkg.isEmpty()) {
                icon.setImageResource(R.drawable.ic_apps_24);
            } else if (drawable != null) {
                icon.setImageDrawable(drawable);
            } else {
                icon.setImageDrawable(null);
            }
            pkg.setText(entry.pkg.isEmpty() ? getString(R.string.target_all_apps) : entry.pkg);
            return row;
        }
    }

    // ------------------------------------------------------------------
    // Video picker + copy
    // ------------------------------------------------------------------

    private void openVideoPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("video/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQUEST_PICK_VIDEO);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.video_copy_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_VIDEO || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        copyVideoAsync(uri);
    }

    private void copyVideoAsync(final Uri uri) {
        if (copyingVideo) {
            return;
        }
        copyingVideo = true;
        chooseVideoButton.setEnabled(false);
        chooseVideoButton.setText(R.string.video_copying);
        background.execute(() -> {
            String displayName = queryDisplayName(uri);
            int[] probed = probeVideoSize(uri);
            boolean copied = copyToSharedVideo(uri);
            final boolean success = copied;
            runOnUiThread(() -> {
                copyingVideo = false;
                chooseVideoButton.setEnabled(true);
                chooseVideoButton.setText(R.string.video_choose);
                if (success) {
                    HVcamConfig.Data next = config
                            .withVideo(HVcamConfig.sharedVideoFile().getPath(), displayName);
                    if (probed != null) {
                        next = next.withResolution(probed[0], probed[1]);
                    }
                    saveConfig(next);
                    Toast.makeText(MainActivity.this,
                            getString(R.string.video_copied, displayName), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(MainActivity.this, R.string.video_copy_failed, Toast.LENGTH_LONG).show();
                    requestStorageAccessIfNeeded(false);
                }
            });
        });
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        String path = uri.getLastPathSegment();
        return path != null && !path.isEmpty() ? path : HVcamConfig.VIDEO_FILE_NAME;
    }

    private int[] probeVideoSize(Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(this, uri);
            int width = parseMetadataInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int height = parseMetadataInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation = parseMetadataInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (width <= 0 || height <= 0) {
                return null;
            }
            if (rotation == 90 || rotation == 270) {
                int swap = width;
                width = height;
                height = swap;
            }
            if (width % 2 != 0) width = Math.max(2, width - 1);
            if (height % 2 != 0) height = Math.max(2, height - 1);
            return new int[]{width, height};
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private int parseMetadataInt(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private boolean copyToSharedVideo(Uri uri) {
        InputStream input = null;
        OutputStream output = null;
        try {
            File dir = HVcamConfig.sharedDir();
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File tmp = new File(dir, HVcamConfig.VIDEO_FILE_NAME + ".tmp");
            input = getContentResolver().openInputStream(uri);
            if (input == null) {
                return false;
            }
            output = new FileOutputStream(tmp);
            byte[] buffer = new byte[1024 * 64];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            output.flush();
            output.close();
            output = null;
            input.close();
            input = null;
            File destination = HVcamConfig.sharedVideoFile();
            if (destination.exists() && !destination.delete()) {
                return false;
            }
            return tmp.renameTo(destination);
        } catch (IOException e) {
            return false;
        } finally {
            try {
                if (input != null) input.close();
            } catch (IOException ignored) {}
            try {
                if (output != null) output.close();
            } catch (IOException ignored) {}
        }
    }

    // ------------------------------------------------------------------
    // Storage permission
    // ------------------------------------------------------------------

    private void requestStorageAccessIfNeeded(boolean showGuidanceDialog) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                return;
            }
            if (!showGuidanceDialog) {
                openAllFilesSettings();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.permission_title)
                    .setMessage(R.string.permission_description)
                    .setNegativeButton(R.string.negative, null)
                    .setPositiveButton(R.string.permission_open_settings, (dialog, which) -> openAllFilesSettings())
                    .show();
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
            }
        }
    }

    private void openAllFilesSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (ActivityNotFoundException ignored) {
            }
        }
    }

}

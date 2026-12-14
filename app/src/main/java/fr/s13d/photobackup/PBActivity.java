/**
 * Copyright (C) 2013-2016 Stéphane Péchard.
 *
 * This file is part of PhotoBackup.
 *
 * PhotoBackup is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * PhotoBackup is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package fr.s13d.photobackup;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fr.s13d.photobackup.about.PBAboutActivity;
import fr.s13d.photobackup.databinding.ActivityMainBinding;
import fr.s13d.photobackup.interfaces.PBMediaSenderInterface;
import fr.s13d.photobackup.interfaces.PBMediaStoreInterface;
import fr.s13d.photobackup.journal.PBJournalActivity;
import fr.s13d.photobackup.media.PBMedia;
import fr.s13d.photobackup.media.PBMediaStore;
import fr.s13d.photobackup.transport.PBServerProfile;
import fr.s13d.photobackup.transport.PBUploadProgress;
import fr.s13d.photobackup.ui.PBBaseActivity;
import fr.s13d.photobackup.ui.PBServerConfigActivity;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.updates.HaokeUpdateModels.ResultKind;
import fr.s13d.photobackup.updates.HaokeUpdateRuntime;
import fr.s13d.photobackup.updates.UpdateAvailableDialog;
import fr.s13d.photobackup.util.PBDevicePolicyHelper;
import fr.s13d.photobackup.util.PBEdgeToEdgeHelper;
import fr.s13d.photobackup.util.PBNotificationHelper;
import fr.s13d.photobackup.util.PBPermissionHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import fr.s13d.photobackup.util.PBTactileMotion;

/**
 * Main dashboard and settings Activity with live upload progress, multi-backend summary,
 * home Wi-Fi SSID filter, battery protection and file size filters.
 */
public class PBActivity extends PBBaseActivity
        implements PBMediaStoreInterface, PBMediaSenderInterface, PBService.ServiceStateListener {

    private static final int REQ_MEDIA_FOR_SERVICE = 101;
    private static final int REQ_MEDIA_FOR_FOLDERS = 102;
    private static final int REQ_MEDIA_FOR_GENERAL = 103;
    private static final int REQ_MEDIA_FOR_VIDEOS = 104;
    private static final int REQ_POST_NOTIFICATIONS = 105;
    private static final int REQ_LOCATION_FOR_SSID = 106;

    private static final int[] LOW_BATTERY_OPTIONS = new int[]{0, 15, 20, 30};
    private static final int[] MIN_SIZE_KB_OPTIONS = new int[]{0, 50, 100, 200};
    private static final int[] MOBILE_MAX_MB_OPTIONS = new int[]{0, 10, 25, 50};

    private ActivityMainBinding binding;
    private SharedPreferences prefs;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();

    private boolean suppressSwitchCallbacks = false;
    private boolean testingServerBeforeStart = false;
    private List<PBMediaStore.BucketInfo> cachedBuckets = new ArrayList<>();
    private HaokeUpdateRuntime updateRuntime;
    @Nullable
    private AlertDialog activeUpdateDialog;

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        PBEdgeToEdgeHelper.apply(this, binding.rootContainer);
        setTitle(R.string.app_name);

        prefs = PBPreferenceMigrator.getDefaultPrefs(this);
        setupListeners();
        PBTactileMotion.attachPressFeedback(
                binding.btnOpenJournal,
                binding.btnUploadAll,
                binding.statSavedTile,
                binding.statWaitingTile,
                binding.statErrorTile,
                binding.permissionActionButton
        );
        PBTactileMotion.styleSwitches(
                binding.serviceSwitch,
                binding.backupVideosSwitch,
                binding.chargingOnlySwitch
        );

        updateRuntime = new HaokeUpdateRuntime(this, new HaokeUpdateRuntime.UiCallbacks() {
            @Override
            public boolean canPresentOfferNow() {
                return !isFinishing()
                        && !isDestroyed()
                        && !testingServerBeforeStart
                        && (activeUpdateDialog == null || !activeUpdateDialog.isShowing());
            }

            @Override
            public void showUpdateOffer(@NonNull final Release release,
                                        @NonNull final HaokeUpdateRuntime runtime) {
                if (!canPresentOfferNow()) {
                    return;
                }
                activeUpdateDialog = UpdateAvailableDialog.show(PBActivity.this, release, runtime);
            }

            @Override
            public void showManualStatus(@NonNull final ResultKind kind, @Nullable final String errorCode) {
                // Automatic foreground checks remain quiet on PBActivity; manual feedback lives in PBAboutActivity.
            }

            @Override
            public void openExternalUrl(@NonNull final String url) {
                openExternalBrowser(url);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        PBApplication.getMediaStore().addInterface(this);
        PBApplication.getMediaSender().addInterface(this);
        PBService.addStateListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllUi();
        renderProgress(PBApplication.getMediaSender().getLatestProgress());
        if (PBPermissionHelper.hasAnyMediaAccess(this, false)) {
            PBApplication.getMediaStore().sync();
            loadBucketsAsync(false);
        }
        if (updateRuntime != null) {
            updateRuntime.updateLifecycle(true, !testingServerBeforeStart);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (updateRuntime != null) {
            updateRuntime.updateLifecycle(false, false);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        PBApplication.getMediaStore().removeInterface(this);
        PBApplication.getMediaSender().removeInterface(this);
        PBService.removeStateListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeUpdateDialog != null && activeUpdateDialog.isShowing()) {
            activeUpdateDialog.dismiss();
        }
        if (updateRuntime != null) {
            updateRuntime.dispose();
        }
        bgExecutor.shutdownNow();
    }

    private void setupListeners() {
        binding.serviceSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressSwitchCallbacks) {
                return;
            }
            if (isChecked) {
                attemptStartService();
            } else {
                stopServiceAndPersist();
            }
        });

        binding.btnOpenJournal.setOnClickListener(v -> openJournal(null));
        binding.rowJournal.setOnClickListener(v -> openJournal(null));
        binding.statSavedTile.setOnClickListener(v -> openJournal(PBMedia.PBMediaState.SYNCED.name()));
        binding.statWaitingTile.setOnClickListener(v -> openJournal(PBMedia.PBMediaState.WAITING.name()));
        binding.statErrorTile.setOnClickListener(v -> openJournal(PBMedia.PBMediaState.ERROR.name()));

        binding.btnUploadAll.setOnClickListener(v -> handleUploadAllClick());

        binding.rowServerConfig.setOnClickListener(v ->
                startActivity(new Intent(this, PBServerConfigActivity.class)));

        binding.rowNetworkPolicy.setOnClickListener(v -> showNetworkPolicyDialog());
        binding.rowHomeWifi.setOnClickListener(v -> showHomeWifiDialog(null));
        binding.rowBackupScope.setOnClickListener(v -> showBackupScopeDialog());
        binding.rowFolders.setOnClickListener(v -> handleFoldersClick());

        binding.rowBackupVideos.setOnClickListener(v -> binding.backupVideosSwitch.toggle());
        binding.backupVideosSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressSwitchCallbacks) {
                return;
            }
            if (isChecked && !PBPermissionHelper.hasAnyMediaAccess(this, true)) {
                requestMediaPermissions(true, REQ_MEDIA_FOR_VIDEOS);
                return;
            }
            prefs.edit().putBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, isChecked).apply();
            refreshMediaSettingsSummaries();
            PBApplication.getMediaStore().sync();
            loadBucketsAsync(false);
        });

        // Power protection & file filters
        binding.rowChargingOnly.setOnClickListener(v -> binding.chargingOnlySwitch.toggle());
        binding.chargingOnlySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressSwitchCallbacks) {
                return;
            }
            prefs.edit().putBoolean(PBConstants.PREF_CHARGING_ONLY, isChecked).apply();
            refreshPowerAndFilterSummaries();
        });
        binding.rowLowBattery.setOnClickListener(v -> showLowBatteryDialog());
        binding.rowMinFileSize.setOnClickListener(v -> showMinFileSizeDialog());
        binding.rowMobileMaxSize.setOnClickListener(v -> showMobileMaxSizeDialog());

        binding.rowAbout.setOnClickListener(v ->
                startActivity(new Intent(this, PBAboutActivity.class)));
    }

    private void refreshAllUi() {
        refreshPermissionBanner();
        refreshServiceCard();
        refreshCounts();
        refreshServerAndNetworkSummaries();
        refreshMediaSettingsSummaries();
        refreshPowerAndFilterSummaries();
    }

    private void refreshPermissionBanner() {
        final boolean includeVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
        final PBPermissionHelper.MediaAccessLevel level =
                PBPermissionHelper.getMediaAccessLevel(this, includeVideos);

        if (level == PBPermissionHelper.MediaAccessLevel.FULL) {
            binding.permissionBannerCard.setVisibility(View.GONE);
        } else if (level == PBPermissionHelper.MediaAccessLevel.PARTIAL) {
            binding.permissionBannerCard.setVisibility(View.VISIBLE);
            binding.permissionBannerTitle.setText(R.string.permission_partial_banner_title);
            binding.permissionBannerDesc.setText(R.string.permission_partial_banner_desc);
            binding.permissionActionButton.setText(R.string.permission_settings_button);
            binding.permissionActionButton.setOnClickListener(v -> openAppSettings());
        } else {
            binding.permissionBannerCard.setVisibility(View.VISIBLE);
            binding.permissionBannerTitle.setText(R.string.permission_banner_title);
            binding.permissionBannerDesc.setText(R.string.permission_banner_desc);
            binding.permissionActionButton.setText(R.string.permission_grant_button);
            binding.permissionActionButton.setOnClickListener(v ->
                    requestMediaPermissions(includeVideos, REQ_MEDIA_FOR_GENERAL));
        }
    }

    private void refreshServiceCard() {
        final boolean running = PBService.isRunning();
        suppressSwitchCallbacks = true;
        binding.serviceSwitch.setChecked(running || testingServerBeforeStart);
        binding.serviceSwitch.setEnabled(!testingServerBeforeStart);
        suppressSwitchCallbacks = false;

        if (running) {
            binding.serviceStatusBadge.setText(R.string.service_state_running);
            tintStatusPill(binding.serviceStatusBadge, R.color.pb_status_saved, R.color.pb_status_saved_bg);
        } else {
            binding.serviceStatusBadge.setText(R.string.service_state_not_running);
            tintStatusPill(binding.serviceStatusBadge, R.color.pb_status_paused, R.color.pb_status_paused_bg);
        }

        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);
        if (profile.isValid()) {
            final String netText = PBPreferenceMigrator.isWifiOnly(prefs)
                    ? getString(R.string.only_wifi)
                    : getString(R.string.not_only_wifi);
            binding.heroServerText.setText(getString(
                    R.string.server_connected_summary,
                    profile.getBackendLabel(this),
                    profile.getDisplayTarget(),
                    netText
            ));
        } else {
            binding.heroServerText.setText(R.string.server_not_configured);
        }
    }

    private void refreshCounts() {
        final PBMediaStore.MediaCounts counts = PBApplication.getMediaStore().getCounts();
        binding.statSavedCount.setText(String.valueOf(counts.saved));
        binding.statWaitingCount.setText(String.valueOf(counts.waiting));
        binding.statErrorCount.setText(String.valueOf(counts.error));

        if (counts.saved > 0) {
            binding.backupVolumeText.setText(getString(
                    R.string.backup_volume_summary,
                    counts.saved,
                    Formatter.formatShortFileSize(this, counts.savedBytes)
            ));
        } else {
            binding.backupVolumeText.setText(PBService.isRunning()
                    ? R.string.service_desc_running
                    : R.string.service_desc_not_running);
        }

        if (counts.total() > 0) {
            binding.journalSummaryText.setText(
                    getString(R.string.journal_summary_counts, counts.saved, counts.waiting, counts.error));
        } else {
            binding.journalSummaryText.setText(R.string.journal_summary_empty);
        }
    }

    private void renderProgress(@NonNull final PBUploadProgress progress) {
        if (!progress.active || progress.fileName == null) {
            binding.liveProgressContainer.setVisibility(View.GONE);
            return;
        }
        binding.liveProgressContainer.setVisibility(View.VISIBLE);
        binding.liveProgressFileText.setText(progress.fileName);
        binding.liveProgressMetaText.setText(getString(
                R.string.upload_progress_detail,
                progress.percent,
                PBUploadProgress.formatSpeed(progress.bytesPerSecond),
                progress.remainingCount
        ));
        if (progress.totalBytes > 0L) {
            binding.liveProgressBar.setIndeterminate(false);
            PBTactileMotion.setProgressSmooth(binding.liveProgressBar, progress.percent);
        } else {
            binding.liveProgressBar.setIndeterminate(true);
        }
    }

    private void refreshServerAndNetworkSummaries() {
        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);
        if (profile.isValid()) {
            final String label = "[" + profile.getBackendLabel(this) + "] " + profile.getDisplayTarget();
            binding.serverSummaryText.setText(label);
        } else {
            binding.serverSummaryText.setText(R.string.server_pref_summary);
        }

        binding.networkSummaryText.setText(PBPreferenceMigrator.isWifiOnly(prefs)
                ? R.string.only_wifi
                : R.string.not_only_wifi);

        final List<String> allowedSsids = PBDevicePolicyHelper.parseAllowedSsids(
                prefs.getString(PBConstants.PREF_HOME_WIFI_SSIDS, ""));
        if (allowedSsids.isEmpty()) {
            binding.homeWifiSummaryText.setText(R.string.home_wifi_any_summary);
        } else {
            binding.homeWifiSummaryText.setText(
                    getString(R.string.home_wifi_restricted_summary, TextUtils.join(", ", allowedSsids)));
        }
    }

    private void refreshMediaSettingsSummaries() {
        binding.scopeSummaryText.setText(PBPreferenceMigrator.isRecentUploadOnly(prefs)
                ? R.string.only_recent_upload
                : R.string.not_only_recent_upload);

        final boolean backupVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
        suppressSwitchCallbacks = true;
        binding.backupVideosSwitch.setChecked(backupVideos);
        suppressSwitchCallbacks = false;
        binding.videosSummaryText.setText(backupVideos
                ? R.string.backup_videos_summary_on
                : R.string.backup_videos_summary_off);

        final Set<String> selected = prefs.getStringSet(PBConstants.PREF_PICTURE_FOLDER_LIST, null);
        if (selected == null || selected.isEmpty()) {
            binding.foldersSummaryText.setText(R.string.folders_all_selected_summary);
        } else {
            final List<String> names = new ArrayList<>();
            for (final PBMediaStore.BucketInfo bucket : cachedBuckets) {
                if (selected.contains(bucket.id)) {
                    names.add(bucket.displayName);
                }
            }
            final String preview = names.isEmpty()
                    ? TextUtils.join(", ", selected)
                    : TextUtils.join(", ", names);
            binding.foldersSummaryText.setText(getString(R.string.folders_count_summary, selected.size(), preview));
        }
    }

    private void refreshPowerAndFilterSummaries() {
        final boolean chargingOnly = prefs.getBoolean(PBConstants.PREF_CHARGING_ONLY, false);
        suppressSwitchCallbacks = true;
        binding.chargingOnlySwitch.setChecked(chargingOnly);
        suppressSwitchCallbacks = false;
        binding.chargingSummaryText.setText(chargingOnly
                ? R.string.charging_only_summary_on
                : R.string.charging_only_summary_off);

        final int lowThreshold = prefs.getInt(
                PBConstants.PREF_LOW_BATTERY_THRESHOLD, PBDevicePolicyHelper.DEFAULT_LOW_BATTERY_THRESHOLD);
        binding.lowBatterySummaryText.setText(lowThreshold <= 0
                ? getString(R.string.low_battery_off)
                : getString(R.string.low_battery_threshold, lowThreshold));

        final int minKb = prefs.getInt(PBConstants.PREF_MIN_FILE_SIZE_KB, 0);
        binding.minSizeSummaryText.setText(minKb <= 0
                ? getString(R.string.min_size_off)
                : getString(R.string.min_size_kb, minKb));

        final int maxMb = prefs.getInt(PBConstants.PREF_MOBILE_MAX_FILE_SIZE_MB, 0);
        binding.mobileMaxSizeSummaryText.setText(maxMb <= 0
                ? getString(R.string.mobile_max_size_off)
                : getString(R.string.mobile_max_size_mb, maxMb));
    }

    private void attemptStartService() {
        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);
        if (!profile.isValid()) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            revertServiceSwitch();
            startActivity(new Intent(this, PBServerConfigActivity.class));
            return;
        }

        final boolean includeVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
        if (!PBPermissionHelper.hasAnyMediaAccess(this, includeVideos)) {
            revertServiceSwitch();
            requestMediaPermissions(includeVideos, REQ_MEDIA_FOR_SERVICE);
            return;
        }

        verifyServerAndLaunchService();
    }

    private void verifyServerAndLaunchService() {
        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);
        testingServerBeforeStart = true;
        refreshServiceCard();
        Toast.makeText(this, R.string.server_testing, Toast.LENGTH_SHORT).show();

        PBApplication.getMediaSender().testProfile(profile, (success, message, redirectedBaseUrl) -> {
            testingServerBeforeStart = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (!success) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                prefs.edit().putBoolean(PBConstants.PREF_SERVICE_RUNNING, false).apply();
                refreshServiceCard();
                return;
            }

            final SharedPreferences.Editor editor = prefs.edit();
            if (redirectedBaseUrl != null && !redirectedBaseUrl.isEmpty()
                    && profile.backendType == PBServerProfile.BackendType.PHOTOBACKUP) {
                editor.putString(PBConstants.PREF_SERVER_URL, redirectedBaseUrl);
            }
            editor.putBoolean(PBConstants.PREF_SERVICE_RUNNING, true);
            editor.apply();

            if (PBPermissionHelper.shouldRequestNotificationPermission(this)) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_POST_NOTIFICATIONS
                );
            }

            PBService.startBackupService(this);
            Toast.makeText(this, R.string.toast_service_started, Toast.LENGTH_SHORT).show();
            refreshAllUi();
        });
    }

    private void stopServiceAndPersist() {
        prefs.edit().putBoolean(PBConstants.PREF_SERVICE_RUNNING, false).apply();
        PBService.stopBackupService(this);
        PBNotificationHelper.cancelErrorNotification(this);
        Toast.makeText(this, R.string.toast_service_stopped, Toast.LENGTH_SHORT).show();
        refreshServiceCard();
    }

    private void revertServiceSwitch() {
        suppressSwitchCallbacks = true;
        binding.serviceSwitch.setChecked(false);
        suppressSwitchCallbacks = false;
    }

    private void handleUploadAllClick() {
        if (!PBPreferenceMigrator.isServerConfigured(prefs)) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, PBServerConfigActivity.class));
            return;
        }
        final boolean includeVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
        if (!PBPermissionHelper.hasAnyMediaAccess(this, includeVideos)) {
            requestMediaPermissions(includeVideos, REQ_MEDIA_FOR_GENERAL);
            return;
        }
        final List<PBMedia> unsynced = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            if (media.getState() != PBMedia.PBMediaState.SYNCED) {
                unsynced.add(media);
            }
        }
        if (unsynced.isEmpty()) {
            Toast.makeText(this, R.string.toast_upload_all_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final int queued = PBApplication.getMediaSender().enqueueBatch(unsynced, true);
        if (queued > 0) {
            Toast.makeText(this, getString(R.string.toast_upload_all_started, queued), Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, R.string.toast_upload_all_none, Toast.LENGTH_SHORT).show();
        }
    }

    private void showNetworkPolicyDialog() {
        final String[] labels = new String[]{
                getString(R.string.only_wifi),
                getString(R.string.not_only_wifi)
        };
        final int checked = PBPreferenceMigrator.isWifiOnly(prefs) ? 0 : 1;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.only_wifi_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    final String value = (which == 0)
                            ? PBConstants.VALUE_WIFI_ONLY
                            : PBConstants.VALUE_WIFI_AND_MOBILE;
                    prefs.edit().putString(PBConstants.PREF_WIFI_ONLY, value).apply();
                    refreshAllUi();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showHomeWifiDialog(@Nullable final String prefillAppendSsid) {
        final int pad = (int) (20 * getResources().getDisplayMetrics().density);
        final LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        final TextView desc = new TextView(this);
        desc.setText(R.string.home_wifi_dialog_desc);
        desc.setTextSize(13f);
        desc.setTextColor(ContextCompat.getColor(this, R.color.pb_text_secondary));
        container.addView(desc);

        final EditText input = new EditText(this);
        input.setBackgroundResource(R.drawable.bg_tactile_well);
        final int padH = Math.round(14 * getResources().getDisplayMetrics().density);
        final int padV = Math.round(12 * getResources().getDisplayMetrics().density);
        input.setPadding(padH, padV, padH, padV);
        input.setTextSize(14.5f);
        input.setTextColor(ContextCompat.getColor(this, R.color.pb_text_primary));
        input.setHintTextColor(ContextCompat.getColor(this, R.color.pb_text_tertiary));
        input.setSingleLine(true);
        input.setHint(R.string.home_wifi_input_hint);
        final String existing = prefs.getString(PBConstants.PREF_HOME_WIFI_SSIDS, "");
        if (prefillAppendSsid != null && !prefillAppendSsid.isEmpty()) {
            final List<String> list = new ArrayList<>(PBDevicePolicyHelper.parseAllowedSsids(existing));
            if (!PBDevicePolicyHelper.matchesAllowedSsid(prefillAppendSsid, list)) {
                list.add(prefillAppendSsid);
            }
            input.setText(TextUtils.join(", ", list));
        } else {
            input.setText(existing);
        }
        container.addView(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.home_wifi_title)
                .setView(container)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    final List<String> cleaned = PBDevicePolicyHelper.parseAllowedSsids(
                            input.getText() != null ? input.getText().toString() : "");
                    prefs.edit().putString(PBConstants.PREF_HOME_WIFI_SSIDS, TextUtils.join(", ", cleaned)).apply();
                    refreshServerAndNetworkSummaries();
                })
                .setNeutralButton(R.string.home_wifi_fill_current, (dialog, which) -> {
                    if (!PBDevicePolicyHelper.hasLocationPermissionForSsid(this)) {
                        ActivityCompat.requestPermissions(
                                this,
                                new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                                REQ_LOCATION_FOR_SSID
                        );
                        return;
                    }
                    final String ssid = PBDevicePolicyHelper.getCurrentWifiSsid(this);
                    if (ssid == null) {
                        Toast.makeText(this, R.string.home_wifi_current_unavailable, Toast.LENGTH_LONG).show();
                        showHomeWifiDialog(null);
                    } else {
                        showHomeWifiDialog(ssid);
                    }
                })
                .setNegativeButton(R.string.home_wifi_clear, (dialog, which) -> {
                    prefs.edit().remove(PBConstants.PREF_HOME_WIFI_SSIDS).apply();
                    refreshServerAndNetworkSummaries();
                })
                .show();
    }

    private void showBackupScopeDialog() {
        final String[] labels = new String[]{
                getString(R.string.only_recent_upload),
                getString(R.string.not_only_recent_upload)
        };
        final int checked = PBPreferenceMigrator.isRecentUploadOnly(prefs) ? 0 : 1;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.only_recent_upload_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    final String value = (which == 0)
                            ? PBConstants.VALUE_RECENT_ONLY
                            : PBConstants.VALUE_ALL_MEDIA;
                    prefs.edit().putString(PBConstants.PREF_RECENT_UPLOAD_ONLY, value).apply();
                    refreshAllUi();
                    if (PBService.isRunning() && which == 1) {
                        PBApplication.getMediaStore().sync();
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showLowBatteryDialog() {
        final int current = prefs.getInt(
                PBConstants.PREF_LOW_BATTERY_THRESHOLD, PBDevicePolicyHelper.DEFAULT_LOW_BATTERY_THRESHOLD);
        final String[] labels = new String[LOW_BATTERY_OPTIONS.length];
        int checked = 2;
        for (int i = 0; i < LOW_BATTERY_OPTIONS.length; i++) {
            final int v = LOW_BATTERY_OPTIONS[i];
            labels[i] = v <= 0 ? getString(R.string.low_battery_off) : getString(R.string.low_battery_threshold, v);
            if (v == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.low_battery_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    prefs.edit().putInt(PBConstants.PREF_LOW_BATTERY_THRESHOLD, LOW_BATTERY_OPTIONS[which]).apply();
                    refreshPowerAndFilterSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showMinFileSizeDialog() {
        final int current = prefs.getInt(PBConstants.PREF_MIN_FILE_SIZE_KB, 0);
        final String[] labels = new String[MIN_SIZE_KB_OPTIONS.length];
        int checked = 0;
        for (int i = 0; i < MIN_SIZE_KB_OPTIONS.length; i++) {
            final int v = MIN_SIZE_KB_OPTIONS[i];
            labels[i] = v <= 0 ? getString(R.string.min_size_off) : getString(R.string.min_size_kb, v);
            if (v == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.min_size_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    prefs.edit().putInt(PBConstants.PREF_MIN_FILE_SIZE_KB, MIN_SIZE_KB_OPTIONS[which]).apply();
                    refreshPowerAndFilterSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showMobileMaxSizeDialog() {
        final int current = prefs.getInt(PBConstants.PREF_MOBILE_MAX_FILE_SIZE_MB, 0);
        final String[] labels = new String[MOBILE_MAX_MB_OPTIONS.length];
        int checked = 0;
        for (int i = 0; i < MOBILE_MAX_MB_OPTIONS.length; i++) {
            final int v = MOBILE_MAX_MB_OPTIONS[i];
            labels[i] = v <= 0 ? getString(R.string.mobile_max_size_off) : getString(R.string.mobile_max_size_mb, v);
            if (v == current) {
                checked = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.mobile_max_size_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    prefs.edit().putInt(PBConstants.PREF_MOBILE_MAX_FILE_SIZE_MB, MOBILE_MAX_MB_OPTIONS[which]).apply();
                    refreshPowerAndFilterSummaries();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void handleFoldersClick() {
        final boolean includeVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
        if (!PBPermissionHelper.hasAnyMediaAccess(this, includeVideos)) {
            requestMediaPermissions(includeVideos, REQ_MEDIA_FOR_FOLDERS);
            return;
        }
        loadBucketsAsync(true);
    }

    private void loadBucketsAsync(final boolean openDialogWhenReady) {
        bgExecutor.execute(() -> {
            final List<PBMediaStore.BucketInfo> buckets = PBApplication.getMediaStore().loadBucketList();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                cachedBuckets = buckets;
                refreshMediaSettingsSummaries();
                if (openDialogWhenReady) {
                    showFolderPickerDialog(buckets);
                }
            });
        });
    }

    private void showFolderPickerDialog(@NonNull final List<PBMediaStore.BucketInfo> buckets) {
        if (buckets.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.folders_to_backup_title)
                    .setMessage(R.string.folders_empty_dialog)
                    .setPositiveButton(R.string.ok, null)
                    .show();
            return;
        }

        final Set<String> saved = prefs.getStringSet(PBConstants.PREF_PICTURE_FOLDER_LIST, null);
        final Set<String> workingSelection = (saved != null) ? new HashSet<>(saved) : new HashSet<>();

        final CharSequence[] labels = new CharSequence[buckets.size()];
        final boolean[] checkedItems = new boolean[buckets.size()];
        for (int i = 0; i < buckets.size(); i++) {
            final PBMediaStore.BucketInfo b = buckets.get(i);
            labels[i] = b.displayName + " (" + b.count + ")";
            checkedItems[i] = workingSelection.contains(b.id);
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.folders_to_backup_title)
                .setMultiChoiceItems(labels, checkedItems, (dialog, which, isChecked) -> {
                    final String id = buckets.get(which).id;
                    if (isChecked) {
                        workingSelection.add(id);
                    } else {
                        workingSelection.remove(id);
                    }
                })
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    prefs.edit().putStringSet(PBConstants.PREF_PICTURE_FOLDER_LIST, new HashSet<>(workingSelection)).apply();
                    refreshMediaSettingsSummaries();
                    PBApplication.getMediaStore().sync();
                })
                .setNeutralButton(R.string.folders_clear_all, (dialog, which) -> {
                    prefs.edit().remove(PBConstants.PREF_PICTURE_FOLDER_LIST).apply();
                    refreshMediaSettingsSummaries();
                    PBApplication.getMediaStore().sync();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void openJournal(@Nullable final String focusState) {
        final Intent intent = new Intent(this, PBJournalActivity.class);
        if (focusState != null) {
            intent.putExtra(PBConstants.EXTRA_JOURNAL_FOCUS_STATE, focusState);
        }
        startActivity(intent);
    }

    private void requestMediaPermissions(final boolean includeVideos, final int requestCode) {
        final String[] required = PBPermissionHelper.getRequiredMediaPermissions(includeVideos);
        if (required.length == 0) {
            onMediaPermissionGranted(requestCode);
            return;
        }
        ActivityCompat.requestPermissions(this, required, requestCode);
    }

    private void openAppSettings() {
        final Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            return;
        }
        if (requestCode == REQ_LOCATION_FOR_SSID) {
            final String ssid = PBDevicePolicyHelper.getCurrentWifiSsid(this);
            if (ssid != null) {
                showHomeWifiDialog(ssid);
            } else {
                Toast.makeText(this, R.string.home_wifi_current_unavailable, Toast.LENGTH_LONG).show();
                showHomeWifiDialog(null);
            }
            return;
        }

        if (PBPermissionHelper.hasAnyMediaAccess(this, requestCode == REQ_MEDIA_FOR_VIDEOS)) {
            onMediaPermissionGranted(requestCode);
        } else {
            if (requestCode == REQ_MEDIA_FOR_VIDEOS) {
                suppressSwitchCallbacks = true;
                binding.backupVideosSwitch.setChecked(false);
                suppressSwitchCallbacks = false;
            }
            Toast.makeText(this, R.string.toast_permission_not_granted, Toast.LENGTH_LONG).show();
            refreshPermissionBanner();
        }
    }

    private void onMediaPermissionGranted(final int requestCode) {
        refreshPermissionBanner();
        if (requestCode == REQ_MEDIA_FOR_VIDEOS) {
            prefs.edit().putBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, true).apply();
            refreshMediaSettingsSummaries();
        }
        PBApplication.getMediaStore().sync();
        if (requestCode == REQ_MEDIA_FOR_FOLDERS) {
            loadBucketsAsync(true);
        } else {
            loadBucketsAsync(false);
            if (requestCode == REQ_MEDIA_FOR_SERVICE) {
                verifyServerAndLaunchService();
            }
        }
    }

    private void tintStatusPill(@NonNull final TextView badge,
                                final int textColorRes,
                                final int bgColorRes) {
        badge.setTextColor(ContextCompat.getColor(this, textColorRes));
        if (badge.getBackground() != null) {
            DrawableCompat.setTint(badge.getBackground().mutate(), ContextCompat.getColor(this, bgColorRes));
        }
    }

    @Override
    public void onSyncMediaStoreTaskPostExecute() {
        if (!isFinishing() && !isDestroyed()) {
            refreshCounts();
        }
    }

    @Override
    public void onMediaStateChanged(@NonNull final PBMedia media) {
        if (!isFinishing() && !isDestroyed()) {
            refreshCounts();
        }
    }

    @Override
    public void onUploadProgress(@NonNull final PBUploadProgress progress) {
        if (!isFinishing() && !isDestroyed()) {
            renderProgress(progress);
        }
    }

    @Override
    public void onMessage(@NonNull final String message) {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onServiceRunningChanged(final boolean running) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                refreshServiceCard();
            }
        });
    }
}

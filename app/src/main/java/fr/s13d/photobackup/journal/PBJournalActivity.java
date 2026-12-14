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
package fr.s13d.photobackup.journal;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.PopupMenu;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.PBConstants;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.databinding.ActivityJournalBinding;
import fr.s13d.photobackup.interfaces.PBMediaSenderInterface;
import fr.s13d.photobackup.interfaces.PBMediaStoreInterface;
import fr.s13d.photobackup.media.PBMedia;
import fr.s13d.photobackup.media.PBMediaStore;
import fr.s13d.photobackup.ui.PBBaseActivity;
import fr.s13d.photobackup.ui.PBServerConfigActivity;
import fr.s13d.photobackup.util.PBEdgeToEdgeHelper;
import fr.s13d.photobackup.util.PBPermissionHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import fr.s13d.photobackup.util.PBTactileMotion;

/**
 * Style C Soft Tactile 2.5D Upload Journal screen with recessed search bar,
 * sculpted filter pills, themed popup menu, multi-select batch upload and safe space cleanup.
 */
public class PBJournalActivity extends PBBaseActivity
        implements PBMediaStoreInterface, PBMediaSenderInterface, PBJournalAdapter.OnMediaInteractionListener {

    private static final int REQ_MEDIA_PERMISSION = 201;

    private ActivityJournalBinding binding;
    private SharedPreferences prefs;
    private PBJournalAdapter adapter;
    private final ExecutorService cleanupExecutor = Executors.newSingleThreadExecutor();
    private String searchQuery = "";
    private int pendingTrashCount = 0;

    private boolean filterSaved = true;
    private boolean filterWaiting = true;
    private boolean filterError = true;

    private final ActivityResultLauncher<IntentSenderRequest> trashRequestLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    Toast.makeText(this, getString(R.string.free_space_done, pendingTrashCount), Toast.LENGTH_LONG).show();
                    PBApplication.getMediaStore().sync();
                } else {
                    Toast.makeText(this, R.string.free_space_cancelled, Toast.LENGTH_SHORT).show();
                }
                pendingTrashCount = 0;
            });

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityJournalBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        PBEdgeToEdgeHelper.apply(this, binding.rootContainer);
        setTitle(R.string.journal_title);

        prefs = PBPreferenceMigrator.getDefaultPrefs(this);

        adapter = new PBJournalAdapter(this, this);
        binding.journalRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        binding.journalRecyclerView.setAdapter(adapter);

        applyInitialFilterState(getIntent());
        setupListeners();
        PBTactileMotion.attachPressFeedback(
                binding.btnBack,
                binding.btnTopUploadAll,
                binding.chipSaved,
                binding.chipWaiting,
                binding.chipError,
                binding.btnRetryFailed,
                binding.btnSelectAll,
                binding.btnUploadSelected,
                binding.emptyActionButton
        );
    }

    @Override
    protected void onStart() {
        super.onStart();
        PBApplication.getMediaStore().addInterface(this);
        PBApplication.getMediaSender().addInterface(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshList();
        if (PBPermissionHelper.hasAnyMediaAccess(this, false)) {
            PBApplication.getMediaStore().sync();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        PBApplication.getMediaStore().removeInterface(this);
        PBApplication.getMediaSender().removeInterface(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cleanupExecutor.shutdownNow();
        if (adapter != null) {
            adapter.close();
        }
    }

    private void applyInitialFilterState(@Nullable final Intent intent) {
        final String focus = intent != null
                ? intent.getStringExtra(PBConstants.EXTRA_JOURNAL_FOCUS_STATE)
                : null;
        if (PBMedia.PBMediaState.SYNCED.name().equals(focus)) {
            filterSaved = true;
            filterWaiting = false;
            filterError = false;
        } else if (PBMedia.PBMediaState.WAITING.name().equals(focus)) {
            filterSaved = false;
            filterWaiting = true;
            filterError = false;
        } else if (PBMedia.PBMediaState.ERROR.name().equals(focus)) {
            filterSaved = false;
            filterWaiting = false;
            filterError = true;
        } else {
            filterSaved = prefs.getBoolean(PBMedia.PBMediaState.SYNCED.name(), true);
            filterWaiting = prefs.getBoolean(PBMedia.PBMediaState.WAITING.name(), true);
            filterError = prefs.getBoolean(PBMedia.PBMediaState.ERROR.name(), true);
        }
    }

    private void setupListeners() {
        binding.btnBack.setOnClickListener(v -> {
            if (adapter != null && adapter.isSelectionMode()) {
                adapter.clearSelection();
            } else {
                finish();
            }
        });
        binding.btnTopUploadAll.setOnClickListener(v -> triggerUploadAll());
        binding.btnMoreMenu.setOnClickListener(this::showOverflowPopup);

        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after) {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                refreshList();
            }

            @Override
            public void afterTextChanged(final Editable s) {
            }
        });

        binding.chipSaved.setOnClickListener(v -> {
            filterSaved = !filterSaved;
            prefs.edit().putBoolean(PBMedia.PBMediaState.SYNCED.name(), filterSaved).apply();
            refreshList();
        });
        binding.chipWaiting.setOnClickListener(v -> {
            filterWaiting = !filterWaiting;
            prefs.edit().putBoolean(PBMedia.PBMediaState.WAITING.name(), filterWaiting).apply();
            refreshList();
        });
        binding.chipError.setOnClickListener(v -> {
            filterError = !filterError;
            prefs.edit().putBoolean(PBMedia.PBMediaState.ERROR.name(), filterError).apply();
            refreshList();
        });

        binding.btnRetryFailed.setOnClickListener(v -> triggerRetryFailed());
        binding.btnSelectAll.setOnClickListener(v -> adapter.selectAllVisible());
        binding.btnCancelSelection.setOnClickListener(v -> adapter.clearSelection());
        binding.btnUploadSelected.setOnClickListener(v -> triggerUploadSelected());

        binding.swipeRefresh.setColorSchemeResources(R.color.pb_primary);
        binding.swipeRefresh.setOnRefreshListener(() -> {
            if (PBPermissionHelper.hasAnyMediaAccess(this, false)) {
                PBApplication.getMediaStore().sync();
            } else {
                binding.swipeRefresh.setRefreshing(false);
                refreshList();
            }
        });

        binding.emptyActionButton.setOnClickListener(v -> {
            final boolean includeVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
            final String[] required = PBPermissionHelper.getRequiredMediaPermissions(includeVideos);
            if (required.length > 0) {
                ActivityCompat.requestPermissions(this, required, REQ_MEDIA_PERMISSION);
            }
        });
    }

    private void showOverflowPopup(@NonNull final View anchor) {
        final ContextThemeWrapper themed = new ContextThemeWrapper(this, R.style.PBPopupOverlay);
        final PopupMenu popup = new PopupMenu(themed, anchor);
        popup.getMenu().add(0, R.id.menu_free_space, 0, R.string.journal_menu_free_space);
        popup.getMenu().add(0, R.id.menu_reset_history, 1, R.string.journal_menu_reset_history);
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.menu_free_space) {
                promptFreeUpBackedUpSpace();
                return true;
            } else if (item.getItemId() == R.id.menu_reset_history) {
                promptResetSyncHistory();
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void updateFilterPill(@NonNull final TextView pill, final boolean active, @NonNull final String label) {
        pill.setSelected(active);
        pill.setText(active ? ("✓ " + label) : label);
        pill.setTextColor(ContextCompat.getColor(
                this, active ? R.color.pb_on_primary : R.color.pb_text_primary));
    }

    private void refreshList() {
        binding.swipeRefresh.setRefreshing(false);

        final boolean hasAccess = PBPermissionHelper.hasAnyMediaAccess(this, false);
        final PBMediaStore.MediaCounts counts = PBApplication.getMediaStore().getCounts();

        updateFilterPill(binding.chipSaved, filterSaved, getString(R.string.journal_filter_saved_count, counts.saved));
        updateFilterPill(binding.chipWaiting, filterWaiting, getString(R.string.journal_filter_waiting_count, counts.waiting));
        updateFilterPill(binding.chipError, filterError, getString(R.string.journal_filter_error_count, counts.error));

        if (counts.error > 0) {
            binding.retryBanner.setVisibility(View.VISIBLE);
            binding.retryBannerText.setText(getString(R.string.journal_filter_error_count, counts.error));
        } else {
            binding.retryBanner.setVisibility(View.GONE);
        }

        if (!hasAccess) {
            adapter.submitList(new ArrayList<>());
            binding.emptyStateContainer.setVisibility(View.VISIBLE);
            binding.emptyTitleText.setText(R.string.journal_no_permission_title);
            binding.emptyDescText.setText(R.string.journal_no_permission_desc);
            binding.emptyActionButton.setVisibility(View.VISIBLE);
            return;
        }

        final List<PBMedia> filtered = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            final PBMedia.PBMediaState state = media.getState();
            final boolean stateMatches = (state == PBMedia.PBMediaState.SYNCED && filterSaved)
                    || (state == PBMedia.PBMediaState.WAITING && filterWaiting)
                    || (state == PBMedia.PBMediaState.ERROR && filterError);
            if (!stateMatches) {
                continue;
            }
            if (!searchQuery.isEmpty()) {
                final String nameLower = media.getDisplayName().toLowerCase(Locale.ROOT);
                final String folderLower = media.getBucketName().toLowerCase(Locale.ROOT);
                if (!nameLower.contains(searchQuery) && !folderLower.contains(searchQuery)) {
                    continue;
                }
            }
            filtered.add(media);
        }
        adapter.submitList(filtered);

        if (filtered.isEmpty()) {
            binding.emptyStateContainer.setVisibility(View.VISIBLE);
            binding.emptyTitleText.setText(R.string.journal_empty_title);
            binding.emptyDescText.setText(R.string.journal_empty_desc);
            binding.emptyActionButton.setVisibility(View.GONE);
        } else {
            binding.emptyStateContainer.setVisibility(View.GONE);
        }
    }

    @Override
    public void onMediaClick(@NonNull final PBMedia media) {
        showMediaDetailDialog(media);
    }

    @Override
    public void onSelectionChanged(final boolean selectionMode, final int selectedCount) {
        binding.selectionActionBar.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        if (selectionMode) {
            binding.selectionCountText.setText(getString(R.string.journal_selection_count, selectedCount));
        }
    }

    private void showMediaDetailDialog(@NonNull final PBMedia media) {
        final String folder = media.getBucketName().isEmpty() ? "-" : media.getBucketName();
        final String size = media.getSizeBytes() > 0
                ? Formatter.formatShortFileSize(this, media.getSizeBytes())
                : "-";
        final String statusLabel;
        switch (media.getState()) {
            case SYNCED:
                statusLabel = getString(R.string.journal_backedup);
                break;
            case ERROR:
                statusLabel = getString(R.string.journal_error);
                break;
            case WAITING:
            default:
                statusLabel = getString(R.string.journal_waiting);
                break;
        }

        final String message;
        if (media.getState() == PBMedia.PBMediaState.ERROR && !media.getErrorMessage().isEmpty()) {
            message = getString(R.string.manual_backup_message_with_error,
                    media.getDisplayName(), folder, size, statusLabel, media.getErrorMessage());
        } else {
            message = getString(R.string.manual_backup_message,
                    media.getDisplayName(), folder, size, statusLabel);
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.manual_backup_title)
                .setMessage(message)
                .setPositiveButton(R.string.manual_backup_action, (dialog, which) -> {
                    if (!PBPreferenceMigrator.isServerConfigured(prefs)) {
                        Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
                        startActivity(new Intent(this, PBServerConfigActivity.class));
                        return;
                    }
                    PBApplication.getMediaSender().enqueueMedia(media, true);
                    Toast.makeText(this,
                            getString(R.string.toast_manual_upload_started, media.getDisplayName()),
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void triggerUploadSelected() {
        if (!PBPreferenceMigrator.isServerConfigured(prefs)) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, PBServerConfigActivity.class));
            return;
        }
        final List<PBMedia> selected = adapter.getSelectedItems();
        adapter.clearSelection();
        if (selected.isEmpty()) {
            return;
        }
        final int queued = PBApplication.getMediaSender().enqueueBatch(selected, true);
        Toast.makeText(this, getString(R.string.toast_upload_all_started, queued), Toast.LENGTH_SHORT).show();
    }

    private void triggerUploadAll() {
        if (!PBPreferenceMigrator.isServerConfigured(prefs)) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, PBServerConfigActivity.class));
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
        Toast.makeText(this, getString(R.string.toast_upload_all_started, queued), Toast.LENGTH_SHORT).show();
    }

    private void triggerRetryFailed() {
        if (!PBPreferenceMigrator.isServerConfigured(prefs)) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, PBServerConfigActivity.class));
            return;
        }
        final List<PBMedia> failed = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            if (media.getState() == PBMedia.PBMediaState.ERROR) {
                failed.add(media);
            }
        }
        if (failed.isEmpty()) {
            Toast.makeText(this, R.string.toast_retry_failed_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final int queued = PBApplication.getMediaSender().enqueueBatch(failed, true);
        Toast.makeText(this, getString(R.string.toast_retry_failed_started, queued), Toast.LENGTH_SHORT).show();
    }

    private void promptResetSyncHistory() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.journal_reset_title)
                .setMessage(R.string.journal_reset_message)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    PBApplication.getMediaStore().resetAllSyncStates();
                    Toast.makeText(this, R.string.journal_reset_done, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void promptFreeUpBackedUpSpace() {
        final List<PBMedia> syncedItems = new ArrayList<>();
        long totalBytes = 0L;
        for (final PBMedia m : PBApplication.getMediaStore().getMediaList()) {
            if (m.getState() == PBMedia.PBMediaState.SYNCED) {
                syncedItems.add(m);
                totalBytes += Math.max(0L, m.getSizeBytes());
            }
        }
        if (syncedItems.isEmpty()) {
            Toast.makeText(this, R.string.free_space_none, Toast.LENGTH_SHORT).show();
            return;
        }

        final String sizeStr = Formatter.formatShortFileSize(this, totalBytes);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.free_space_title)
                .setMessage(getString(R.string.free_space_confirm_message, syncedItems.size(), sizeStr))
                .setPositiveButton(R.string.free_space_action, (dialog, which) -> executeSafeSpaceCleanup(syncedItems))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void executeSafeSpaceCleanup(@NonNull final List<PBMedia> syncedItems) {
        final List<Uri> uris = new ArrayList<>(syncedItems.size());
        for (final PBMedia m : syncedItems) {
            uris.add(m.getContentUri());
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                pendingTrashCount = uris.size();
                final PendingIntent pi = MediaStore.createTrashRequest(getContentResolver(), uris, true);
                trashRequestLauncher.launch(new IntentSenderRequest.Builder(pi.getIntentSender()).build());
            } catch (Exception e) {
                pendingTrashCount = 0;
                Toast.makeText(this, R.string.free_space_cancelled, Toast.LENGTH_SHORT).show();
            }
            return;
        }

        cleanupExecutor.execute(() -> {
            int deleted = 0;
            for (final Uri uri : uris) {
                try {
                    if (getContentResolver().delete(uri, null, null) > 0) {
                        deleted++;
                    }
                } catch (SecurityException ignored) {
                }
            }
            final int count = deleted;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    Toast.makeText(this, getString(R.string.free_space_done, count), Toast.LENGTH_LONG).show();
                    PBApplication.getMediaStore().sync();
                }
            });
        });
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA_PERMISSION) {
            if (PBPermissionHelper.hasAnyMediaAccess(this, false)) {
                PBApplication.getMediaStore().sync();
            } else {
                Toast.makeText(this, R.string.toast_permission_not_granted, Toast.LENGTH_LONG).show();
            }
            refreshList();
        }
    }

    @Override
    public void onSyncMediaStoreTaskPostExecute() {
        if (!isFinishing() && !isDestroyed()) {
            refreshList();
        }
    }

    @Override
    public void onMediaStateChanged(@NonNull final PBMedia media) {
        if (!isFinishing() && !isDestroyed()) {
            refreshList();
        }
    }

    @Override
    public void onMessage(@NonNull final String message) {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        }
    }
}

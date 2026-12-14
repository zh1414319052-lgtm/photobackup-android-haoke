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
package fr.s13d.photobackup.media;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import fr.s13d.photobackup.Log;
import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.interfaces.PBMediaSenderInterface;
import fr.s13d.photobackup.transport.PBPhotoBackupTransport;
import fr.s13d.photobackup.transport.PBServerProfile;
import fr.s13d.photobackup.transport.PBSmbTransport;
import fr.s13d.photobackup.transport.PBUploadProgress;
import fr.s13d.photobackup.transport.PBWebDavTransport;
import fr.s13d.photobackup.util.PBDevicePolicyHelper;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBNotificationHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import okhttp3.HttpUrl;

/**
 * Multi-backend serialized upload engine supporting PhotoBackup, WebDAV and SMB2/SMB3,
 * live byte progress/throughput callbacks, smart device policies and Share-intent direct upload.
 */
public class PBMediaSender {

    private static final String LOG_TAG = "PBMediaSender";
    private static final long RECENT_THRESHOLD_SECONDS = 600L;

    public interface TestCallback {
        void onResult(boolean success, @NonNull String message, @Nullable String redirectedBaseUrl);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService uploadExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService testExecutor = Executors.newCachedThreadPool();
    private final CopyOnWriteArraySet<PBMediaSenderInterface> listeners = new CopyOnWriteArraySet<>();
    private final Set<Long> queuedIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger pendingCount = new AtomicInteger(0);
    private volatile PBUploadProgress latestProgress = PBUploadProgress.idle();

    public PBMediaSender(@NonNull final Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void addInterface(@NonNull final PBMediaSenderInterface listener) {
        listeners.add(listener);
    }

    public void removeInterface(@NonNull final PBMediaSenderInterface listener) {
        listeners.remove(listener);
    }

    @NonNull
    public PBUploadProgress getLatestProgress() {
        return latestProgress;
    }

    public int getPendingCount() {
        return Math.max(0, pendingCount.get());
    }

    public boolean isAutoPolicySatisfiedNow() {
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        return PBDevicePolicyHelper.isAutoNetworkAllowed(appContext, prefs)
                && PBDevicePolicyHelper.isPowerPolicySatisfied(appContext, prefs);
    }

    /**
     * Enqueues a single media item. When forceManual is true, bypasses automatic Wi-Fi,
     * SSID, battery, recent-only and file-size filters so explicit user actions run immediately.
     */
    public boolean enqueueMedia(@NonNull final PBMedia media, final boolean forceManual) {
        if (!forceManual && !passesAutoFilters(media)) {
            return false;
        }
        if (!queuedIds.add(media.getId())) {
            return false;
        }
        final int remaining = pendingCount.incrementAndGet();
        dispatchProgress(new PBUploadProgress(true, media.getDisplayName(), 0L, media.getSizeBytes(), 0L, remaining));

        uploadExecutor.execute(() -> {
            try {
                performUpload(media, forceManual);
            } finally {
                queuedIds.remove(media.getId());
                final int left = Math.max(0, pendingCount.decrementAndGet());
                if (left == 0) {
                    dispatchProgress(PBUploadProgress.idle());
                } else {
                    dispatchProgress(new PBUploadProgress(true, media.getDisplayName(), 0L, 0L, 0L, left));
                }
            }
        });
        return true;
    }

    public int enqueueBatch(@NonNull final Collection<PBMedia> items, final boolean forceManual) {
        int count = 0;
        for (final PBMedia media : items) {
            if (enqueueMedia(media, forceManual)) {
                count++;
            }
        }
        return count;
    }

    private boolean passesAutoFilters(@NonNull final PBMedia media) {
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        if (!PBDevicePolicyHelper.isAutoNetworkAllowed(appContext, prefs)) {
            Log.i(LOG_TAG, "Deferred auto upload (network/SSID policy): " + media.getDisplayName());
            return false;
        }
        if (!PBDevicePolicyHelper.isPowerPolicySatisfied(appContext, prefs)) {
            Log.i(LOG_TAG, "Deferred auto upload (charging/battery policy): " + media.getDisplayName());
            return false;
        }
        final boolean recentOnly = PBPreferenceMigrator.isRecentUploadOnly(prefs);
        if (recentOnly && media.getAgeSeconds() >= RECENT_THRESHOLD_SECONDS) {
            return false;
        }
        final long sizeBytes = media.getSizeBytes();
        if (!PBDevicePolicyHelper.isFileSizeAllowedForAuto(appContext, prefs, sizeBytes)) {
            Log.i(LOG_TAG, "Filtered auto upload by file size rules: " + media.getDisplayName());
            return false;
        }
        return true;
    }

    private void performUpload(@NonNull final PBMedia media, final boolean forceManual) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);

        if (!profile.isValid()) {
            markFailure(media, localized.getString(R.string.error_server_not_configured), forceManual);
            return;
        }
        if (!PBDevicePolicyHelper.isNetworkConnected(appContext)) {
            if (forceManual) {
                markFailure(media, localized.getString(R.string.error_no_network), true);
            } else {
                media.setState(PBMedia.PBMediaState.WAITING);
                notifyMediaChanged(media);
            }
            return;
        }
        if (!forceManual && (!PBDevicePolicyHelper.isAutoNetworkAllowed(appContext, prefs)
                || !PBDevicePolicyHelper.isPowerPolicySatisfied(appContext, prefs))) {
            media.setState(PBMedia.PBMediaState.WAITING);
            notifyMediaChanged(media);
            return;
        }

        final long fileSize = resolveContentLength(media.getContentUri(), media.getSizeBytes(), media.getPath());
        if (fileSize < 0L) {
            markFailure(media, localized.getString(R.string.error_file_unreadable), forceManual);
            return;
        }

        final PBUploadProgress.Listener progressListener = (written, total, bps) ->
                dispatchProgress(new PBUploadProgress(
                        true, media.getDisplayName(), written, total, bps, getPendingCount()));

        final PBPhotoBackupTransport.Result result = dispatchTransportUpload(
                profile,
                media.getContentUri(),
                media.getDisplayName(),
                media.getMimeType(),
                fileSize,
                media.getDateAdded(),
                progressListener
        );

        if (result.success) {
            markSuccess(media, forceManual);
        } else {
            markFailure(media, result.message, forceManual);
        }
    }

    /**
     * Synchronous helper for System Share-sheet direct upload of arbitrary Content Uris.
     * Call from a background thread.
     */
    @NonNull
    public PBPhotoBackupTransport.Result uploadAdHocUri(@NonNull final Uri contentUri,
                                                        @NonNull final String fileName,
                                                        @NonNull final String mimeType,
                                                        final long knownSize,
                                                        @Nullable final PBUploadProgress.Listener progressListener) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        final PBServerProfile profile = PBServerProfile.fromPrefs(prefs);
        if (!profile.isValid()) {
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.error_server_not_configured), null, false);
        }
        if (!PBDevicePolicyHelper.isNetworkConnected(appContext)) {
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.error_no_network), null, false);
        }
        final long size = resolveContentLength(contentUri, knownSize, null);
        if (size < 0L) {
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.error_file_unreadable), null, false);
        }
        return dispatchTransportUpload(
                profile,
                contentUri,
                fileName,
                mimeType,
                size,
                System.currentTimeMillis() / 1000L,
                progressListener
        );
    }

    @NonNull
    private PBPhotoBackupTransport.Result dispatchTransportUpload(
            @NonNull final PBServerProfile profile,
            @NonNull final Uri contentUri,
            @NonNull final String fileName,
            @NonNull final String mimeType,
            final long fileSize,
            final long dateAddedSeconds,
            @Nullable final PBUploadProgress.Listener progressListener) {
        switch (profile.backendType) {
            case WEBDAV:
                return PBWebDavTransport.uploadStream(
                        appContext, profile, contentUri, fileName, mimeType, fileSize, dateAddedSeconds, progressListener);
            case SMB:
                return PBSmbTransport.uploadStream(
                        appContext, profile, contentUri, fileName, fileSize, dateAddedSeconds, progressListener);
            case PHOTOBACKUP:
            default:
                return PBPhotoBackupTransport.uploadStream(
                        appContext, profile, contentUri, fileName, mimeType, fileSize, progressListener);
        }
    }

    /**
     * Tests connectivity for any configured backend profile (PhotoBackup, WebDAV or SMB).
     */
    public void testProfile(@NonNull final PBServerProfile profile, @NonNull final TestCallback callback) {
        testExecutor.execute(() -> {
            final PBPhotoBackupTransport.Result result;
            switch (profile.backendType) {
                case WEBDAV:
                    result = PBWebDavTransport.testConnection(appContext, profile);
                    break;
                case SMB:
                    result = PBSmbTransport.testConnection(appContext, profile);
                    break;
                case PHOTOBACKUP:
                default:
                    result = PBPhotoBackupTransport.testConnection(appContext, profile);
                    break;
            }
            mainHandler.post(() -> callback.onResult(result.success, result.message, result.redirectedBaseUrl));
        });
    }

    private void markSuccess(@NonNull final PBMedia media, final boolean notifyToast) {
        media.setState(PBMedia.PBMediaState.SYNCED);
        media.setErrorMessage("");
        refreshErrorNotificationFromStore();
        final Context localized = PBLocaleManager.wrapContext(appContext);
        mainHandler.post(() -> {
            for (final PBMediaSenderInterface listener : listeners) {
                listener.onMediaStateChanged(media);
                listener.onSendSuccess();
                if (notifyToast) {
                    listener.onMessage(localized.getString(R.string.toast_upload_success, media.getDisplayName()));
                }
            }
        });
    }

    private void markFailure(@NonNull final PBMedia media,
                             @NonNull final String reason,
                             final boolean notifyToast) {
        media.setState(PBMedia.PBMediaState.ERROR);
        media.setErrorMessage(reason);
        refreshErrorNotificationFromStore();
        final Context localized = PBLocaleManager.wrapContext(appContext);
        mainHandler.post(() -> {
            for (final PBMediaSenderInterface listener : listeners) {
                listener.onMediaStateChanged(media);
                listener.onSendFailure();
                if (notifyToast) {
                    listener.onMessage(localized.getString(R.string.toast_upload_failed, media.getDisplayName(), reason));
                }
            }
        });
    }

    private void refreshErrorNotificationFromStore() {
        final int errorCount = PBApplication.getMediaStore().getCounts().error;
        if (errorCount > 0) {
            PBNotificationHelper.showErrorNotification(appContext, errorCount);
        } else {
            PBNotificationHelper.cancelErrorNotification(appContext);
        }
    }

    private void notifyMediaChanged(@NonNull final PBMedia media) {
        mainHandler.post(() -> {
            for (final PBMediaSenderInterface listener : listeners) {
                listener.onMediaStateChanged(media);
            }
        });
    }

    private void dispatchProgress(@NonNull final PBUploadProgress progress) {
        latestProgress = progress;
        mainHandler.post(() -> {
            for (final PBMediaSenderInterface listener : listeners) {
                listener.onUploadProgress(progress);
            }
        });
    }

    private long resolveContentLength(@NonNull final Uri uri,
                                      final long knownSize,
                                      @Nullable final String fallbackPath) {
        try (AssetFileDescriptor afd = appContext.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (afd != null && afd.getLength() >= 0L) {
                return afd.getLength();
            }
        } catch (Exception ignored) {
            // Fall through
        }
        if (knownSize > 0L) {
            return knownSize;
        }
        if (fallbackPath != null) {
            final File f = new File(fallbackPath);
            if (f.exists() && f.canRead()) {
                return f.length();
            }
        }
        return -1L;
    }

    // Utility delegates kept for unit test compatibility
    @Nullable
    public static String resolveRedirectUrl(@NonNull final HttpUrl origin, @Nullable final String location) {
        return PBPhotoBackupTransport.resolveRedirectUrl(origin, location);
    }

    @Nullable
    public static String stripTestSuffix(@Nullable final String url) {
        return PBPhotoBackupTransport.stripTestSuffix(url);
    }
}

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

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

import fr.s13d.photobackup.interfaces.PBMediaSenderInterface;
import fr.s13d.photobackup.interfaces.PBMediaStoreInterface;
import fr.s13d.photobackup.media.PBMedia;
import fr.s13d.photobackup.media.PBMediaSender;
import fr.s13d.photobackup.transport.PBUploadProgress;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBNotificationHelper;
import fr.s13d.photobackup.util.PBPermissionHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;

/**
 * Foreground backup service watching MediaStore changes, connectivity/SSID recovery
 * and battery charging recovery with live progress notifications.
 */
public class PBService extends Service implements PBMediaStoreInterface, PBMediaSenderInterface {

    private static final String LOG_TAG = "PBService";
    private static final long OBSERVER_SETTLE_DELAY_MS = 1000L;
    private static final long AUTO_RETRY_COOLDOWN_MS = 25_000L;
    private static final long AUTO_RETRY_MAX_AGE_SECONDS = 3600L * 24L * 7L;

    public interface ServiceStateListener {
        void onServiceRunningChanged(boolean running);
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final CopyOnWriteArraySet<ServiceStateListener> STATE_LISTENERS = new CopyOnWriteArraySet<>();

    private final Binder binder = new Binder();
    private HandlerThread observerThread;
    private Handler observerHandler;
    private MediaContentObserver imagesObserver;
    private MediaContentObserver videosObserver;
    private ConnectivityManager.NetworkCallback networkCallback;
    private BroadcastReceiver powerReceiver;
    private long lastAutoRetryMs = 0L;

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static void addStateListener(@NonNull final ServiceStateListener listener) {
        STATE_LISTENERS.add(listener);
    }

    public static void removeStateListener(@NonNull final ServiceStateListener listener) {
        STATE_LISTENERS.remove(listener);
    }

    private static void setRunningState(final boolean running) {
        RUNNING.set(running);
        for (final ServiceStateListener listener : STATE_LISTENERS) {
            listener.onServiceRunningChanged(running);
        }
    }

    public static boolean startBackupService(@NonNull final Context context) {
        final Intent intent = new Intent(context.getApplicationContext(), PBService.class);
        intent.setAction(PBConstants.ACTION_START_SERVICE);
        try {
            ContextCompat.startForegroundService(context.getApplicationContext(), intent);
            return true;
        } catch (Exception e) {
            Log.e(LOG_TAG, e);
            return false;
        }
    }

    public static void stopBackupService(@NonNull final Context context) {
        final Intent intent = new Intent(context.getApplicationContext(), PBService.class);
        context.getApplicationContext().stopService(intent);
    }

    @Override
    protected void attachBaseContext(final Context base) {
        super.attachBaseContext(PBLocaleManager.wrapContext(base));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        promoteToForeground(PBApplication.getMediaSender().getLatestProgress());
        setRunningState(true);

        observerThread = new HandlerThread("PBMediaObserverThread");
        observerThread.start();
        observerHandler = new Handler(observerThread.getLooper());

        imagesObserver = new MediaContentObserver(observerHandler, false);
        videosObserver = new MediaContentObserver(observerHandler, true);

        getContentResolver().registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, imagesObserver);
        getContentResolver().registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, videosObserver);

        registerNetworkCallbackIfSupported();
        registerPowerReceiver();

        PBApplication.getMediaStore().addInterface(this);
        PBApplication.getMediaSender().addInterface(this);
        PBApplication.getMediaStore().sync();

        Log.i(LOG_TAG, "PhotoBackup foreground service created");
    }

    @Override
    public int onStartCommand(@Nullable final Intent intent, final int flags, final int startId) {
        promoteToForeground(PBApplication.getMediaSender().getLatestProgress());

        final String action = intent != null ? intent.getAction() : null;
        if (PBConstants.ACTION_STOP_SERVICE.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        } else if (PBConstants.ACTION_UPLOAD_ALL.equals(action)) {
            uploadAllUnsynced(true);
        } else if (PBConstants.ACTION_RETRY_FAILED.equals(action)) {
            retryFailedItems();
        } else if (PBConstants.ACTION_UPLOAD_ONE.equals(action) && intent != null) {
            final long id = intent.getLongExtra(PBConstants.EXTRA_MEDIA_ID, -1L);
            if (id >= 0) {
                final PBMedia media = PBApplication.getMediaStore().findById(id);
                if (media != null) {
                    PBApplication.getMediaSender().enqueueMedia(media, true);
                }
            }
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        PBLocaleManager.wrapContext(this);
        promoteToForeground(PBApplication.getMediaSender().getLatestProgress());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        setRunningState(false);

        if (imagesObserver != null) {
            getContentResolver().unregisterContentObserver(imagesObserver);
            imagesObserver = null;
        }
        if (videosObserver != null) {
            getContentResolver().unregisterContentObserver(videosObserver);
            videosObserver = null;
        }
        unregisterNetworkCallback();
        unregisterPowerReceiver();

        if (observerThread != null) {
            observerThread.quitSafely();
            observerThread = null;
            observerHandler = null;
        }

        PBApplication.getMediaStore().removeInterface(this);
        PBApplication.getMediaSender().removeInterface(this);

        Log.i(LOG_TAG, "PhotoBackup foreground service stopped");
    }

    @Nullable
    @Override
    public IBinder onBind(final Intent intent) {
        return binder;
    }

    public class Binder extends android.os.Binder {
        public PBService getService() {
            return PBService.this;
        }
    }

    private void promoteToForeground(@Nullable final PBUploadProgress progress) {
        final Notification notification = PBNotificationHelper.buildServiceNotification(this, progress);
        final int serviceType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                : 0;
        ServiceCompat.startForeground(this, PBNotificationHelper.NOTIF_ID_SERVICE, notification, serviceType);
    }

    private void updateForegroundNotification(@NonNull final PBUploadProgress progress) {
        if (!isRunning()) {
            return;
        }
        final NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(PBNotificationHelper.NOTIF_ID_SERVICE,
                    PBNotificationHelper.buildServiceNotification(this, progress));
        }
    }

    public int uploadAllUnsynced(final boolean forceManual) {
        final List<PBMedia> unsynced = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            if (media.getState() != PBMedia.PBMediaState.SYNCED) {
                unsynced.add(media);
            }
        }
        return PBApplication.getMediaSender().enqueueBatch(unsynced, forceManual);
    }

    public int retryFailedItems() {
        final List<PBMedia> failed = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            if (media.getState() == PBMedia.PBMediaState.ERROR) {
                failed.add(media);
            }
        }
        return PBApplication.getMediaSender().enqueueBatch(failed, true);
    }

    public void enqueueEligibleAutoMedia(final boolean includeRecentRetries) {
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(this);
        if (!prefs.getBoolean(PBConstants.PREF_SERVICE_RUNNING, false)) {
            return;
        }
        final PBMediaSender sender = PBApplication.getMediaSender();
        if (!sender.isAutoPolicySatisfiedNow()) {
            return;
        }
        final boolean recentOnly = PBPreferenceMigrator.isRecentUploadOnly(prefs);
        final List<PBMedia> candidates = new ArrayList<>();
        for (final PBMedia media : PBApplication.getMediaStore().getMediaList()) {
            if (media.getState() == PBMedia.PBMediaState.SYNCED) {
                continue;
            }
            if (!recentOnly) {
                if (media.getState() == PBMedia.PBMediaState.WAITING || includeRecentRetries) {
                    candidates.add(media);
                }
            } else if (includeRecentRetries && media.getAgeSeconds() < AUTO_RETRY_MAX_AGE_SECONDS) {
                candidates.add(media);
            }
        }
        if (!candidates.isEmpty()) {
            sender.enqueueBatch(candidates, false);
        }
    }

    private void registerPowerReceiver() {
        powerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                triggerAutoRecoveryUpload();
            }
        };
        final IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_BATTERY_OKAY);
        ContextCompat.registerReceiver(this, powerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void unregisterPowerReceiver() {
        if (powerReceiver != null) {
            try {
                unregisterReceiver(powerReceiver);
            } catch (Exception ignored) {
            }
            powerReceiver = null;
        }
    }

    private void registerNetworkCallbackIfSupported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return;
        }
        final ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return;
        }
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull final Network network) {
                triggerAutoRecoveryUpload();
            }

            @Override
            public void onCapabilitiesChanged(@NonNull final Network network,
                                              @NonNull final NetworkCapabilities networkCapabilities) {
                if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    triggerAutoRecoveryUpload();
                }
            }
        };
        try {
            cm.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception e) {
            Log.w(LOG_TAG, e);
            networkCallback = null;
        }
    }

    private void unregisterNetworkCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && networkCallback != null) {
            final ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                try {
                    cm.unregisterNetworkCallback(networkCallback);
                } catch (Exception e) {
                    Log.w(LOG_TAG, e);
                }
            }
            networkCallback = null;
        }
    }

    private void triggerAutoRecoveryUpload() {
        final long now = System.currentTimeMillis();
        if (now - lastAutoRetryMs < AUTO_RETRY_COOLDOWN_MS) {
            return;
        }
        if (PBApplication.getMediaSender().isAutoPolicySatisfiedNow()) {
            lastAutoRetryMs = now;
            enqueueEligibleAutoMedia(true);
        }
    }

    @Override
    public void onSyncMediaStoreTaskPostExecute() {
        enqueueEligibleAutoMedia(false);
    }

    @Override
    public void onUploadProgress(@NonNull final PBUploadProgress progress) {
        updateForegroundNotification(progress);
    }

    private final class MediaContentObserver extends ContentObserver {
        private final boolean isVideo;
        private final Handler handler;

        MediaContentObserver(@NonNull final Handler handler, final boolean isVideo) {
            super(handler);
            this.handler = handler;
            this.isVideo = isVideo;
        }

        @Override
        public void onChange(final boolean selfChange, @Nullable final Uri uri) {
            super.onChange(selfChange, uri);
            final SharedPreferences sp = PBPreferenceMigrator.getDefaultPrefs(PBService.this);
            if (!sp.getBoolean(PBConstants.PREF_SERVICE_RUNNING, false)) {
                return;
            }
            final boolean backupVideos = sp.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);
            if (isVideo && !backupVideos) {
                return;
            }
            if (!PBPermissionHelper.hasAnyMediaAccess(PBService.this, isVideo)) {
                return;
            }

            handler.postDelayed(() -> {
                try {
                    final PBMedia media = PBApplication.getMediaStore().resolveLatestChangedMedia(uri, isVideo);
                    if (media != null && media.getState() != PBMedia.PBMediaState.SYNCED) {
                        PBApplication.getMediaSender().enqueueMedia(media, false);
                    }
                } catch (Exception e) {
                    Log.w(LOG_TAG, e);
                }
            }, OBSERVER_SETTLE_DELAY_MS);
        }
    }
}

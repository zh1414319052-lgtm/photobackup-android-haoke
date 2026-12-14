package fr.s13d.photobackup.util;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import fr.s13d.photobackup.PBActivity;
import fr.s13d.photobackup.PBConstants;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.journal.PBJournalActivity;
import fr.s13d.photobackup.media.PBMedia;
import fr.s13d.photobackup.transport.PBUploadProgress;

/**
 * Centralized Android 8+ NotificationChannel & FLAG_IMMUTABLE notification helper
 * with live upload percentage progress bar and throughput display.
 */
public final class PBNotificationHelper {

    public static final String CHANNEL_SERVICE = "pb_backup_service";
    public static final String CHANNEL_ERRORS = "pb_upload_errors";

    public static final int NOTIF_ID_SERVICE = 1001;
    public static final int NOTIF_ID_ERRORS = 1002;

    private PBNotificationHelper() {
    }

    public static void ensureChannels(@NonNull final Context rawContext) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        final Context context = PBLocaleManager.wrapContext(rawContext);
        final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        final NotificationChannel serviceChannel = new NotificationChannel(
                CHANNEL_SERVICE,
                context.getString(R.string.notif_channel_service_name),
                NotificationManager.IMPORTANCE_LOW
        );
        serviceChannel.setDescription(context.getString(R.string.notif_channel_service_desc));
        serviceChannel.setShowBadge(false);
        nm.createNotificationChannel(serviceChannel);

        final NotificationChannel errorChannel = new NotificationChannel(
                CHANNEL_ERRORS,
                context.getString(R.string.notif_channel_error_name),
                NotificationManager.IMPORTANCE_DEFAULT
        );
        errorChannel.setDescription(context.getString(R.string.notif_channel_error_desc));
        nm.createNotificationChannel(errorChannel);
    }

    @NonNull
    public static Notification buildServiceNotification(@NonNull final Context rawContext,
                                                        @Nullable final PBUploadProgress progress) {
        final Context context = PBLocaleManager.wrapContext(rawContext);
        ensureChannels(context);

        final Intent openAppIntent = new Intent(context, PBActivity.class);
        openAppIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        final PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                NOTIF_ID_SERVICE,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        final NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_backup_white_48dp)
                .setContentTitle(context.getString(R.string.notif_service_title))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentIntent);

        if (progress != null && progress.active && progress.fileName != null) {
            final String speed = PBUploadProgress.formatSpeed(progress.bytesPerSecond);
            builder.setContentText(context.getString(
                    R.string.notif_service_uploading,
                    progress.fileName,
                    progress.percent,
                    speed,
                    progress.remainingCount
            ));
            builder.setProgress(100, progress.percent, progress.totalBytes <= 0L);
        } else {
            builder.setContentText(context.getString(R.string.notif_service_idle));
            builder.setProgress(0, 0, false);
        }
        return builder.build();
    }

    public static void showErrorNotification(@NonNull final Context rawContext, final int failureCount) {
        if (failureCount <= 0) {
            cancelErrorNotification(rawContext);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !PBPermissionHelper.isGranted(rawContext, Manifest.permission.POST_NOTIFICATIONS)) {
            return;
        }
        final Context context = PBLocaleManager.wrapContext(rawContext);
        ensureChannels(context);
        final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        final Intent journalIntent = new Intent(context, PBJournalActivity.class);
        journalIntent.putExtra(PBConstants.EXTRA_JOURNAL_FOCUS_STATE, PBMedia.PBMediaState.ERROR.name());
        journalIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        final PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                NOTIF_ID_ERRORS,
                journalIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        final String body = context.getResources().getQuantityString(R.plurals.notif_failure, failureCount, failureCount);
        final Notification notification = new NotificationCompat.Builder(context, CHANNEL_ERRORS)
                .setSmallIcon(R.drawable.ic_error_outline_white_48dp)
                .setContentTitle(context.getString(R.string.notif_error_title))
                .setContentText(body)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentIntent)
                .build();

        nm.notify(NOTIF_ID_ERRORS, notification);
    }

    public static void cancelErrorNotification(@NonNull final Context context) {
        final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ID_ERRORS);
        }
    }
}

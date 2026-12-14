package fr.s13d.photobackup.util;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * Handles runtime permissions across Android 5 through Android 15+:
 * - API 33+: READ_MEDIA_IMAGES (+ READ_MEDIA_VIDEO when video backup is enabled), POST_NOTIFICATIONS
 * - API 34+: detects READ_MEDIA_VISUAL_USER_SELECTED partial photo access
 * - API 23-32: READ_EXTERNAL_STORAGE
 */
public final class PBPermissionHelper {

    public enum MediaAccessLevel {
        FULL,
        PARTIAL,
        DENIED
    }

    private PBPermissionHelper() {
    }

    @NonNull
    public static MediaAccessLevel getMediaAccessLevel(@NonNull final Context context, final boolean includeVideos) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            final boolean hasImages = isGranted(context, Manifest.permission.READ_MEDIA_IMAGES);
            final boolean hasVideos = !includeVideos || isGranted(context, Manifest.permission.READ_MEDIA_VIDEO);
            if (hasImages && hasVideos) {
                return MediaAccessLevel.FULL;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    && isGranted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
                return MediaAccessLevel.PARTIAL;
            }
            return MediaAccessLevel.DENIED;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return isGranted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
                    ? MediaAccessLevel.FULL
                    : MediaAccessLevel.DENIED;
        }
        return MediaAccessLevel.FULL;
    }

    public static boolean hasAnyMediaAccess(@NonNull final Context context, final boolean includeVideos) {
        return getMediaAccessLevel(context, includeVideos) != MediaAccessLevel.DENIED;
    }

    @NonNull
    public static String[] getRequiredMediaPermissions(final boolean includeVideos) {
        final List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_IMAGES);
            if (includeVideos) {
                perms.add(Manifest.permission.READ_MEDIA_VIDEO);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        return perms.toArray(new String[0]);
    }

    public static boolean shouldRequestNotificationPermission(@NonNull final Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !isGranted(context, Manifest.permission.POST_NOTIFICATIONS);
    }

    public static boolean isGranted(@NonNull final Context context, @NonNull final String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }
}

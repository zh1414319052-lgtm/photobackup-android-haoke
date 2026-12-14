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

import android.content.ContentUris;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

import fr.s13d.photobackup.Log;
import fr.s13d.photobackup.PBApplication;

/**
 * Represents a device image or video tracked for PhotoBackup upload.
 */
public class PBMedia {

    private static final String LOG_TAG = "PBMedia";

    public enum PBMediaState {
        WAITING,
        SYNCED,
        ERROR
    }

    private final long id;
    private final Uri contentUri;
    @Nullable
    private final String path;
    @NonNull
    private final String displayName;
    @NonNull
    private final String bucketId;
    @NonNull
    private final String bucketName;
    @NonNull
    private final String mimeType;
    private final long sizeBytes;
    private final long dateAdded;
    private final boolean video;

    private final SharedPreferences statePrefs;
    private final SharedPreferences errorPrefs;
    private volatile PBMediaState state;
    private volatile String errorMessage;

    PBMedia(@NonNull final Context appContext, @NonNull final Cursor cursor, final boolean isVideo) {
        this.video = isVideo;
        this.id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID));
        final Uri baseUri = isVideo
                ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        this.contentUri = ContentUris.withAppendedId(baseUri, this.id);

        this.path = safeGetString(cursor, MediaStore.MediaColumns.DATA, null);
        String name = safeGetString(cursor, MediaStore.MediaColumns.DISPLAY_NAME, null);
        if ((name == null || name.trim().isEmpty()) && this.path != null && !this.path.isEmpty()) {
            name = new File(this.path).getName();
        }
        this.displayName = (name != null && !name.trim().isEmpty()) ? name : ("media_" + this.id);

        this.bucketId = safeGetString(cursor, MediaStore.Images.Media.BUCKET_ID, "");
        this.bucketName = safeGetString(cursor, MediaStore.Images.Media.BUCKET_DISPLAY_NAME, "");
        final String fallbackMime = isVideo ? "video/mp4" : "image/jpeg";
        final String detectedMime = safeGetString(cursor, MediaStore.MediaColumns.MIME_TYPE, fallbackMime);
        this.mimeType = (detectedMime != null && !detectedMime.trim().isEmpty()) ? detectedMime : fallbackMime;
        this.sizeBytes = Math.max(0L, safeGetLong(cursor, MediaStore.MediaColumns.SIZE, 0L));
        this.dateAdded = safeGetLong(cursor, MediaStore.MediaColumns.DATE_ADDED, 0L);

        this.statePrefs = appContext.getSharedPreferences(PBApplication.PB_MEDIAS_SHARED_PREFS, Context.MODE_PRIVATE);
        this.errorPrefs = appContext.getSharedPreferences(PBApplication.PB_MEDIA_ERRORS_SHARED_PREFS, Context.MODE_PRIVATE);

        final String key = getPreferenceKey();
        this.state = parseState(statePrefs.getString(key, PBMediaState.WAITING.name()));
        this.errorMessage = (this.state == PBMediaState.ERROR)
                ? errorPrefs.getString(key, "")
                : "";
    }

    private static String safeGetString(@NonNull final Cursor cursor,
                                        @NonNull final String column,
                                        @Nullable final String fallback) {
        final int idx = cursor.getColumnIndex(column);
        if (idx < 0 || cursor.isNull(idx)) {
            return fallback;
        }
        final String v = cursor.getString(idx);
        return v != null ? v : fallback;
    }

    private static long safeGetLong(@NonNull final Cursor cursor,
                                    @NonNull final String column,
                                    final long fallback) {
        final int idx = cursor.getColumnIndex(column);
        if (idx < 0 || cursor.isNull(idx)) {
            return fallback;
        }
        return cursor.getLong(idx);
    }

    @NonNull
    public static PBMediaState parseState(@Nullable final String raw) {
        if (raw == null || raw.isEmpty()) {
            return PBMediaState.WAITING;
        }
        try {
            return PBMediaState.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return PBMediaState.WAITING;
        }
    }

    @NonNull
    public String getPreferenceKey() {
        return Long.toString(this.id);
    }

    public long getId() {
        return this.id;
    }

    @NonNull
    public Uri getContentUri() {
        return this.contentUri;
    }

    @Nullable
    public String getPath() {
        return this.path;
    }

    @NonNull
    public String getDisplayName() {
        return this.displayName;
    }

    @NonNull
    public String getBucketId() {
        return this.bucketId;
    }

    @NonNull
    public String getBucketName() {
        return this.bucketName;
    }

    @NonNull
    public String getMimeType() {
        return this.mimeType;
    }

    public long getSizeBytes() {
        return this.sizeBytes;
    }

    public long getDateAdded() {
        return this.dateAdded;
    }

    public long getAgeSeconds() {
        return Math.max(0L, System.currentTimeMillis() / 1000L - this.dateAdded);
    }

    public boolean isVideo() {
        return this.video;
    }

    @NonNull
    public PBMediaState getState() {
        return this.state;
    }

    @NonNull
    public String getErrorMessage() {
        return this.errorMessage != null ? this.errorMessage : "";
    }

    public void setState(@NonNull final PBMediaState newState) {
        if (this.state != newState) {
            this.state = newState;
            statePrefs.edit().putString(getPreferenceKey(), newState.name()).apply();
            if (newState != PBMediaState.ERROR) {
                this.errorMessage = "";
                errorPrefs.edit().remove(getPreferenceKey()).apply();
            }
            Log.i(LOG_TAG, "Set state " + newState + " for " + this.displayName);
        }
    }

    public void setErrorMessage(@Nullable final String message) {
        final String safeMsg = message != null ? message.trim() : "";
        this.errorMessage = safeMsg;
        if (safeMsg.isEmpty()) {
            errorPrefs.edit().remove(getPreferenceKey()).apply();
        } else {
            errorPrefs.edit().putString(getPreferenceKey(), safeMsg).apply();
        }
    }

    @NonNull
    @Override
    public String toString() {
        return "PBMedia{" + id + ", " + displayName + ", " + state + "}";
    }
}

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

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fr.s13d.photobackup.Log;
import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.PBConstants;
import fr.s13d.photobackup.interfaces.PBMediaStoreInterface;
import fr.s13d.photobackup.util.PBPermissionHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;

/**
 * Thread-safe MediaStore repository supporting Android 5 through Android 15+:
 * - Uses standard cursor iteration instead of deprecated SQL GROUP BY injection (fixes API 30+ crash & Issue #78)
 * - Skips IS_PENDING media on API 29+
 * - Keeps an immutable list snapshot for UI safety and never purges saved states when permissions are missing.
 */
public class PBMediaStore {

    private static final String LOG_TAG = "PBMediaStore";
    private static final String DATE_ADDED_DESC = MediaStore.MediaColumns.DATE_ADDED + " DESC";

    private static final Uri IMAGES_URI = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private static final Uri VIDEOS_URI = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;

    private static final String[] MEDIA_PROJECTION = new String[]{
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
    };

    private static final String[] BUCKET_PROJECTION = new String[]{
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
    };

    public static final class BucketInfo {
        @NonNull
        public final String id;
        @NonNull
        public final String displayName;
        public final int count;

        public BucketInfo(@NonNull final String id, @NonNull final String displayName, final int count) {
            this.id = id;
            this.displayName = displayName;
            this.count = count;
        }
    }

    public static final class MediaCounts {
        public final int saved;
        public final int waiting;
        public final int error;
        public final long savedBytes;

        public MediaCounts(final int saved, final int waiting, final int error, final long savedBytes) {
            this.saved = saved;
            this.waiting = waiting;
            this.error = error;
            this.savedBytes = Math.max(0L, savedBytes);
        }

        public int total() {
            return saved + waiting + error;
        }
    }

    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<PBMediaStoreInterface> listeners = new CopyOnWriteArraySet<>();
    private volatile List<PBMedia> mediaSnapshot = Collections.emptyList();

    public PBMediaStore(@NonNull final Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void addInterface(@NonNull final PBMediaStoreInterface listener) {
        listeners.add(listener);
    }

    public void removeInterface(@NonNull final PBMediaStoreInterface listener) {
        listeners.remove(listener);
    }

    @NonNull
    public List<PBMedia> getMediaList() {
        return mediaSnapshot;
    }

    @Nullable
    public PBMedia findById(final long mediaId) {
        for (final PBMedia m : mediaSnapshot) {
            if (m.getId() == mediaId) {
                return m;
            }
        }
        return null;
    }

    @NonNull
    public MediaCounts getCounts() {
        int saved = 0;
        int waiting = 0;
        int error = 0;
        long savedBytes = 0L;
        for (final PBMedia m : mediaSnapshot) {
            switch (m.getState()) {
                case SYNCED:
                    saved++;
                    savedBytes += Math.max(0L, m.getSizeBytes());
                    break;
                case ERROR:
                    error++;
                    break;
                case WAITING:
                default:
                    waiting++;
                    break;
            }
        }
        return new MediaCounts(saved, waiting, error, savedBytes);
    }

    /**
     * Resets all local sync state and error records back to WAITING without deleting any device files.
     */
    public void resetAllSyncStates() {
        final SharedPreferences statePrefs = appContext.getSharedPreferences(
                PBApplication.PB_MEDIAS_SHARED_PREFS, Context.MODE_PRIVATE);
        final SharedPreferences errorPrefs = appContext.getSharedPreferences(
                PBApplication.PB_MEDIA_ERRORS_SHARED_PREFS, Context.MODE_PRIVATE);
        statePrefs.edit().clear().apply();
        errorPrefs.edit().clear().apply();
        for (final PBMedia m : mediaSnapshot) {
            m.setState(PBMedia.PBMediaState.WAITING);
            m.setErrorMessage("");
        }
        notifyListenersOnMain();
    }

    /**
     * Asynchronously rescans device media matching selected folders and video toggle.
     */
    public void sync() {
        executor.execute(this::syncInternal);
    }

    private void syncInternal() {
        final SharedPreferences defaultPrefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        final boolean backupVideos = defaultPrefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);

        if (!PBPermissionHelper.hasAnyMediaAccess(appContext, false)) {
            Log.d(LOG_TAG, "Skipping media sync: no media permission yet");
            mediaSnapshot = Collections.emptyList();
            notifyListenersOnMain();
            return;
        }

        final Set<String> selectedBuckets = getSelectedBuckets(defaultPrefs);
        final List<PBMedia> scanned = new ArrayList<>();
        final Set<String> seenIds = new HashSet<>();
        boolean querySucceeded = false;

        if (queryIntoList(IMAGES_URI, false, selectedBuckets, scanned, seenIds)) {
            querySucceeded = true;
        }
        if (backupVideos && PBPermissionHelper.hasAnyMediaAccess(appContext, true)) {
            if (queryIntoList(VIDEOS_URI, true, selectedBuckets, scanned, seenIds)) {
                querySucceeded = true;
            }
        }

        Collections.sort(scanned, (a, b) -> Long.compare(b.getDateAdded(), a.getDateAdded()));
        mediaSnapshot = Collections.unmodifiableList(scanned);

        // Only prune orphaned preference entries when scanning ALL folders succeeded cleanly;
        // never delete saved history when permission is denied or user temporarily filters folders!
        if (querySucceeded && selectedBuckets.isEmpty()) {
            pruneDeletedMediaPrefs(seenIds);
        }

        notifyListenersOnMain();
    }

    private boolean queryIntoList(@NonNull final Uri uri,
                                  final boolean isVideo,
                                  @NonNull final Set<String> selectedBuckets,
                                  @NonNull final List<PBMedia> target,
                                  @NonNull final Set<String> seenIds) {
        final ContentResolver cr = appContext.getContentResolver();
        final QuerySelection selection = buildSelection(selectedBuckets);
        Cursor cursor = null;
        try {
            cursor = cr.query(uri, MEDIA_PROJECTION, selection.where, selection.args, DATE_ADDED_DESC);
            if (cursor == null) {
                return false;
            }
            while (cursor.moveToNext()) {
                final PBMedia media = new PBMedia(appContext, cursor, isVideo);
                target.add(media);
                seenIds.add(media.getPreferenceKey());
            }
            return true;
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w(LOG_TAG, e);
            return false;
        } finally {
            closeCursor(cursor);
        }
    }

    private void pruneDeletedMediaPrefs(@NonNull final Set<String> activeKeys) {
        final SharedPreferences statePrefs = appContext.getSharedPreferences(
                PBApplication.PB_MEDIAS_SHARED_PREFS, Context.MODE_PRIVATE);
        final SharedPreferences errorPrefs = appContext.getSharedPreferences(
                PBApplication.PB_MEDIA_ERRORS_SHARED_PREFS, Context.MODE_PRIVATE);
        final Map<String, ?> existing = statePrefs.getAll();
        if (existing.isEmpty()) {
            return;
        }
        final SharedPreferences.Editor stateEditor = statePrefs.edit();
        final SharedPreferences.Editor errorEditor = errorPrefs.edit();
        boolean changed = false;
        for (final String key : existing.keySet()) {
            if (!activeKeys.contains(key)) {
                stateEditor.remove(key);
                errorEditor.remove(key);
                changed = true;
            }
        }
        if (changed) {
            stateEditor.apply();
            errorEditor.apply();
        }
    }

    /**
     * Queries a specific changed media URI (Android 10+ ContentObserver) or falls back
     * to the newest non-pending item in the given collection (images or videos).
     */
    @Nullable
    public PBMedia resolveLatestChangedMedia(@Nullable final Uri changedUri, final boolean isVideo) {
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        final Set<String> selectedBuckets = getSelectedBuckets(prefs);
        final ContentResolver cr = appContext.getContentResolver();

        PBMedia found = null;
        if (changedUri != null && hasNumericLastSegment(changedUri)) {
            found = querySingleUri(cr, changedUri, isVideo);
        }
        if (found == null) {
            final Uri collection = isVideo ? VIDEOS_URI : IMAGES_URI;
            found = queryNewestInCollection(cr, collection, isVideo);
        }
        if (found == null) {
            return null;
        }
        if (!selectedBuckets.isEmpty() && !selectedBuckets.contains(found.getBucketId())) {
            Log.d(LOG_TAG, "Skipping media outside selected buckets: " + found.getBucketName());
            return null;
        }

        upsertIntoSnapshot(found);
        return found;
    }

    @Nullable
    private PBMedia querySingleUri(@NonNull final ContentResolver cr,
                                   @NonNull final Uri itemUri,
                                   final boolean isVideo) {
        final String where = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? MediaStore.MediaColumns.IS_PENDING + " = 0"
                : null;
        Cursor cursor = null;
        try {
            cursor = cr.query(itemUri, MEDIA_PROJECTION, where, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                return new PBMedia(appContext, cursor, isVideo);
            }
        } catch (Exception e) {
            Log.w(LOG_TAG, e);
        } finally {
            closeCursor(cursor);
        }
        return null;
    }

    @Nullable
    private PBMedia queryNewestInCollection(@NonNull final ContentResolver cr,
                                            @NonNull final Uri collectionUri,
                                            final boolean isVideo) {
        final String where = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? MediaStore.MediaColumns.IS_PENDING + " = 0"
                : null;
        Cursor cursor = null;
        try {
            cursor = cr.query(collectionUri, MEDIA_PROJECTION, where, null, DATE_ADDED_DESC);
            if (cursor != null && cursor.moveToFirst()) {
                return new PBMedia(appContext, cursor, isVideo);
            }
        } catch (Exception e) {
            Log.w(LOG_TAG, e);
        } finally {
            closeCursor(cursor);
        }
        return null;
    }

    private void upsertIntoSnapshot(@NonNull final PBMedia fresh) {
        final List<PBMedia> current = mediaSnapshot;
        final List<PBMedia> updated = new ArrayList<>(current.size() + 1);
        updated.add(fresh);
        for (final PBMedia existing : current) {
            if (existing.getId() != fresh.getId()) {
                updated.add(existing);
            }
        }
        mediaSnapshot = Collections.unmodifiableList(updated);
        notifyListenersOnMain();
    }

    /**
     * Safely scans all image (and optionally video) folders without SQL GROUP BY injection.
     * Fixes API 30+ IllegalArgumentException crash and upstream Issue #78.
     */
    @NonNull
    public List<BucketInfo> loadBucketList() {
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(appContext);
        final boolean backupVideos = prefs.getBoolean(PBConstants.PREF_MEDIA_BACKUP_VIDEO, false);

        final Map<String, String> idToName = new HashMap<>();
        final Map<String, Integer> idToCount = new HashMap<>();

        if (PBPermissionHelper.hasAnyMediaAccess(appContext, false)) {
            accumulateBuckets(IMAGES_URI, idToName, idToCount);
        }
        if (backupVideos && PBPermissionHelper.hasAnyMediaAccess(appContext, true)) {
            accumulateBuckets(VIDEOS_URI, idToName, idToCount);
        }

        final List<BucketInfo> result = new ArrayList<>(idToCount.size());
        for (final Map.Entry<String, Integer> entry : idToCount.entrySet()) {
            final String id = entry.getKey();
            final String name = idToName.get(id);
            result.add(new BucketInfo(id, (name != null && !name.isEmpty()) ? name : id, entry.getValue()));
        }
        Collections.sort(result, new Comparator<BucketInfo>() {
            @Override
            public int compare(final BucketInfo a, final BucketInfo b) {
                final int cmp = Integer.compare(b.count, a.count);
                return cmp != 0 ? cmp : a.displayName.compareToIgnoreCase(b.displayName);
            }
        });
        return result;
    }

    private void accumulateBuckets(@NonNull final Uri collectionUri,
                                   @NonNull final Map<String, String> idToName,
                                   @NonNull final Map<String, Integer> idToCount) {
        final ContentResolver cr = appContext.getContentResolver();
        final String where = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? MediaStore.MediaColumns.IS_PENDING + " = 0"
                : null;
        Cursor cursor = null;
        try {
            cursor = cr.query(collectionUri, BUCKET_PROJECTION, where, null, null);
            if (cursor == null) {
                return;
            }
            final int idIdx = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID);
            final int nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME);
            if (idIdx < 0) {
                return;
            }
            while (cursor.moveToNext()) {
                final String bucketId = cursor.getString(idIdx);
                if (bucketId == null || bucketId.isEmpty()) {
                    continue;
                }
                final String bucketName = (nameIdx >= 0) ? cursor.getString(nameIdx) : null;
                if (!idToName.containsKey(bucketId) && bucketName != null && !bucketName.trim().isEmpty()) {
                    idToName.put(bucketId, bucketName.trim());
                }
                final Integer prev = idToCount.get(bucketId);
                idToCount.put(bucketId, (prev == null ? 0 : prev) + 1);
            }
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w(LOG_TAG, e);
        } finally {
            closeCursor(cursor);
        }
    }

    @NonNull
    private static Set<String> getSelectedBuckets(@NonNull final SharedPreferences prefs) {
        final Set<String> raw = prefs.getStringSet(PBConstants.PREF_PICTURE_FOLDER_LIST, null);
        if (raw == null || raw.isEmpty()) {
            return Collections.emptySet();
        }
        final Set<String> copy = new HashSet<>();
        for (final String s : raw) {
            if (s != null && !s.trim().isEmpty()) {
                copy.add(s.trim());
            }
        }
        return copy;
    }

    private static final class QuerySelection {
        @Nullable
        final String where;
        @Nullable
        final String[] args;

        QuerySelection(@Nullable final String where, @Nullable final String[] args) {
            this.where = where;
            this.args = args;
        }
    }

    @NonNull
    private static QuerySelection buildSelection(@NonNull final Set<String> selectedBuckets) {
        final List<String> clauses = new ArrayList<>();
        final List<String> args = new ArrayList<>();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            clauses.add(MediaStore.MediaColumns.IS_PENDING + " = 0");
        }
        if (!selectedBuckets.isEmpty()) {
            final StringBuilder placeholders = new StringBuilder();
            int i = 0;
            for (final String bucketId : selectedBuckets) {
                if (i > 0) {
                    placeholders.append(',');
                }
                placeholders.append('?');
                args.add(bucketId);
                i++;
            }
            clauses.add(MediaStore.Images.Media.BUCKET_ID + " IN (" + placeholders + ")");
        }

        if (clauses.isEmpty()) {
            return new QuerySelection(null, null);
        }
        final String where = TextUtils.join(" AND ", clauses);
        final String[] argArray = args.isEmpty() ? null : args.toArray(new String[0]);
        return new QuerySelection(where, argArray);
    }

    private static boolean hasNumericLastSegment(@NonNull final Uri uri) {
        final String last = uri.getLastPathSegment();
        if (last == null || last.isEmpty()) {
            return false;
        }
        for (int i = 0; i < last.length(); i++) {
            if (!Character.isDigit(last.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private void notifyListenersOnMain() {
        mainHandler.post(() -> {
            for (final PBMediaStoreInterface listener : listeners) {
                listener.onSyncMediaStoreTaskPostExecute();
            }
        });
    }

    private static void closeCursor(@Nullable final Cursor cursor) {
        if (cursor != null && !cursor.isClosed()) {
            cursor.close();
        }
    }
}

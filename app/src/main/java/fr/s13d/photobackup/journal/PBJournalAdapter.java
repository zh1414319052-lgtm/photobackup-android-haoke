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

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.util.LruCache;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.checkbox.MaterialCheckBox;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fr.s13d.photobackup.R;
import fr.s13d.photobackup.media.PBMedia;

/**
 * RecyclerView adapter supporting LruCache async thumbnails, long-press multi-selection
 * and clean state badges.
 */
public class PBJournalAdapter extends RecyclerView.Adapter<PBJournalAdapter.ViewHolder> {

    public interface OnMediaInteractionListener {
        void onMediaClick(@NonNull PBMedia media);
        void onSelectionChanged(boolean selectionMode, int selectedCount);
    }

    private final Context context;
    private final ContentResolver resolver;
    private final OnMediaInteractionListener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService thumbExecutor = Executors.newFixedThreadPool(2);
    private final LruCache<Long, Bitmap> thumbCache;
    private final List<PBMedia> items = new ArrayList<>();
    private final Set<Long> selectedIds = new HashSet<>();
    private boolean selectionMode = false;

    public PBJournalAdapter(@NonNull final Context context,
                            @NonNull final OnMediaInteractionListener listener) {
        this.context = context;
        this.resolver = context.getContentResolver();
        this.listener = listener;
        setHasStableIds(true);

        final int maxMemoryKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        final int cacheSizeKb = Math.max(2048, Math.min(12288, maxMemoryKb / 12));
        this.thumbCache = new LruCache<Long, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(final Long key, final Bitmap bitmap) {
                return bitmap.getByteCount() / 1024;
            }
        };
    }

    public void submitList(@NonNull final List<PBMedia> newItems) {
        items.clear();
        items.addAll(newItems);
        if (selectionMode) {
            final Set<Long> visibleIds = new HashSet<>();
            for (final PBMedia m : newItems) {
                visibleIds.add(m.getId());
            }
            selectedIds.retainAll(visibleIds);
            if (selectedIds.isEmpty()) {
                selectionMode = false;
            }
            listener.onSelectionChanged(selectionMode, selectedIds.size());
        }
        notifyDataSetChanged();
    }

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public void selectAllVisible() {
        if (items.isEmpty()) {
            return;
        }
        selectionMode = true;
        selectedIds.clear();
        for (final PBMedia m : items) {
            selectedIds.add(m.getId());
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(true, selectedIds.size());
    }

    public void clearSelection() {
        selectionMode = false;
        selectedIds.clear();
        notifyDataSetChanged();
        listener.onSelectionChanged(false, 0);
    }

    @NonNull
    public List<PBMedia> getSelectedItems() {
        final List<PBMedia> result = new ArrayList<>();
        for (final PBMedia m : items) {
            if (selectedIds.contains(m.getId())) {
                result.add(m);
            }
        }
        return result;
    }

    public void close() {
        thumbExecutor.shutdownNow();
        thumbCache.evictAll();
    }

    @Override
    public long getItemId(final int position) {
        return items.get(position).getId();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.list_row, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final ViewHolder holder, final int position) {
        final PBMedia media = items.get(position);
        holder.boundMediaId = media.getId();

        final boolean isSelected = selectionMode && selectedIds.contains(media.getId());
        holder.selectCheckBox.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.selectCheckBox.setChecked(isSelected);
        holder.rowCard.setAlpha(isSelected ? 0.92f : 1.0f);

        holder.filename.setText(media.getDisplayName());
        holder.videoBadge.setVisibility(media.isVideo() ? View.VISIBLE : View.GONE);

        final String sizeStr = media.getSizeBytes() > 0
                ? Formatter.formatShortFileSize(context, media.getSizeBytes())
                : "";
        final String folder = media.getBucketName();
        if (!folder.isEmpty() && !sizeStr.isEmpty()) {
            holder.metaText.setText(folder + " · " + sizeStr);
        } else if (!folder.isEmpty()) {
            holder.metaText.setText(folder);
        } else {
            holder.metaText.setText(sizeStr);
        }

        bindState(holder, media);
        bindThumbnail(holder, media);

        holder.itemView.setOnClickListener(v -> {
            if (selectionMode) {
                toggleSelection(media.getId());
            } else {
                listener.onMediaClick(media);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (!selectionMode) {
                selectionMode = true;
                selectedIds.clear();
                selectedIds.add(media.getId());
                notifyDataSetChanged();
                listener.onSelectionChanged(true, selectedIds.size());
            } else {
                toggleSelection(media.getId());
            }
            return true;
        });
    }

    private void toggleSelection(final long id) {
        if (selectedIds.contains(id)) {
            selectedIds.remove(id);
            if (selectedIds.isEmpty()) {
                selectionMode = false;
            }
        } else {
            selectedIds.add(id);
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(selectionMode, selectedIds.size());
    }

    private void bindState(@NonNull final ViewHolder holder, @NonNull final PBMedia media) {
        final int textColorRes;
        final int bgColorRes;
        final int labelRes;

        switch (media.getState()) {
            case SYNCED:
                textColorRes = R.color.pb_status_saved;
                bgColorRes = R.color.pb_status_saved_bg;
                labelRes = R.string.journal_backedup;
                holder.errorHint.setVisibility(View.GONE);
                break;
            case ERROR:
                textColorRes = R.color.pb_status_error;
                bgColorRes = R.color.pb_status_error_bg;
                labelRes = R.string.journal_error;
                final String err = media.getErrorMessage();
                if (!err.isEmpty()) {
                    holder.errorHint.setText(err);
                    holder.errorHint.setVisibility(View.VISIBLE);
                } else {
                    holder.errorHint.setVisibility(View.GONE);
                }
                break;
            case WAITING:
            default:
                textColorRes = R.color.pb_status_waiting;
                bgColorRes = R.color.pb_status_waiting_bg;
                labelRes = R.string.journal_waiting;
                holder.errorHint.setVisibility(View.GONE);
                break;
        }

        holder.stateBadge.setText(labelRes);
        holder.stateBadge.setTextColor(ContextCompat.getColor(context, textColorRes));
        if (holder.stateBadge.getBackground() != null) {
            DrawableCompat.setTint(
                    holder.stateBadge.getBackground().mutate(),
                    ContextCompat.getColor(context, bgColorRes)
            );
        }
    }

    private void bindThumbnail(@NonNull final ViewHolder holder, @NonNull final PBMedia media) {
        final Bitmap cached = thumbCache.get(media.getId());
        if (cached != null) {
            holder.thumbnail.setImageBitmap(cached);
            return;
        }

        holder.thumbnail.setImageResource(R.drawable.ic_pb_photo);
        final long requestedId = media.getId();

        thumbExecutor.execute(() -> {
            final Bitmap decoded = decodeThumbnail(media);
            if (decoded != null) {
                thumbCache.put(requestedId, decoded);
            }
            mainHandler.post(() -> {
                if (holder.boundMediaId == requestedId && decoded != null) {
                    holder.thumbnail.setImageBitmap(decoded);
                }
            });
        });
    }

    private Bitmap decodeThumbnail(@NonNull final PBMedia media) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return resolver.loadThumbnail(media.getContentUri(), new Size(144, 144), null);
            }
            @SuppressWarnings("deprecation")
            final Bitmap legacy = media.isVideo()
                    ? MediaStore.Video.Thumbnails.getThumbnail(
                    resolver, media.getId(), MediaStore.Video.Thumbnails.MICRO_KIND, null)
                    : MediaStore.Images.Thumbnails.getThumbnail(
                    resolver, media.getId(), MediaStore.Images.Thumbnails.MICRO_KIND, null);
            return legacy;
        } catch (Exception ignored) {
            return null;
        }
    }

    static final class ViewHolder extends RecyclerView.ViewHolder {
        final LinearLayout rowCard;
        final MaterialCheckBox selectCheckBox;
        final ImageView thumbnail;
        final TextView videoBadge;
        final TextView filename;
        final TextView metaText;
        final TextView errorHint;
        final TextView stateBadge;
        long boundMediaId = -1L;

        ViewHolder(@NonNull final View itemView) {
            super(itemView);
            rowCard = itemView.findViewById(R.id.rowCard);
            selectCheckBox = itemView.findViewById(R.id.selectCheckBox);
            thumbnail = itemView.findViewById(R.id.thumbnail);
            videoBadge = itemView.findViewById(R.id.videoBadge);
            filename = itemView.findViewById(R.id.filename);
            metaText = itemView.findViewById(R.id.metaText);
            errorHint = itemView.findViewById(R.id.errorHint);
            stateBadge = itemView.findViewById(R.id.stateBadge);
        }
    }
}

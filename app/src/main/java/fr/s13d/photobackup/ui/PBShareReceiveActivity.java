package fr.s13d.photobackup.ui;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.databinding.ActivityShareReceiveBinding;
import fr.s13d.photobackup.transport.PBPhotoBackupTransport;
import fr.s13d.photobackup.transport.PBUploadProgress;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import fr.s13d.photobackup.util.PBTactileMotion;

/**
 * Handles Android system Share Sheet (ACTION_SEND / ACTION_SEND_MULTIPLE) for photos and videos,
 * uploading directly to the active backend (PhotoBackup, WebDAV or SMB) with live progress.
 */
public class PBShareReceiveActivity extends PBBaseActivity {

    private ActivityShareReceiveBinding binding;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityShareReceiveBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setFinishOnTouchOutside(false);

        binding.btnShareClose.setOnClickListener(v -> finish());
        PBTactileMotion.attachPressFeedback(binding.btnShareClose);

        if (!PBPreferenceMigrator.isServerConfigured(PBPreferenceMigrator.getDefaultPrefs(this))) {
            Toast.makeText(this, R.string.toast_server_not_ready, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, PBServerConfigActivity.class));
            finish();
            return;
        }

        final List<Uri> uris = extractSharedUris(getIntent());
        if (uris.isEmpty()) {
            binding.shareStatusText.setText(R.string.share_no_media);
            binding.shareProgressBar.setProgress(0);
            binding.btnShareClose.setEnabled(true);
            return;
        }

        binding.btnShareClose.setEnabled(false);
        startBatchUpload(uris);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    @NonNull
    private List<Uri> extractSharedUris(@Nullable final Intent intent) {
        final List<Uri> result = new ArrayList<>();
        if (intent == null) {
            return result;
        }
        final String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            final Uri single = getParcelableExtraUri(intent, Intent.EXTRA_STREAM);
            if (single != null) {
                result.add(single);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            final ArrayList<Uri> list = getParcelableArrayListExtraUri(intent, Intent.EXTRA_STREAM);
            if (list != null) {
                for (final Uri u : list) {
                    if (u != null) {
                        result.add(u);
                    }
                }
            }
        }
        return result;
    }

    @Nullable
    @SuppressWarnings("deprecation")
    private static Uri getParcelableExtraUri(@NonNull final Intent intent, @NonNull final String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(key, Uri.class);
        }
        return intent.getParcelableExtra(key);
    }

    @Nullable
    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> getParcelableArrayListExtraUri(@NonNull final Intent intent, @NonNull final String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableArrayListExtra(key, Uri.class);
        }
        return intent.getParcelableArrayListExtra(key);
    }

    private void startBatchUpload(@NonNull final List<Uri> uris) {
        final int totalCount = uris.size();
        executor.execute(() -> {
            int okCount = 0;
            int failCount = 0;
            String lastError = "";

            for (int i = 0; i < totalCount; i++) {
                final int index = i + 1;
                final Uri uri = uris.get(i);
                final FileMeta meta = queryMeta(uri, index);

                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        binding.shareStatusText.setText(
                                getString(R.string.share_uploading_status, index, totalCount, meta.name));
                        binding.shareProgressBar.setIndeterminate(meta.size <= 0);
                        binding.shareProgressBar.setProgress(0);
                    }
                });

                final PBPhotoBackupTransport.Result res = PBApplication.getMediaSender().uploadAdHocUri(
                        uri, meta.name, meta.mimeType, meta.size,
                        (written, total, bps) -> runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                final int pct = total > 0 ? (int) Math.min(100L, (written * 100L) / total) : 0;
                                binding.shareProgressBar.setIndeterminate(false);
                                PBTactileMotion.setProgressSmooth(binding.shareProgressBar, pct);
                                binding.shareSpeedText.setText(pct + "% · " + PBUploadProgress.formatSpeed(bps));
                            }
                        })
                );

                if (res.success) {
                    okCount++;
                } else {
                    failCount++;
                    lastError = res.message;
                }
            }

            final int finalOk = okCount;
            final int finalFail = failCount;
            final String finalErr = lastError;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                binding.shareProgressBar.setIndeterminate(false);
                binding.shareProgressBar.setProgress(100);
                binding.shareSpeedText.setText("");
                binding.btnShareClose.setEnabled(true);
                if (finalFail == 0) {
                    binding.shareStatusText.setText(getString(R.string.share_finished_success, finalOk));
                } else {
                    binding.shareStatusText.setText(getString(
                            R.string.share_finished_partial, finalOk, finalFail, finalErr));
                }
            });
        });
    }

    private static final class FileMeta {
        final String name;
        final String mimeType;
        final long size;

        FileMeta(final String name, final String mimeType, final long size) {
            this.name = name;
            this.mimeType = mimeType;
            this.size = size;
        }
    }

    @NonNull
    private FileMeta queryMeta(@NonNull final Uri uri, final int index) {
        String mime = getContentResolver().getType(uri);
        if (mime == null || mime.trim().isEmpty()) {
            mime = "image/jpeg";
        }
        String name = null;
        long size = -1L;
        try (Cursor c = getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                final int nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                final int sizeIdx = c.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                    name = c.getString(nameIdx);
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    size = c.getLong(sizeIdx);
                }
            }
        } catch (Exception ignored) {
        }
        if (name == null || name.trim().isEmpty()) {
            final String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            name = "shared_" + System.currentTimeMillis() + "_" + index + "." + (ext != null ? ext : "jpg");
        }
        return new FileMeta(name, mime, size);
    }
}

package fr.s13d.photobackup.transport;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Snapshot of active file transfer progress and real-time throughput.
 */
public final class PBUploadProgress {

    public interface Listener {
        void onBytesProgress(long bytesWritten, long totalBytes, long bytesPerSecond);
    }

    public final boolean active;
    @Nullable
    public final String fileName;
    public final long bytesSent;
    public final long totalBytes;
    public final int percent;
    public final long bytesPerSecond;
    public final int remainingCount;

    public PBUploadProgress(final boolean active,
                            @Nullable final String fileName,
                            final long bytesSent,
                            final long totalBytes,
                            final long bytesPerSecond,
                            final int remainingCount) {
        this.active = active;
        this.fileName = fileName;
        this.bytesSent = Math.max(0L, bytesSent);
        this.totalBytes = Math.max(0L, totalBytes);
        this.percent = (totalBytes > 0L)
                ? (int) Math.min(100L, Math.max(0L, (bytesSent * 100L) / totalBytes))
                : 0;
        this.bytesPerSecond = Math.max(0L, bytesPerSecond);
        this.remainingCount = Math.max(0, remainingCount);
    }

    @NonNull
    public static PBUploadProgress idle() {
        return new PBUploadProgress(false, null, 0L, 0L, 0L, 0);
    }

    @NonNull
    public static String formatSpeed(final long bytesPerSec) {
        if (bytesPerSec <= 0L) {
            return "0 KB/s";
        }
        if (bytesPerSec >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB/s", Math.max(1.0, bytesPerSec / 1024.0));
    }
}

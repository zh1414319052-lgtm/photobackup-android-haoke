package fr.s13d.photobackup.transport;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;

import okhttp3.MediaType;
import okhttp3.RequestBody;
import okio.BufferedSink;

/**
 * Low-memory streaming OkHttp RequestBody reading directly from a ContentResolver Uri
 * while reporting throttled real-time byte progress and throughput.
 */
public final class PBStreamingRequestBody extends RequestBody {

    private static final int BUFFER_SIZE = 32 * 1024;
    private static final long REPORT_INTERVAL_MS = 180L;

    private final ContentResolver resolver;
    private final Uri contentUri;
    private final MediaType mediaType;
    private final long contentLength;
    @Nullable
    private final PBUploadProgress.Listener progressListener;

    public PBStreamingRequestBody(@NonNull final ContentResolver resolver,
                                  @NonNull final Uri contentUri,
                                  @NonNull final MediaType mediaType,
                                  final long contentLength,
                                  @Nullable final PBUploadProgress.Listener progressListener) {
        this.resolver = resolver;
        this.contentUri = contentUri;
        this.mediaType = mediaType;
        this.contentLength = contentLength;
        this.progressListener = progressListener;
    }

    @Nullable
    @Override
    public MediaType contentType() {
        return mediaType;
    }

    @Override
    public long contentLength() {
        return contentLength >= 0L ? contentLength : -1L;
    }

    @Override
    public void writeTo(@NonNull final BufferedSink sink) throws IOException {
        try (InputStream is = resolver.openInputStream(contentUri)) {
            if (is == null) {
                throw new IOException("Unable to open stream for " + contentUri);
            }
            final byte[] buffer = new byte[BUFFER_SIZE];
            long totalWritten = 0L;
            final long startMs = SystemClock.elapsedRealtime();
            long lastReportMs = startMs;

            int read;
            while ((read = is.read(buffer)) != -1) {
                sink.write(buffer, 0, read);
                totalWritten += read;
                if (progressListener != null) {
                    final long now = SystemClock.elapsedRealtime();
                    if (now - lastReportMs >= REPORT_INTERVAL_MS || (contentLength > 0 && totalWritten >= contentLength)) {
                        final long elapsedMs = Math.max(1L, now - startMs);
                        final long bps = (totalWritten * 1000L) / elapsedMs;
                        progressListener.onBytesProgress(totalWritten, contentLength, bps);
                        lastReportMs = now;
                    }
                }
            }
            sink.flush();
        }
    }
}

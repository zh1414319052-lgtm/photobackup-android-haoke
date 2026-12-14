package fr.s13d.photobackup.transport;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileAllInformation;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import fr.s13d.photobackup.R;
import fr.s13d.photobackup.util.PBLocaleManager;

/**
 * SMB2/SMB3 LAN shared-folder transport (Windows, macOS, NAS Samba) built on SMBJ (Apache-2.0):
 * - Primary -> fallback host failover
 * - Automatic nested folder creation (including optional YYYY/MM folders)
 * - Fast identical-size deduplication skip
 * - 64 KB chunked streaming upload with live byte progress and throughput callback.
 */
public final class PBSmbTransport {

    private static final int CHUNK_SIZE = 64 * 1024;
    private static final long REPORT_INTERVAL_MS = 180L;

    private PBSmbTransport() {
    }

    @NonNull
    public static PBPhotoBackupTransport.Result testConnection(@NonNull final Context appContext,
                                                               @NonNull final PBServerProfile profile) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        if (profile.smbHost.isEmpty() || profile.smbShare.isEmpty()) {
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.toast_smb_required), null, false);
        }

        final boolean hasFallback = profile.hasFallback();
        final PBPhotoBackupTransport.Result primary = testSingleHost(localized, profile, profile.smbHost, hasFallback);
        if (primary.success || !hasFallback) {
            return primary;
        }
        final PBPhotoBackupTransport.Result fallback = testSingleHost(localized, profile, profile.smbFallbackHost, false);
        if (fallback.success) {
            return new PBPhotoBackupTransport.Result(
                    true, localized.getString(R.string.server_test_via_fallback), null, true);
        }
        return primary;
    }

    @NonNull
    private static PBPhotoBackupTransport.Result testSingleHost(@NonNull final Context localized,
                                                                @NonNull final PBServerProfile profile,
                                                                @NonNull final String host,
                                                                final boolean fastTimeout) {
        final SmbConfig config = SmbConfig.builder()
                .withTimeout(fastTimeout ? 10 : 30, TimeUnit.SECONDS)
                .withSoTimeout(fastTimeout ? 15 : 60, TimeUnit.SECONDS)
                .build();
        try (SMBClient client = new SMBClient(config);
             Connection connection = client.connect(host, profile.smbPort)) {
            final Session session = connection.authenticate(buildAuthContext(profile));
            try (DiskShare share = (DiskShare) session.connectShare(profile.smbShare)) {
                if (!profile.smbSubPath.isEmpty()) {
                    ensureDirectoryChain(share, profile.smbSubPath);
                } else {
                    share.list("");
                }
                return new PBPhotoBackupTransport.Result(
                        true, localized.getString(R.string.toast_configuration_ok), null, false);
            } finally {
                session.close();
            }
        } catch (Exception e) {
            final String err = (e.getLocalizedMessage() != null && !e.getLocalizedMessage().trim().isEmpty())
                    ? e.getLocalizedMessage() : e.getClass().getSimpleName();
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.toast_configuration_ko, err), null, false);
        }
    }

    @NonNull
    public static PBPhotoBackupTransport.Result uploadStream(@NonNull final Context appContext,
                                                             @NonNull final PBServerProfile profile,
                                                             @NonNull final Uri contentUri,
                                                             @NonNull final String fileName,
                                                             final long fileSize,
                                                             final long dateAddedSeconds,
                                                             @Nullable final PBUploadProgress.Listener progressListener) {
        final boolean hasFallback = profile.hasFallback();
        final PBPhotoBackupTransport.Result primary = uploadToSingleHost(
                appContext, profile, profile.smbHost, contentUri, fileName, fileSize,
                dateAddedSeconds, progressListener, hasFallback);
        if (primary.success || !hasFallback) {
            return primary;
        }
        final PBPhotoBackupTransport.Result fallback = uploadToSingleHost(
                appContext, profile, profile.smbFallbackHost, contentUri, fileName, fileSize,
                dateAddedSeconds, progressListener, false);
        return fallback.success
                ? new PBPhotoBackupTransport.Result(true, "", null, true)
                : fallback;
    }

    @NonNull
    private static PBPhotoBackupTransport.Result uploadToSingleHost(@NonNull final Context appContext,
                                                                    @NonNull final PBServerProfile profile,
                                                                    @NonNull final String host,
                                                                    @NonNull final Uri contentUri,
                                                                    @NonNull final String fileName,
                                                                    final long fileSize,
                                                                    final long dateAddedSeconds,
                                                                    @Nullable final PBUploadProgress.Listener progressListener,
                                                                    final boolean fastTimeout) {
        final SmbConfig config = SmbConfig.builder()
                .withTimeout(fastTimeout ? 10 : 30, TimeUnit.SECONDS)
                .withSoTimeout(60, TimeUnit.SECONDS)
                .build();
        try (SMBClient client = new SMBClient(config);
             Connection connection = client.connect(host, profile.smbPort)) {
            final Session session = connection.authenticate(buildAuthContext(profile));
            try (DiskShare share = (DiskShare) session.connectShare(profile.smbShare)) {
                final String dirRelPath = buildRemoteDirectory(profile, dateAddedSeconds);
                if (!dirRelPath.isEmpty()) {
                    ensureDirectoryChain(share, dirRelPath);
                }

                final String safeFileName = sanitizeSmbFileName(fileName);
                final String remoteFilePath = dirRelPath.isEmpty()
                        ? safeFileName
                        : (dirRelPath + "\\" + safeFileName);

                // Skip if remote file already exists with identical byte length
                if (fileSize > 0 && share.fileExists(remoteFilePath)) {
                    try {
                        final FileAllInformation info = share.getFileInformation(remoteFilePath);
                        if (info != null && info.getStandardInformation() != null
                                && info.getStandardInformation().getEndOfFile() == fileSize) {
                            return new PBPhotoBackupTransport.Result(true, "", null, false);
                        }
                    } catch (Exception ignored) {
                        // Continue and overwrite if metadata read fails
                    }
                }

                try (InputStream is = appContext.getContentResolver().openInputStream(contentUri)) {
                    if (is == null) {
                        throw new IOException("Unable to open stream for " + contentUri);
                    }
                    try (com.hierynomus.smbj.share.File remoteFile = share.openFile(
                            remoteFilePath,
                            EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.FILE_WRITE_DATA),
                            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                            SMB2ShareAccess.ALL,
                            SMB2CreateDisposition.FILE_OVERWRITE_IF,
                            null);
                         OutputStream os = remoteFile.getOutputStream()) {

                        final byte[] buffer = new byte[CHUNK_SIZE];
                        long totalWritten = 0L;
                        final long startMs = SystemClock.elapsedRealtime();
                        long lastReportMs = startMs;

                        int read;
                        while ((read = is.read(buffer)) != -1) {
                            os.write(buffer, 0, read);
                            totalWritten += read;
                            if (progressListener != null) {
                                final long now = SystemClock.elapsedRealtime();
                                if (now - lastReportMs >= REPORT_INTERVAL_MS
                                        || (fileSize > 0 && totalWritten >= fileSize)) {
                                    final long elapsedMs = Math.max(1L, now - startMs);
                                    final long bps = (totalWritten * 1000L) / elapsedMs;
                                    progressListener.onBytesProgress(totalWritten, fileSize, bps);
                                    lastReportMs = now;
                                }
                            }
                        }
                        os.flush();
                    }
                }
                return new PBPhotoBackupTransport.Result(true, "", null, false);
            } finally {
                session.close();
            }
        } catch (Exception e) {
            final String err = (e.getLocalizedMessage() != null && !e.getLocalizedMessage().trim().isEmpty())
                    ? e.getLocalizedMessage() : e.getClass().getSimpleName();
            return new PBPhotoBackupTransport.Result(false, err, null, false);
        }
    }

    @NonNull
    private static AuthenticationContext buildAuthContext(@NonNull final PBServerProfile profile) {
        if (profile.smbUser.isEmpty() && profile.smbPass.isEmpty()) {
            return AuthenticationContext.anonymous();
        }
        return new AuthenticationContext(
                profile.smbUser,
                profile.smbPass.toCharArray(),
                profile.smbDomain.isEmpty() ? null : profile.smbDomain
        );
    }

    @NonNull
    private static String buildRemoteDirectory(@NonNull final PBServerProfile profile, final long dateAddedSeconds) {
        final StringBuilder sb = new StringBuilder();
        if (!profile.smbSubPath.isEmpty()) {
            sb.append(profile.smbSubPath.replace('/', '\\'));
        }
        if (profile.organizeByDate) {
            final Date date = new Date(dateAddedSeconds > 0 ? dateAddedSeconds * 1000L : System.currentTimeMillis());
            final String ym = new SimpleDateFormat("yyyy\\MM", Locale.US).format(date);
            if (sb.length() > 0) {
                sb.append('\\');
            }
            sb.append(ym);
        }
        return sb.toString();
    }

    private static void ensureDirectoryChain(@NonNull final DiskShare share, @NonNull final String relPath) {
        final String[] parts = relPath.replace('/', '\\').split("\\\\");
        final StringBuilder current = new StringBuilder();
        for (final String rawPart : parts) {
            final String part = rawPart.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (current.length() > 0) {
                current.append('\\');
            }
            current.append(part);
            final String path = current.toString();
            if (!share.folderExists(path)) {
                share.mkdir(path);
            }
        }
    }

    @NonNull
    public static String sanitizeSmbFileName(@NonNull final String name) {
        return name.replaceAll("[<>:\"/\\\\|?*]", "_").trim();
    }
}

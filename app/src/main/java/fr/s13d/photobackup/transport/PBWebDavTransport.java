package fr.s13d.photobackup.transport;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Pure OkHttp WebDAV transport compatible with Synology, fnOS, QNAP, Nextcloud, Alist,
 * Rclone and Nginx/Caddy WebDAV servers:
 * - PROPFIND (Depth: 0) / OPTIONS connectivity test
 * - Automatic MKCOL for YYYY/MM subfolders when enabled
 * - HEAD duplicate check (skips identical size files cleanly)
 * - Streaming PUT upload with live byte progress and primary -> fallback URL failover.
 */
public final class PBWebDavTransport {

    private PBWebDavTransport() {
    }

    @NonNull
    public static PBPhotoBackupTransport.Result testConnection(@NonNull final Context appContext,
                                                               @NonNull final PBServerProfile profile) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        if (!PBPreferenceMigrator.isValidServerUrl(profile.primaryUrl)) {
            return new PBPhotoBackupTransport.Result(
                    false, localized.getString(R.string.toast_urisyntaxexception), null, false);
        }

        final boolean hasFallback = profile.hasFallback();
        final PBPhotoBackupTransport.Result primary = testSingleUrl(localized, profile, profile.primaryUrl, hasFallback);
        if (primary.success || !hasFallback) {
            return primary;
        }
        final PBPhotoBackupTransport.Result fallback = testSingleUrl(localized, profile, profile.fallbackUrl, false);
        if (fallback.success) {
            return new PBPhotoBackupTransport.Result(
                    true, localized.getString(R.string.server_test_via_fallback), null, true);
        }
        return primary;
    }

    @NonNull
    private static PBPhotoBackupTransport.Result testSingleUrl(@NonNull final Context localized,
                                                               @NonNull final PBServerProfile profile,
                                                               @NonNull final String baseUrl,
                                                               final boolean fastConnect) {
        final OkHttpClient client = PBHttpClientFactory.getClient(profile.trustSelfSigned, fastConnect);
        final String authHeader = buildAuthHeader(profile);
        final String dirUrl = baseUrl + "/";
        try {
            final Request.Builder propBuilder = new Request.Builder()
                    .url(dirUrl)
                    .header("User-Agent", PBApplication.PB_USER_AGENT)
                    .header("Depth", "0")
                    .method("PROPFIND", RequestBody.create(new byte[0], null));
            if (authHeader != null) {
                propBuilder.header("Authorization", authHeader);
            }
            try (Response resp = client.newCall(propBuilder.build()).execute()) {
                final int code = resp.code();
                if (code == 207 || code == 200 || code == 204) {
                    return new PBPhotoBackupTransport.Result(
                            true, localized.getString(R.string.toast_configuration_ok), null, false);
                }
                if (code == 405) {
                    // Some minimalist WebDAV endpoints reject empty PROPFIND; retry OPTIONS
                    final Request.Builder optBuilder = new Request.Builder()
                            .url(dirUrl)
                            .header("User-Agent", PBApplication.PB_USER_AGENT)
                            .method("OPTIONS", null);
                    if (authHeader != null) {
                        optBuilder.header("Authorization", authHeader);
                    }
                    try (Response optResp = client.newCall(optBuilder.build()).execute()) {
                        if (optResp.isSuccessful() || optResp.code() == 207) {
                            return new PBPhotoBackupTransport.Result(
                                    true, localized.getString(R.string.toast_configuration_ok), null, false);
                        }
                    }
                }
                final String err = localized.getString(
                        R.string.error_http_status, code, resp.message() != null ? resp.message() : "").trim();
                return new PBPhotoBackupTransport.Result(
                        false, localized.getString(R.string.toast_configuration_ko, err), null, false);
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
                                                             @NonNull final String mimeType,
                                                             final long fileSize,
                                                             final long dateAddedSeconds,
                                                             @Nullable final PBUploadProgress.Listener progressListener) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        final boolean hasFallback = profile.hasFallback();
        final PBPhotoBackupTransport.Result primary = uploadToBaseUrl(
                appContext, localized, profile, profile.primaryUrl,
                contentUri, fileName, mimeType, fileSize, dateAddedSeconds, progressListener, hasFallback);
        if (primary.success || !hasFallback) {
            return primary;
        }
        final PBPhotoBackupTransport.Result fallback = uploadToBaseUrl(
                appContext, localized, profile, profile.fallbackUrl,
                contentUri, fileName, mimeType, fileSize, dateAddedSeconds, progressListener, false);
        return fallback.success
                ? new PBPhotoBackupTransport.Result(true, "", null, true)
                : fallback;
    }

    @NonNull
    private static PBPhotoBackupTransport.Result uploadToBaseUrl(@NonNull final Context appContext,
                                                                 @NonNull final Context localized,
                                                                 @NonNull final PBServerProfile profile,
                                                                 @NonNull final String baseUrl,
                                                                 @NonNull final Uri contentUri,
                                                                 @NonNull final String fileName,
                                                                 @NonNull final String mimeType,
                                                                 final long fileSize,
                                                                 final long dateAddedSeconds,
                                                                 @Nullable final PBUploadProgress.Listener progressListener,
                                                                 final boolean fastConnect) {
        final OkHttpClient client = PBHttpClientFactory.getClient(profile.trustSelfSigned, fastConnect);
        final String authHeader = buildAuthHeader(profile);

        try {
            String targetDirUrl = baseUrl;
            if (profile.organizeByDate) {
                final Date date = new Date(dateAddedSeconds > 0 ? dateAddedSeconds * 1000L : System.currentTimeMillis());
                final String year = new SimpleDateFormat("yyyy", Locale.US).format(date);
                final String month = new SimpleDateFormat("MM", Locale.US).format(date);
                final String yearUrl = targetDirUrl + "/" + year;
                ensureCollection(client, yearUrl, authHeader);
                targetDirUrl = yearUrl + "/" + month;
                ensureCollection(client, targetDirUrl, authHeader);
            }

            final String fileUrl = targetDirUrl + "/" + encodePathSegment(fileName);

            // Fast deduplication: skip upload when remote file already exists with identical byte length
            if (fileSize > 0 && remoteMatchesSize(client, fileUrl, authHeader, fileSize)) {
                return new PBPhotoBackupTransport.Result(true, "", null, false);
            }

            final MediaType parsed = MediaType.parse(mimeType);
            final MediaType mediaType = parsed != null ? parsed : MediaType.parse("application/octet-stream");
            final RequestBody body = new PBStreamingRequestBody(
                    appContext.getContentResolver(), contentUri, mediaType, fileSize, progressListener);

            final Request.Builder putBuilder = new Request.Builder()
                    .url(fileUrl)
                    .header("User-Agent", PBApplication.PB_USER_AGENT)
                    .put(body);
            if (authHeader != null) {
                putBuilder.header("Authorization", authHeader);
            }

            try (Response response = client.newCall(putBuilder.build()).execute()) {
                final int code = response.code();
                if (code == 200 || code == 201 || code == 204 || code == 409) {
                    return new PBPhotoBackupTransport.Result(true, "", null, false);
                }
                final String msg = localized.getString(
                        R.string.error_http_status, code, response.message() != null ? response.message() : "").trim();
                return new PBPhotoBackupTransport.Result(false, msg, null, false);
            }
        } catch (IOException | RuntimeException e) {
            final String err = (e.getLocalizedMessage() != null && !e.getLocalizedMessage().trim().isEmpty())
                    ? e.getLocalizedMessage() : e.getClass().getSimpleName();
            return new PBPhotoBackupTransport.Result(false, err, null, false);
        }
    }

    private static void ensureCollection(@NonNull final OkHttpClient client,
                                         @NonNull final String dirUrl,
                                         @Nullable final String authHeader) throws IOException {
        final Request.Builder mkcol = new Request.Builder()
                .url(dirUrl + "/")
                .header("User-Agent", PBApplication.PB_USER_AGENT)
                .method("MKCOL", RequestBody.create(new byte[0], null));
        if (authHeader != null) {
            mkcol.header("Authorization", authHeader);
        }
        try (Response resp = client.newCall(mkcol.build()).execute()) {
            // 201 Created, 405 Already Exists, 301/302/200/204 are all acceptable
            final int code = resp.code();
            if (code == 401 || code == 403) {
                throw new IOException("HTTP " + code + " " + (resp.message() != null ? resp.message() : ""));
            }
        }
    }

    private static boolean remoteMatchesSize(@NonNull final OkHttpClient client,
                                             @NonNull final String fileUrl,
                                             @Nullable final String authHeader,
                                             final long expectedSize) {
        final Request.Builder head = new Request.Builder()
                .url(fileUrl)
                .header("User-Agent", PBApplication.PB_USER_AGENT)
                .head();
        if (authHeader != null) {
            head.header("Authorization", authHeader);
        }
        try (Response resp = client.newCall(head.build()).execute()) {
            if (resp.isSuccessful()) {
                final String lenStr = resp.header("Content-Length");
                if (lenStr != null) {
                    return Long.parseLong(lenStr.trim()) == expectedSize;
                }
            }
        } catch (Exception ignored) {
            // Proceed to PUT if HEAD is unsupported
        }
        return false;
    }

    @Nullable
    private static String buildAuthHeader(@NonNull final PBServerProfile profile) {
        if (!profile.webDavUser.isEmpty() || !profile.webDavPass.isEmpty()) {
            return Credentials.basic(profile.webDavUser, profile.webDavPass);
        }
        return null;
    }

    @NonNull
    public static String encodePathSegment(@NonNull final String segment) {
        try {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return segment;
        }
    }
}

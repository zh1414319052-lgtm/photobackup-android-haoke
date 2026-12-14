package fr.s13d.photobackup.transport;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;

import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import okhttp3.Credentials;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Native PhotoBackup protocol transport with automatic primary -> fallback URL failover,
 * controlled redirect tracking, HTTP Basic Auth and streaming progress reporting.
 */
public final class PBPhotoBackupTransport {

    private static final String PASS_PARAM = "password";
    private static final String UPFILE_PARAM = "upfile";
    private static final String FILESIZE_PARAM = "filesize";
    private static final String TEST_PATH = "/test";
    private static final int MAX_REDIRECTS = 5;

    public static final class Result {
        public final boolean success;
        @NonNull
        public final String message;
        @Nullable
        public final String redirectedBaseUrl;
        public final boolean usedFallback;

        public Result(final boolean success,
                      @NonNull final String message,
                      @Nullable final String redirectedBaseUrl,
                      final boolean usedFallback) {
            this.success = success;
            this.message = message;
            this.redirectedBaseUrl = redirectedBaseUrl;
            this.usedFallback = usedFallback;
        }
    }

    private PBPhotoBackupTransport() {
    }

    @NonNull
    public static Result testConnection(@NonNull final Context appContext,
                                        @NonNull final PBServerProfile profile) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        if (!PBPreferenceMigrator.isValidServerUrl(profile.primaryUrl)) {
            return new Result(false, localized.getString(R.string.toast_urisyntaxexception), null, false);
        }
        if (profile.photoBackupPassHash.isEmpty()) {
            return new Result(false, localized.getString(R.string.toast_serverpassempty), null, false);
        }

        final boolean hasFallback = profile.hasFallback();
        final Result primaryRes = testSingleEndpoint(localized, profile, profile.primaryUrl, hasFallback);
        if (primaryRes.success || !hasFallback) {
            return primaryRes;
        }
        final Result fallbackRes = testSingleEndpoint(localized, profile, profile.fallbackUrl, false);
        if (fallbackRes.success) {
            return new Result(true, localized.getString(R.string.server_test_via_fallback), null, true);
        }
        return primaryRes;
    }

    @NonNull
    private static Result testSingleEndpoint(@NonNull final Context localized,
                                             @NonNull final PBServerProfile profile,
                                             @NonNull final String baseUrl,
                                             final boolean fastConnect) {
        final String basicHeader = buildBasicHeader(profile);
        final RequestBody formBody = new FormBody.Builder()
                .add(PASS_PARAM, profile.photoBackupPassHash)
                .build();
        final OkHttpClient client = PBHttpClientFactory.getClient(profile.trustSelfSigned, fastConnect);

        String currentUrl = baseUrl + TEST_PATH;
        String redirectedBase = null;
        try {
            for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
                final Request request = buildPostRequest(currentUrl, formBody, basicHeader);
                try (Response response = client.newCall(request).execute()) {
                    if (response.isSuccessful()) {
                        return new Result(true, localized.getString(R.string.toast_configuration_ok), redirectedBase, false);
                    }
                    if (isRedirectCode(response.code())) {
                        final String resolved = resolveRedirectUrl(request.url(), response.header("Location"));
                        if (resolved == null) {
                            return new Result(false, localized.getString(R.string.toast_configuration_ko,
                                    localized.getString(R.string.error_invalid_redirect)), null, false);
                        }
                        currentUrl = resolved;
                        redirectedBase = stripTestSuffix(resolved);
                        continue;
                    }
                    final String err = localized.getString(R.string.error_http_status,
                            response.code(), response.message() != null ? response.message() : "").trim();
                    return new Result(false, localized.getString(R.string.toast_configuration_ko, err), null, false);
                }
            }
            return new Result(false, localized.getString(R.string.toast_configuration_ko,
                    localized.getString(R.string.error_too_many_redirects)), null, false);
        } catch (Exception e) {
            final String err = safeExceptionMessage(e);
            return new Result(false, localized.getString(R.string.toast_configuration_ko, err), null, false);
        }
    }

    @NonNull
    public static Result uploadStream(@NonNull final Context appContext,
                                      @NonNull final PBServerProfile profile,
                                      @NonNull final Uri contentUri,
                                      @NonNull final String fileName,
                                      @NonNull final String mimeType,
                                      final long fileSize,
                                      @Nullable final PBUploadProgress.Listener progressListener) {
        final Context localized = PBLocaleManager.wrapContext(appContext);
        final boolean hasFallback = profile.hasFallback();
        final Result primary = uploadToSingleEndpoint(
                appContext, localized, profile, profile.primaryUrl,
                contentUri, fileName, mimeType, fileSize, progressListener, hasFallback);
        if (primary.success || !hasFallback) {
            return primary;
        }
        // Retry seamlessly on fallback remote URL when LAN endpoint fails to connect
        final Result fallback = uploadToSingleEndpoint(
                appContext, localized, profile, profile.fallbackUrl,
                contentUri, fileName, mimeType, fileSize, progressListener, false);
        return fallback.success
                ? new Result(true, "", null, true)
                : fallback;
    }

    @NonNull
    private static Result uploadToSingleEndpoint(@NonNull final Context appContext,
                                                 @NonNull final Context localized,
                                                 @NonNull final PBServerProfile profile,
                                                 @NonNull final String baseUrl,
                                                 @NonNull final Uri contentUri,
                                                 @NonNull final String fileName,
                                                 @NonNull final String mimeType,
                                                 final long fileSize,
                                                 @Nullable final PBUploadProgress.Listener progressListener,
                                                 final boolean fastConnect) {
        final String basicHeader = buildBasicHeader(profile);
        final MediaType parsed = MediaType.parse(mimeType);
        final MediaType mediaType = parsed != null ? parsed : MediaType.parse("application/octet-stream");
        final OkHttpClient client = PBHttpClientFactory.getClient(profile.trustSelfSigned, fastConnect);

        String targetUrl = baseUrl;
        try {
            for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
                final RequestBody fileBody = new PBStreamingRequestBody(
                        appContext.getContentResolver(), contentUri, mediaType, fileSize, progressListener);
                final RequestBody multipartBody = new MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart(PASS_PARAM, profile.photoBackupPassHash)
                        .addFormDataPart(FILESIZE_PARAM, Long.toString(fileSize))
                        .addFormDataPart(UPFILE_PARAM, fileName, fileBody)
                        .build();

                final Request request = buildPostRequest(targetUrl, multipartBody, basicHeader);
                try (Response response = client.newCall(request).execute()) {
                    final int code = response.code();
                    if (code == 200 || code == 201 || code == 204 || code == 409) {
                        return new Result(true, "", null, false);
                    }
                    if (isRedirectCode(code)) {
                        final String next = resolveRedirectUrl(request.url(), response.header("Location"));
                        if (next == null) {
                            return new Result(false, localized.getString(R.string.error_invalid_redirect), null, false);
                        }
                        targetUrl = next;
                        continue;
                    }
                    final String statusMsg = localized.getString(
                            R.string.error_http_status, code, response.message() != null ? response.message() : "");
                    return new Result(false, statusMsg.trim(), null, false);
                }
            }
            return new Result(false, localized.getString(R.string.error_too_many_redirects), null, false);
        } catch (IOException | RuntimeException e) {
            return new Result(false, safeExceptionMessage(e), null, false);
        }
    }

    @Nullable
    private static String buildBasicHeader(@NonNull final PBServerProfile profile) {
        if (profile.useBasicAuth && !profile.basicAuthLogin.isEmpty() && !profile.basicAuthPass.isEmpty()) {
            return Credentials.basic(profile.basicAuthLogin, profile.basicAuthPass);
        }
        return null;
    }

    @NonNull
    private static Request buildPostRequest(@NonNull final String url,
                                            @NonNull final RequestBody body,
                                            @Nullable final String basicHeader) {
        final Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", PBApplication.PB_USER_AGENT)
                .post(body);
        if (basicHeader != null) {
            builder.header("Authorization", basicHeader);
        }
        return builder.build();
    }

    private static boolean isRedirectCode(final int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    @Nullable
    public static String resolveRedirectUrl(@NonNull final HttpUrl origin, @Nullable final String location) {
        if (location == null || location.trim().isEmpty()) {
            return null;
        }
        final HttpUrl resolved = origin.resolve(location.trim());
        return resolved != null ? resolved.toString() : null;
    }

    @Nullable
    public static String stripTestSuffix(@Nullable final String url) {
        if (url == null) {
            return null;
        }
        final String normalized = PBPreferenceMigrator.normalizeServerUrl(url);
        if (normalized.endsWith(TEST_PATH)) {
            return PBPreferenceMigrator.normalizeServerUrl(
                    normalized.substring(0, normalized.length() - TEST_PATH.length()));
        }
        return normalized;
    }

    @NonNull
    private static String safeExceptionMessage(@NonNull final Exception e) {
        return (e.getLocalizedMessage() != null && !e.getLocalizedMessage().trim().isEmpty())
                ? e.getLocalizedMessage()
                : e.getClass().getSimpleName();
    }
}

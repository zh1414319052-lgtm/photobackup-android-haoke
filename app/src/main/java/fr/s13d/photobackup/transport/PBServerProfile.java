package fr.s13d.photobackup.transport;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

import fr.s13d.photobackup.PBConstants;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.util.PBPreferenceMigrator;

/**
 * Unified server configuration profile covering PhotoBackup protocol, WebDAV and SMB backends,
 * including primary LAN + optional remote fallback addressing and QR code serialization.
 */
public final class PBServerProfile {

    public static final String QR_URI_PREFIX = "photobackup://config?json=";

    public enum BackendType {
        PHOTOBACKUP(PBConstants.BACKEND_PHOTOBACKUP),
        WEBDAV(PBConstants.BACKEND_WEBDAV),
        SMB(PBConstants.BACKEND_SMB);

        public final String key;

        BackendType(final String key) {
            this.key = key;
        }

        @NonNull
        public static BackendType fromKey(@Nullable final String raw) {
            if (raw == null) {
                return PHOTOBACKUP;
            }
            final String lower = raw.trim().toLowerCase(Locale.ROOT);
            if (PBConstants.BACKEND_WEBDAV.equals(lower)) {
                return WEBDAV;
            }
            if (PBConstants.BACKEND_SMB.equals(lower)) {
                return SMB;
            }
            return PHOTOBACKUP;
        }
    }

    @NonNull
    public final BackendType backendType;
    @NonNull
    public final String primaryUrl;
    @NonNull
    public final String fallbackUrl;
    @NonNull
    public final String photoBackupPassHash;
    public final boolean useBasicAuth;
    @NonNull
    public final String basicAuthLogin;
    @NonNull
    public final String basicAuthPass;
    public final boolean trustSelfSigned;

    // WebDAV
    @NonNull
    public final String webDavUser;
    @NonNull
    public final String webDavPass;

    // SMB
    @NonNull
    public final String smbHost;
    @NonNull
    public final String smbFallbackHost;
    public final int smbPort;
    @NonNull
    public final String smbShare;
    @NonNull
    public final String smbSubPath;
    @NonNull
    public final String smbUser;
    @NonNull
    public final String smbPass;
    @NonNull
    public final String smbDomain;

    public final boolean organizeByDate;

    public PBServerProfile(@NonNull final BackendType backendType,
                           @NonNull final String primaryUrl,
                           @NonNull final String fallbackUrl,
                           @NonNull final String photoBackupPassHash,
                           final boolean useBasicAuth,
                           @NonNull final String basicAuthLogin,
                           @NonNull final String basicAuthPass,
                           final boolean trustSelfSigned,
                           @NonNull final String webDavUser,
                           @NonNull final String webDavPass,
                           @NonNull final String smbHost,
                           @NonNull final String smbFallbackHost,
                           final int smbPort,
                           @NonNull final String smbShare,
                           @NonNull final String smbSubPath,
                           @NonNull final String smbUser,
                           @NonNull final String smbPass,
                           @NonNull final String smbDomain,
                           final boolean organizeByDate) {
        this.backendType = backendType;
        this.primaryUrl = PBPreferenceMigrator.normalizeServerUrl(primaryUrl);
        this.fallbackUrl = PBPreferenceMigrator.normalizeServerUrl(fallbackUrl);
        this.photoBackupPassHash = photoBackupPassHash.trim();
        this.useBasicAuth = useBasicAuth;
        this.basicAuthLogin = basicAuthLogin.trim();
        this.basicAuthPass = basicAuthPass;
        this.trustSelfSigned = trustSelfSigned;
        this.webDavUser = webDavUser.trim();
        this.webDavPass = webDavPass;
        this.smbHost = smbHost.trim();
        this.smbFallbackHost = smbFallbackHost.trim();
        this.smbPort = (smbPort > 0 && smbPort <= 65535) ? smbPort : 445;
        this.smbShare = trimSlashes(smbShare);
        this.smbSubPath = trimSlashes(smbSubPath.replace('\\', '/'));
        this.smbUser = smbUser.trim();
        this.smbPass = smbPass;
        this.smbDomain = smbDomain.trim();
        this.organizeByDate = organizeByDate;
    }

    @NonNull
    public static PBServerProfile fromPrefs(@NonNull final SharedPreferences prefs) {
        return new PBServerProfile(
                BackendType.fromKey(prefs.getString(PBConstants.PREF_BACKEND_TYPE, PBConstants.BACKEND_PHOTOBACKUP)),
                prefs.getString(PBConstants.PREF_SERVER_URL, ""),
                prefs.getString(PBConstants.PREF_SERVER_FALLBACK_URL, ""),
                prefs.getString(PBConstants.PREF_SERVER_PASS_HASH, ""),
                prefs.getBoolean(PBConstants.PREF_SERVER_HTTP_AUTH_SWITCH, false),
                prefs.getString(PBConstants.PREF_SERVER_HTTP_AUTH_LOGIN, ""),
                prefs.getString(PBConstants.PREF_SERVER_HTTP_AUTH_PASS, ""),
                prefs.getBoolean(PBConstants.PREF_SERVER_TRUST_SELF_SIGNED, false),
                prefs.getString(PBConstants.PREF_WEBDAV_USER, ""),
                prefs.getString(PBConstants.PREF_WEBDAV_PASS, ""),
                prefs.getString(PBConstants.PREF_SMB_HOST, ""),
                prefs.getString(PBConstants.PREF_SMB_FALLBACK_HOST, ""),
                prefs.getInt(PBConstants.PREF_SMB_PORT, 445),
                prefs.getString(PBConstants.PREF_SMB_SHARE, ""),
                prefs.getString(PBConstants.PREF_SMB_PATH, ""),
                prefs.getString(PBConstants.PREF_SMB_USER, ""),
                prefs.getString(PBConstants.PREF_SMB_PASS, ""),
                prefs.getString(PBConstants.PREF_SMB_DOMAIN, ""),
                prefs.getBoolean(PBConstants.PREF_ORGANIZE_BY_DATE, true)
        );
    }

    public void saveToPrefs(@NonNull final SharedPreferences prefs) {
        prefs.edit()
                .putString(PBConstants.PREF_BACKEND_TYPE, backendType.key)
                .putString(PBConstants.PREF_SERVER, backendType.key)
                .putString(PBConstants.PREF_SERVER_NAME, backendType.key)
                .putString(PBConstants.PREF_SERVER_URL, primaryUrl)
                .putString(PBConstants.PREF_SERVER_FALLBACK_URL, fallbackUrl)
                .putString(PBConstants.PREF_SERVER_PASS_HASH, photoBackupPassHash)
                .putString(PBConstants.PREF_SERVER_PASS, "")
                .putBoolean(PBConstants.PREF_SERVER_HTTP_AUTH_SWITCH, useBasicAuth)
                .putString(PBConstants.PREF_SERVER_HTTP_AUTH_LOGIN, basicAuthLogin)
                .putString(PBConstants.PREF_SERVER_HTTP_AUTH_PASS, basicAuthPass)
                .putBoolean(PBConstants.PREF_SERVER_TRUST_SELF_SIGNED, trustSelfSigned)
                .putString(PBConstants.PREF_WEBDAV_USER, webDavUser)
                .putString(PBConstants.PREF_WEBDAV_PASS, webDavPass)
                .putString(PBConstants.PREF_SMB_HOST, smbHost)
                .putString(PBConstants.PREF_SMB_FALLBACK_HOST, smbFallbackHost)
                .putInt(PBConstants.PREF_SMB_PORT, smbPort)
                .putString(PBConstants.PREF_SMB_SHARE, smbShare)
                .putString(PBConstants.PREF_SMB_PATH, smbSubPath)
                .putString(PBConstants.PREF_SMB_USER, smbUser)
                .putString(PBConstants.PREF_SMB_PASS, smbPass)
                .putString(PBConstants.PREF_SMB_DOMAIN, smbDomain)
                .putBoolean(PBConstants.PREF_ORGANIZE_BY_DATE, organizeByDate)
                .apply();
    }

    public boolean isValid() {
        switch (backendType) {
            case WEBDAV:
                return PBPreferenceMigrator.isValidServerUrl(primaryUrl);
            case SMB:
                return !smbHost.isEmpty() && !smbShare.isEmpty();
            case PHOTOBACKUP:
            default:
                return PBPreferenceMigrator.isValidServerUrl(primaryUrl) && !photoBackupPassHash.isEmpty();
        }
    }

    public boolean hasFallback() {
        if (backendType == BackendType.SMB) {
            return !smbFallbackHost.isEmpty() && !smbFallbackHost.equalsIgnoreCase(smbHost);
        }
        return PBPreferenceMigrator.isValidServerUrl(fallbackUrl)
                && !fallbackUrl.equalsIgnoreCase(primaryUrl);
    }

    @NonNull
    public String getBackendLabel(@NonNull final Context context) {
        switch (backendType) {
            case WEBDAV:
                return context.getString(R.string.backend_webdav);
            case SMB:
                return context.getString(R.string.backend_smb);
            case PHOTOBACKUP:
            default:
                return context.getString(R.string.backend_photobackup);
        }
    }

    @NonNull
    public String getDisplayTarget() {
        if (backendType == BackendType.SMB) {
            final String base = "smb://" + smbHost + (smbPort != 445 ? ":" + smbPort : "") + "/" + smbShare;
            return smbSubPath.isEmpty() ? base : (base + "/" + smbSubPath);
        }
        return primaryUrl;
    }

    @NonNull
    public String toQrPayload(final boolean includeCredentials) throws JSONException {
        final JSONObject obj = new JSONObject();
        obj.put("v", 2);
        obj.put("backend", backendType.key);
        obj.put("organizeByDate", organizeByDate);
        if (backendType == BackendType.SMB) {
            obj.put("smbHost", smbHost);
            if (!smbFallbackHost.isEmpty()) obj.put("smbFallbackHost", smbFallbackHost);
            obj.put("smbPort", smbPort);
            obj.put("smbShare", smbShare);
            if (!smbSubPath.isEmpty()) obj.put("smbPath", smbSubPath);
            if (!smbDomain.isEmpty()) obj.put("smbDomain", smbDomain);
            if (!smbUser.isEmpty()) obj.put("smbUser", smbUser);
            if (includeCredentials && !smbPass.isEmpty()) obj.put("smbPass", smbPass);
        } else {
            obj.put("url", primaryUrl);
            if (!fallbackUrl.isEmpty()) obj.put("fallbackUrl", fallbackUrl);
            obj.put("trustSelfSigned", trustSelfSigned);
            if (backendType == BackendType.PHOTOBACKUP) {
                obj.put("useBasicAuth", useBasicAuth);
                if (useBasicAuth && !basicAuthLogin.isEmpty()) obj.put("basicAuthLogin", basicAuthLogin);
                if (includeCredentials) {
                    if (!photoBackupPassHash.isEmpty()) obj.put("passHash", photoBackupPassHash);
                    if (useBasicAuth && !basicAuthPass.isEmpty()) obj.put("basicAuthPass", basicAuthPass);
                }
            } else {
                if (!webDavUser.isEmpty()) obj.put("webDavUser", webDavUser);
                if (includeCredentials && !webDavPass.isEmpty()) obj.put("webDavPass", webDavPass);
            }
        }
        return obj.toString();
    }

    @Nullable
    public static PBServerProfile fromQrPayload(@Nullable final String rawText,
                                                @NonNull final PBServerProfile currentFallback) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return null;
        }
        String text = rawText.trim();
        if (text.startsWith(QR_URI_PREFIX)) {
            text = text.substring(QR_URI_PREFIX.length());
        }
        try {
            final JSONObject obj = new JSONObject(text);
            if (!obj.has("backend") && !obj.has("url") && !obj.has("smbHost")) {
                return null;
            }
            final BackendType type = BackendType.fromKey(obj.optString("backend",
                    obj.has("smbHost") ? PBConstants.BACKEND_SMB : PBConstants.BACKEND_PHOTOBACKUP));
            String passHash = obj.optString("passHash", "");
            if (passHash.isEmpty() && obj.has("password")) {
                passHash = PBPreferenceMigrator.hashServerPasswordSha512(obj.optString("password", ""));
            }
            if (passHash.isEmpty()) {
                passHash = currentFallback.photoBackupPassHash;
            }
            return new PBServerProfile(
                    type,
                    obj.optString("url", ""),
                    obj.optString("fallbackUrl", ""),
                    passHash,
                    obj.optBoolean("useBasicAuth", false),
                    obj.optString("basicAuthLogin", ""),
                    obj.optString("basicAuthPass", currentFallback.basicAuthPass),
                    obj.optBoolean("trustSelfSigned", false),
                    obj.optString("webDavUser", ""),
                    obj.optString("webDavPass", currentFallback.webDavPass),
                    obj.optString("smbHost", ""),
                    obj.optString("smbFallbackHost", ""),
                    obj.optInt("smbPort", 445),
                    obj.optString("smbShare", ""),
                    obj.optString("smbPath", ""),
                    obj.optString("smbUser", ""),
                    obj.optString("smbPass", currentFallback.smbPass),
                    obj.optString("smbDomain", ""),
                    obj.optBoolean("organizeByDate", true)
            );
        } catch (JSONException e) {
            return null;
        }
    }

    @NonNull
    public static String trimSlashes(@Nullable final String input) {
        if (input == null) {
            return "";
        }
        String s = input.trim();
        while (s.startsWith("/") || s.startsWith("\\")) {
            s = s.substring(1);
        }
        while (s.endsWith("/") || s.endsWith("\\")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}

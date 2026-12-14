package fr.s13d.photobackup.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import fr.s13d.photobackup.PBConstants;

/**
 * Migrates legacy PhotoBackup localized preference values to locale-independent constants
 * and provides shared protocol utilities (SHA-512 password hashing & URL normalization).
 */
public final class PBPreferenceMigrator {

    private static final Set<String> LEGACY_NOT_WIFI_ONLY = new HashSet<>(Arrays.asList(
            PBConstants.VALUE_WIFI_AND_MOBILE,
            "Over Wi-Fi or mobile network",
            "Via Wi-Fi ou réseau mobile",
            "Über WLAN oder mobiles Netzwerk",
            "Přes Wi-Fi nebo mobilní síť",
            "Wi-Fiまたはモバイルネットワーク経由",
            "使用 Wi-Fi 或移动网络",
            "Wi-Fi or mobile network"
    ));

    private static final Set<String> LEGACY_ALL_MEDIA = new HashSet<>(Arrays.asList(
            PBConstants.VALUE_ALL_MEDIA,
            "All pictures of the device",
            "Toutes les photos de l'appareil",
            "Alle Bilder des Geräts",
            "Všechny obrázky v zařízení",
            "端末のすべての写真",
            "备份所选目录中的全部照片",
            "All media in selected folders"
    ));

    private PBPreferenceMigrator() {
    }

    @SuppressWarnings("deprecation")
    @NonNull
    public static SharedPreferences getDefaultPrefs(@NonNull final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());
    }

    public static void migrateIfNeeded(@NonNull final Context context) {
        final SharedPreferences prefs = getDefaultPrefs(context);
        final Map<String, ?> all = prefs.getAll();
        final SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;

        // Migrate PREF_WIFI_ONLY (supports v0.6 boolean and v0.7-v0.11 localized strings)
        if (all.containsKey(PBConstants.PREF_WIFI_ONLY)) {
            final Object raw = all.get(PBConstants.PREF_WIFI_ONLY);
            final String canonical = canonicalizeWifiPolicy(raw);
            if (!canonical.equals(raw)) {
                editor.putString(PBConstants.PREF_WIFI_ONLY, canonical);
                changed = true;
            }
        }

        // Migrate PREF_RECENT_UPLOAD_ONLY (supports v0.7-v0.11 localized strings)
        if (all.containsKey(PBConstants.PREF_RECENT_UPLOAD_ONLY)) {
            final Object raw = all.get(PBConstants.PREF_RECENT_UPLOAD_ONLY);
            final String canonical = canonicalizeUploadScope(raw);
            if (!canonical.equals(raw)) {
                editor.putString(PBConstants.PREF_RECENT_UPLOAD_ONLY, canonical);
                changed = true;
            }
        }

        // Clear any leftover plain-text PREF_SERVER_PASS if present
        final Object plainPass = all.get(PBConstants.PREF_SERVER_PASS);
        if (plainPass instanceof String && !((String) plainPass).isEmpty()) {
            final String existingHash = prefs.getString(PBConstants.PREF_SERVER_PASS_HASH, "");
            if (existingHash.isEmpty()) {
                final String hashed = hashServerPasswordSha512((String) plainPass);
                if (!hashed.isEmpty()) {
                    editor.putString(PBConstants.PREF_SERVER_PASS_HASH, hashed);
                }
            }
            editor.putString(PBConstants.PREF_SERVER_PASS, "");
            changed = true;
        }

        if (changed) {
            editor.apply();
        }
    }

    @NonNull
    public static String canonicalizeWifiPolicy(@Nullable final Object rawValue) {
        if (rawValue instanceof Boolean) {
            return ((Boolean) rawValue) ? PBConstants.VALUE_WIFI_ONLY : PBConstants.VALUE_WIFI_AND_MOBILE;
        }
        if (rawValue instanceof String) {
            final String value = ((String) rawValue).trim();
            if (LEGACY_NOT_WIFI_ONLY.contains(value)) {
                return PBConstants.VALUE_WIFI_AND_MOBILE;
            }
            if (value.toLowerCase(Locale.ROOT).contains("mobile")
                    || value.contains("移动")
                    || value.contains("モバイル")
                    || value.contains("mobil")) {
                return PBConstants.VALUE_WIFI_AND_MOBILE;
            }
        }
        return PBConstants.VALUE_WIFI_ONLY;
    }

    @NonNull
    public static String canonicalizeUploadScope(@Nullable final Object rawValue) {
        if (rawValue instanceof String) {
            final String value = ((String) rawValue).trim();
            if (LEGACY_ALL_MEDIA.contains(value)) {
                return PBConstants.VALUE_ALL_MEDIA;
            }
            if (value.toLowerCase(Locale.ROOT).startsWith("all")
                    || value.contains("全部")
                    || value.contains("すべて")
                    || value.toLowerCase(Locale.ROOT).contains("toutes")
                    || value.toLowerCase(Locale.ROOT).contains("alle")
                    || value.toLowerCase(Locale.ROOT).contains("všechny")) {
                return PBConstants.VALUE_ALL_MEDIA;
            }
        }
        return PBConstants.VALUE_RECENT_ONLY;
    }

    public static boolean isWifiOnly(@NonNull final SharedPreferences prefs) {
        final String val = prefs.getString(PBConstants.PREF_WIFI_ONLY, PBConstants.VALUE_WIFI_ONLY);
        return PBConstants.VALUE_WIFI_ONLY.equals(canonicalizeWifiPolicy(val));
    }

    public static boolean isRecentUploadOnly(@NonNull final SharedPreferences prefs) {
        final String val = prefs.getString(PBConstants.PREF_RECENT_UPLOAD_ONLY, PBConstants.VALUE_RECENT_ONLY);
        return PBConstants.VALUE_RECENT_ONLY.equals(canonicalizeUploadScope(val));
    }

    public static boolean isServerConfigured(@NonNull final SharedPreferences prefs) {
        return fr.s13d.photobackup.transport.PBServerProfile.fromPrefs(prefs).isValid();
    }

    @NonNull
    public static String normalizeServerUrl(@Nullable final String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static boolean isValidServerUrl(@Nullable final String url) {
        if (url == null) {
            return false;
        }
        final String normalized = normalizeServerUrl(url);
        if (normalized.isEmpty()) {
            return false;
        }
        final String lower = normalized.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false;
        }
        final int schemeEnd = normalized.indexOf("://") + 3;
        return schemeEnd < normalized.length() && !normalized.substring(schemeEnd).contains(" ");
    }

    /**
     * PhotoBackup protocol password hash: lowercase 128-char hex SHA-512 over UTF-8 bytes.
     */
    @NonNull
    public static String hashServerPasswordSha512(@Nullable final String password) {
        if (password == null || password.isEmpty()) {
            return "";
        }
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-512");
            final byte[] digest = md.digest(password.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder(digest.length * 2);
            for (final byte b : digest) {
                hex.append(String.format(Locale.US, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }
}

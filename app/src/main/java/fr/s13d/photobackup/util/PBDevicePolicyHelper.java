package fr.s13d.photobackup.util;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import fr.s13d.photobackup.PBConstants;

/**
 * Evaluates automatic backup eligibility across:
 * - Network policy (Wi-Fi only vs Wi-Fi/mobile)
 * - Allowed Home Wi-Fi SSID whitelist (Issue #14)
 * - Battery charging & low-battery pause protection
 * - Minimum file size (skip tiny caches) & mobile-data maximum file size limits
 */
public final class PBDevicePolicyHelper {

    public static final int DEFAULT_LOW_BATTERY_THRESHOLD = 20;

    private PBDevicePolicyHelper() {
    }

    public static boolean isNetworkConnected(@NonNull final Context context) {
        final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            final Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            final NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        }
        @SuppressWarnings("deprecation")
        final NetworkInfo info = cm.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    public static boolean isOnWifi(@NonNull final Context context) {
        final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            final Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            final NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        }
        @SuppressWarnings("deprecation")
        final NetworkInfo info = cm.getActiveNetworkInfo();
        return info != null && info.isConnected() && info.getType() == ConnectivityManager.TYPE_WIFI;
    }

    /**
     * Parses comma-separated Wi-Fi SSIDs cleanly.
     */
    @NonNull
    public static List<String> parseAllowedSsids(@Nullable final String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptyList();
        }
        final String[] parts = raw.split("[,，\\n]");
        final List<String> list = new ArrayList<>();
        for (final String p : parts) {
            final String clean = stripQuotes(p);
            if (!clean.isEmpty()) {
                list.add(clean);
            }
        }
        return list;
    }

    @NonNull
    public static String stripQuotes(@Nullable final String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        return s.trim();
    }

    /**
     * Reads current connected Wi-Fi SSID when available (requires Location permission on Android 8.1+).
     * Returns null when unavailable or redacted as `<unknown ssid>`.
     */
    @Nullable
    public static String getCurrentWifiSsid(@NonNull final Context context) {
        if (!isOnWifi(context)) {
            return null;
        }
        String ssid = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                final Network active = cm.getActiveNetwork();
                if (active != null) {
                    final NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null && caps.getTransportInfo() instanceof WifiInfo) {
                        ssid = ((WifiInfo) caps.getTransportInfo()).getSSID();
                    }
                }
            }
        }
        if (ssid == null || ssid.isEmpty() || "<unknown ssid>".equalsIgnoreCase(ssid)) {
            final WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                @SuppressWarnings("deprecation")
                final WifiInfo info = wm.getConnectionInfo();
                if (info != null) {
                    ssid = info.getSSID();
                }
            }
        }
        final String cleaned = stripQuotes(ssid);
        if (cleaned.isEmpty() || "<unknown ssid>".equalsIgnoreCase(cleaned) || "0x".equalsIgnoreCase(cleaned)) {
            return null;
        }
        return cleaned;
    }

    public static boolean hasLocationPermissionForSsid(@NonNull final Context context) {
        return PBPermissionHelper.isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
                || PBPermissionHelper.isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    /**
     * Checks whether the current network satisfies Wi-Fi policy AND optional Home SSID whitelist.
     */
    public static boolean isAutoNetworkAllowed(@NonNull final Context context,
                                               @NonNull final SharedPreferences prefs) {
        final boolean onWifi = isOnWifi(context);
        final boolean wifiOnly = PBPreferenceMigrator.isWifiOnly(prefs);
        if (wifiOnly && !onWifi) {
            return false;
        }
        if (!wifiOnly && !isNetworkConnected(context)) {
            return false;
        }
        final List<String> allowedSsids = parseAllowedSsids(prefs.getString(PBConstants.PREF_HOME_WIFI_SSIDS, ""));
        if (!allowedSsids.isEmpty()) {
            if (!onWifi) {
                return false;
            }
            final String currentSsid = getCurrentWifiSsid(context);
            return matchesAllowedSsid(currentSsid, allowedSsids);
        }
        return true;
    }

    public static boolean matchesAllowedSsid(@Nullable final String currentSsid,
                                             @NonNull final List<String> allowedSsids) {
        if (allowedSsids.isEmpty()) {
            return true;
        }
        if (currentSsid == null || currentSsid.trim().isEmpty()) {
            return false;
        }
        final String cleaned = stripQuotes(currentSsid);
        for (final String allowed : allowedSsids) {
            if (allowed.equalsIgnoreCase(cleaned)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isCharging(@NonNull final Context context) {
        final Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batteryIntent == null) {
            return false;
        }
        final int status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        final int plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        return status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL
                || plugged != 0;
    }

    public static int getBatteryPercent(@NonNull final Context context) {
        final Intent batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batteryIntent == null) {
            return 100;
        }
        final int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        final int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) {
            return 100;
        }
        return (int) Math.round((level * 100.0) / scale);
    }

    public static boolean isPowerPolicySatisfied(@NonNull final Context context,
                                                 @NonNull final SharedPreferences prefs) {
        final boolean charging = isCharging(context);
        final boolean chargingOnly = prefs.getBoolean(PBConstants.PREF_CHARGING_ONLY, false);
        if (chargingOnly && !charging) {
            return false;
        }
        final int lowThreshold = prefs.getInt(PBConstants.PREF_LOW_BATTERY_THRESHOLD, DEFAULT_LOW_BATTERY_THRESHOLD);
        if (lowThreshold > 0 && !charging) {
            final int pct = getBatteryPercent(context);
            if (pct < lowThreshold) {
                return false;
            }
        }
        return true;
    }

    /**
     * Evaluates size-based skip/defer rules for automatic background uploads.
     */
    public static boolean isFileSizeAllowedForAuto(@NonNull final Context context,
                                                   @NonNull final SharedPreferences prefs,
                                                   final long fileSizeBytes) {
        final int minKb = prefs.getInt(PBConstants.PREF_MIN_FILE_SIZE_KB, 0);
        if (minKb > 0 && fileSizeBytes > 0 && fileSizeBytes < minKb * 1024L) {
            return false;
        }
        final int mobileMaxMb = prefs.getInt(PBConstants.PREF_MOBILE_MAX_FILE_SIZE_MB, 0);
        if (mobileMaxMb > 0 && !isOnWifi(context) && fileSizeBytes > mobileMaxMb * 1024L * 1024L) {
            return false;
        }
        return true;
    }
}

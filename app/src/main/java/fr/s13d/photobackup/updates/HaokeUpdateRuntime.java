/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import fr.s13d.photobackup.BuildConfig;
import fr.s13d.photobackup.updates.HaokeUpdateClient.Flight;
import fr.s13d.photobackup.updates.HaokeUpdateModels.CheckResult;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Config;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Device;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.updates.HaokeUpdateModels.ResultKind;

import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android runtime controller owning one HaokeUpdateClient instance per activity lifecycle,
 * reading real installed package/version/signing-certificate metadata from PackageManager,
 * driving quiet foreground checks with bounded retries and explicit manual checks.
 */
public final class HaokeUpdateRuntime
{
    public static final String PINNED_KEY_ID = "haoke-updates-000ef7a45a5a58d5";
    public static final String PINNED_PUBLIC_KEY_B64 = "+8cSV1C+t+6GipgPi3a2zjZ4T3W/Z+tZDKzzO4tQXOY=";
    private static final String PREFS_NAME = "haoke_signed_updates_v2";

    public interface UiCallbacks
    {
        boolean canPresentOfferNow();

        void showUpdateOffer(Release release, HaokeUpdateRuntime runtime);

        void showManualStatus(ResultKind kind, String errorCode);

        void openExternalUrl(String url);
    }

    private final Context appContext;
    private final UiCallbacks callbacks;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "haoke-update-check");
        t.setDaemon(true);
        return t;
    });

    private HaokeUpdateClient client;
    private boolean foreground = false;
    private boolean canPrompt = false;
    private boolean disposed = false;
    private Runnable pendingRetry = null;

    public HaokeUpdateRuntime(Context context, UiCallbacks callbacks)
    {
        this.appContext = context.getApplicationContext();
        this.callbacks = callbacks;
    }

    /**
     * Lazily initializes the client from real PackageManager identity.
     * Transient init failure is never permanently cached.
     */
    private HaokeUpdateClient ensureClient()
    {
        if (client != null)
        {
            return client;
        }
        try
        {
            String softwareId = BuildConfig.HAOKE_SOFTWARE_ID;
            String channel = BuildConfig.HAOKE_UPDATE_CHANNEL;
            String packageName = appContext.getPackageName();
            PackageInfo pkgInfo = loadPackageInfo(appContext, packageName);
            long versionCode = extractVersionCode(pkgInfo);
            String certSha256 = extractSigningCertSha256(pkgInfo);
            String abi = selectSupportedAndroidAbi();
            String osApi = String.valueOf(Build.VERSION.SDK_INT);

            Map<String, String> pins = new HashMap<>();
            pins.put(PINNED_KEY_ID, PINNED_PUBLIC_KEY_B64);

            Config config = new Config(
                    softwareId,
                    packageName,
                    channel,
                    certSha256,
                    Collections.unmodifiableMap(pins));
            Device device = new Device(versionCode, osApi, abi);

            SharedPreferencesStore store = new SharedPreferencesStore(appContext);
            HaokeUpdateClient created = new HaokeUpdateClient(
                    config,
                    device,
                    store,
                    HaokeUpdateTransport.defaultHttpsFetcher(),
                    System::currentTimeMillis,
                    HaokeUpdateTransport.DEFAULT_TIMEOUT_MS);
            created.setLifecycle(foreground, canPrompt);
            client = created;
            return client;
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    public void updateLifecycle(boolean nextForeground, boolean nextCanPrompt)
    {
        if (disposed)
        {
            return;
        }
        foreground = nextForeground;
        canPrompt = nextCanPrompt;
        HaokeUpdateClient c = ensureClient();
        if (c != null)
        {
            c.setLifecycle(foreground, canPrompt);
        }
        if (!foreground || !canPrompt)
        {
            cancelRetryTimer();
            return;
        }
        if (pendingRetry == null)
        {
            startCheck(false);
        }
    }

    public void checkManual()
    {
        if (disposed)
        {
            return;
        }
        cancelRetryTimer();
        // Ensure lifecycle reflects foreground eligibility for an explicit user check.
        foreground = true;
        canPrompt = true;
        HaokeUpdateClient c = ensureClient();
        if (c == null)
        {
            callbacks.showManualStatus(ResultKind.ERROR, "INVALID_CONFIGURATION");
            return;
        }
        c.setLifecycle(true, true);
        startCheck(true);
    }

    public void onOfferDismissed()
    {
        if (client != null)
        {
            client.markDismissed();
        }
    }

    public void onUserLater()
    {
        if (client != null)
        {
            try
            {
                client.later();
            }
            catch (RuntimeException ignored)
            {
                client.markDismissed();
            }
        }
    }

    public void onUserIgnore()
    {
        if (client != null)
        {
            try
            {
                client.ignore();
            }
            catch (RuntimeException ignored)
            {
                client.markDismissed();
            }
        }
    }

    public void onUserOpenDownload()
    {
        if (client != null)
        {
            try
            {
                client.openFromUserGesture(callbacks::openExternalUrl, false);
            }
            catch (RuntimeException ignored)
            {
                // Offer expired or lifecycle invalidated; fail closed safely.
            }
        }
    }

    public void onUserOpenVersionPage()
    {
        if (client != null)
        {
            try
            {
                client.openFromUserGesture(callbacks::openExternalUrl, true);
            }
            catch (RuntimeException ignored)
            {
                // Offer expired or lifecycle invalidated; fail closed safely.
            }
        }
    }

    public void dispose()
    {
        disposed = true;
        cancelRetryTimer();
        if (client != null)
        {
            client.dispose();
        }
        executor.shutdownNow();
    }

    private void startCheck(boolean manual)
    {
        HaokeUpdateClient c = ensureClient();
        if (c == null)
        {
            if (manual)
            {
                callbacks.showManualStatus(ResultKind.ERROR, "UNAVAILABLE");
            }
            return;
        }
        Flight flight = c.beginOrPromoteFlight(manual);
        if (flight == null)
        {
            return;
        }
        executor.execute(() -> {
            CheckResult result = c.executeFlight(flight);
            boolean wasManual = flight.manual;
            mainHandler.post(() -> handleResultOnMain(c, result, wasManual));
        });
    }

    private void handleResultOnMain(HaokeUpdateClient c, CheckResult result, boolean manual)
    {
        if (disposed)
        {
            return;
        }
        if (result.kind == ResultKind.AVAILABLE && result.release != null)
        {
            if (!callbacks.canPresentOfferNow())
            {
                return;
            }
            try
            {
                c.present(release -> callbacks.showUpdateOffer(release, this), manual);
            }
            catch (RuntimeException e)
            {
                if (manual)
                {
                    callbacks.showManualStatus(ResultKind.ERROR, "UNAVAILABLE");
                }
            }
            return;
        }

        if (manual)
        {
            if (result.kind != ResultKind.SILENT_ERROR
                    && result.kind != ResultKind.DEFERRED
                    && result.kind != ResultKind.THROTTLED
                    && result.kind != ResultKind.CANCELLED
                    && result.kind != ResultKind.SUPPRESSED
                    && result.kind != ResultKind.DISPOSED)
            {
                callbacks.showManualStatus(result.kind, result.errorCode);
            }
            return;
        }

        long retryDelay = c.nextBoundedRetryDelayMs(result, false);
        if (retryDelay > 0L)
        {
            cancelRetryTimer();
            pendingRetry = () -> {
                pendingRetry = null;
                if (!disposed && foreground && canPrompt && c.isEligibleForAutomatic())
                {
                    startCheck(false);
                }
            };
            mainHandler.postDelayed(pendingRetry, retryDelay);
        }
    }

    private void cancelRetryTimer()
    {
        if (pendingRetry != null)
        {
            mainHandler.removeCallbacks(pendingRetry);
            pendingRetry = null;
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo loadPackageInfo(Context context, String packageName)
    {
        PackageManager pm = context.getPackageManager();
        try
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                return pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
            }
            return pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
        }
        catch (PackageManager.NameNotFoundException e)
        {
            throw new HaokeUpdateError("INVALID_CONFIGURATION");
        }
    }

    @SuppressWarnings("deprecation")
    private static long extractVersionCode(PackageInfo info)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            return info.getLongVersionCode();
        }
        return info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static String extractSigningCertSha256(PackageInfo info)
    {
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            SigningInfo signingInfo = info.signingInfo;
            if (signingInfo != null)
            {
                signatures = signingInfo.hasMultipleSigners()
                        ? signingInfo.getApkContentsSigners()
                        : signingInfo.getSigningCertificateHistory();
            }
        }
        else
        {
            signatures = info.signatures;
        }
        if (signatures == null || signatures.length == 0 || signatures[0] == null)
        {
            throw new HaokeUpdateError("INVALID_IDENTITY");
        }
        try
        {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(signatures[0].toByteArray());
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest)
            {
                sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        }
        catch (Exception e)
        {
            throw new HaokeUpdateError("CRYPTO_UNAVAILABLE");
        }
    }

    private static String selectSupportedAndroidAbi()
    {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null)
        {
            for (String abi : abis)
            {
                if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)
                        || "x86".equals(abi) || "x86_64".equals(abi))
                {
                    return abi;
                }
            }
        }
        return "arm64-v8a";
    }

    private static final class SharedPreferencesStore implements HaokeUpdateClient.Store
    {
        private final SharedPreferences prefs;

        SharedPreferencesStore(Context context)
        {
            this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        }

        @Override
        public String load(String scope)
        {
            return prefs.getString(scope, null);
        }

        @Override
        public void save(String scope, String json)
        {
            boolean ok = prefs.edit().putString(scope, json).commit();
            if (!ok)
            {
                throw new HaokeUpdateError("STORAGE_WRITE_FAILED");
            }
        }
    }
}

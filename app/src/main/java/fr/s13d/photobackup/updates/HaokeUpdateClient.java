/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import fr.s13d.photobackup.updates.HaokeUpdateModels.Availability;
import fr.s13d.photobackup.updates.HaokeUpdateModels.CheckResult;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Checkpoint;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Config;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Device;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.updates.HaokeUpdateModels.ResultKind;
import fr.s13d.photobackup.updates.HaokeUpdateModels.VerificationResult;
import fr.s13d.photobackup.updates.HaokeUpdateTransport.Fetcher;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stateful Haoke v2 signed-update client implementing:
 * - Scoped persistence per product/platform/channel/signing-certificate
 * - 1-minute automatic check debounce (manual bypasses debounce & suppression, never security checks)
 * - Bounded foreground retries (max 2 retries per foreground session: 60s then 300s)
 * - Single-flight request deduplication with manual promotion
 * - Synchronous UI presentation boundary (present()) with fail-closed persistence & rollback
 * - Per-version acknowledgement across restarts, 24-hour Later snooze, indefinite Ignore, and newer-version eligibility
 */
public final class HaokeUpdateClient
{
    public static final long RETRY_FIRST_DELAY_MS = 60_000L;
    public static final long RETRY_SECOND_DELAY_MS = 300_000L;
    public static final int MAX_FOREGROUND_RETRIES = 2;

    public interface Store
    {
        String load(String scope);

        void save(String scope, String json);
    }

    public interface Clock
    {
        long nowMs();
    }

    public interface UrlOpener
    {
        void openExternal(String url);
    }

    public interface OfferPresenter
    {
        void show(Release release);
    }

    public interface RetryScheduler
    {
        void schedule(long delayMs, Runnable task);

        void cancel();
    }

    private static final class PersistedState
    {
        String scope;
        Checkpoint checkpoint;
        Long lastAutomaticAt; // legacy field retained/migrated without losing checkpoints
        Long lastCheckAt;
        Long promptedVersionCode;
        Long ignoredVersionCode;
        Long snoozedVersionCode;
        long snoozedUntil;

        PersistedState copy()
        {
            PersistedState c = new PersistedState();
            c.scope = scope;
            c.checkpoint = checkpoint;
            c.lastAutomaticAt = lastAutomaticAt;
            c.lastCheckAt = lastCheckAt;
            c.promptedVersionCode = promptedVersionCode;
            c.ignoredVersionCode = ignoredVersionCode;
            c.snoozedVersionCode = snoozedVersionCode;
            c.snoozedUntil = snoozedUntil;
            return c;
        }
    }

    private static final class ActiveOffer
    {
        final Release release;
        final long expiresAtMs;
        final int generation;

        ActiveOffer(Release release, long expiresAtMs, int generation)
        {
            this.release = release;
            this.expiresAtMs = expiresAtMs;
            this.generation = generation;
        }
    }

    public static final class Flight
    {
        final int generation;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        volatile boolean manual;

        Flight(int generation, boolean manual)
        {
            this.generation = generation;
            this.manual = manual;
        }
    }

    private final Config config;
    private final Device device;
    private final Store store;
    private final Fetcher fetcher;
    private final Clock clock;
    private final int timeoutMs;
    private final String scope;

    private final Object lock = new Object();
    private boolean foreground = false;
    private boolean canPrompt = false;
    private boolean disposed = false;
    private int generation = 0;
    private Flight inFlight = null;
    private ActiveOffer currentOffer = null;
    private boolean offerOpen = false;
    private int foregroundRetries = 0;

    public HaokeUpdateClient(Config config, Device device, Store store, Fetcher fetcher,
                             Clock clock, int timeoutMs)
    {
        HaokeUpdateValidator.validateConfig(config, device);
        if (store == null)
        {
            throw new HaokeUpdateError("STORAGE_REQUIRED");
        }
        if (fetcher == null || timeoutMs < 1 || timeoutMs > HaokeUpdateTransport.DEFAULT_TIMEOUT_MS)
        {
            throw new HaokeUpdateError("INVALID_TRANSPORT");
        }
        this.config = config;
        this.device = device;
        this.store = store;
        this.fetcher = fetcher;
        this.clock = clock != null ? clock : System::currentTimeMillis;
        this.timeoutMs = timeoutMs;
        this.scope = HaokeUpdateValidator.computeScope(config);
    }

    public String getScope()
    {
        return scope;
    }

    public Config getConfig()
    {
        return config;
    }

    public void setLifecycle(boolean nextForeground, boolean nextCanPrompt)
    {
        synchronized (lock)
        {
            if (!foreground && nextForeground)
            {
                foregroundRetries = 0;
                offerOpen = false;
            }
            if (nextForeground != foreground || nextCanPrompt != canPrompt)
            {
                cancelLocked();
            }
            foreground = nextForeground;
            canPrompt = nextCanPrompt;
        }
    }

    public boolean isEligibleForAutomatic()
    {
        synchronized (lock)
        {
            return !disposed && foreground && canPrompt && !offerOpen;
        }
    }

    public void cancel()
    {
        synchronized (lock)
        {
            cancelLocked();
        }
    }

    public void dispose()
    {
        synchronized (lock)
        {
            cancelLocked();
            disposed = true;
        }
    }

    private void cancelLocked()
    {
        generation++;
        if (inFlight != null)
        {
            inFlight.cancelled.set(true);
            inFlight = null;
        }
        currentOffer = null;
    }

    /**
     * Begins a single-flight check or promotes an existing in-flight check to manual.
     * Returns null if a flight is already running (caller should share/wait on existing flight).
     */
    public Flight beginOrPromoteFlight(boolean manual)
    {
        synchronized (lock)
        {
            if (disposed || !foreground || !canPrompt)
            {
                return null;
            }
            if (inFlight != null)
            {
                if (manual)
                {
                    inFlight.manual = true;
                }
                return null;
            }
            currentOffer = null;
            Flight flight = new Flight(generation, manual);
            inFlight = flight;
            return flight;
        }
    }

    /**
     * Executes a full synchronous check (network + cryptographic verify + state persistence).
     * Call on a background thread in Android, or directly in deterministic unit tests.
     */
    public CheckResult checkBlocking(boolean manual)
    {
        Flight flight;
        synchronized (lock)
        {
            if (disposed)
            {
                return CheckResult.simple(ResultKind.DISPOSED);
            }
            if (!foreground || !canPrompt)
            {
                return CheckResult.simple(ResultKind.DEFERRED);
            }
            if (inFlight != null)
            {
                if (manual)
                {
                    inFlight.manual = true;
                }
                return CheckResult.simple(ResultKind.DEFERRED);
            }
            currentOffer = null;
            flight = new Flight(generation, manual);
            inFlight = flight;
        }
        return executeFlight(flight);
    }

    public CheckResult executeFlight(Flight flight)
    {
        try
        {
            // Step 1: Debounce check & lastCheckAt write
            synchronized (lock)
            {
                if (!isCurrentLocked(flight))
                {
                    return CheckResult.simple(ResultKind.CANCELLED);
                }
                PersistedState state = readStateLocked();
                long now = clock.nowMs();
                if (!flight.manual && state.lastCheckAt != null)
                {
                    long elapsed = now - state.lastCheckAt;
                    if (elapsed >= 0L && elapsed < HaokeUpdateValidator.AUTOMATIC_INTERVAL_MS)
                    {
                        return CheckResult.throttled(HaokeUpdateValidator.AUTOMATIC_INTERVAL_MS - elapsed);
                    }
                }
                state.lastCheckAt = now;
                saveStateLocked(state);
            }

            // Step 2: Network fetch (outside lock so lifecycle cancel is instant)
            String feedUrl = HaokeUpdateValidator.updateFeedUrl(config);
            String envelopeText = fetcher.fetch(feedUrl, timeoutMs, flight.cancelled);

            // Step 3: Cryptographic verification & schema validation (outside lock)
            VerificationResult receipt = HaokeUpdateValidator.verifyEnvelope(
                    envelopeText, config, device, null, clock.nowMs());

            // Step 4: Re-check expiry, monotonic checkpoint & suppression under lock
            boolean suppressed;
            synchronized (lock)
            {
                if (!isCurrentLocked(flight))
                {
                    return CheckResult.simple(ResultKind.CANCELLED);
                }
                long now = clock.nowMs();
                if (receipt.expiresAtMs <= now)
                {
                    throw new HaokeUpdateError("EXPIRED_OR_FUTURE");
                }
                PersistedState state = readStateLocked();
                state.checkpoint = HaokeUpdateValidator.acceptCheckpoint(
                        receipt.revision, receipt.release, receipt.checkpoint.digest, state.checkpoint);
                saveStateLocked(state);
                suppressed = receipt.release != null && isSuppressed(state, receipt.release.versionCode, now);
            }

            if (receipt.availability != Availability.AVAILABLE)
            {
                return CheckResult.simple(mapAvailability(receipt.availability));
            }
            if (!flight.manual && suppressed)
            {
                return CheckResult.simple(ResultKind.SUPPRESSED);
            }
            synchronized (lock)
            {
                if (!isCurrentLocked(flight))
                {
                    return CheckResult.simple(ResultKind.CANCELLED);
                }
                currentOffer = new ActiveOffer(receipt.release, receipt.expiresAtMs, flight.generation);
                return CheckResult.available(receipt.release);
            }
        }
        catch (HaokeUpdateError e)
        {
            synchronized (lock)
            {
                if (inFlight == flight)
                {
                    currentOffer = null;
                }
                if (!isCurrentLocked(flight) || flight.cancelled.get())
                {
                    return CheckResult.simple(ResultKind.CANCELLED);
                }
                return CheckResult.error(flight.manual, e.code);
            }
        }
        catch (RuntimeException e)
        {
            synchronized (lock)
            {
                if (inFlight == flight)
                {
                    currentOffer = null;
                }
                if (!isCurrentLocked(flight) || flight.cancelled.get())
                {
                    return CheckResult.simple(ResultKind.CANCELLED);
                }
                return CheckResult.error(flight.manual, "UNAVAILABLE");
            }
        }
        finally
        {
            synchronized (lock)
            {
                if (inFlight == flight)
                {
                    inFlight = null;
                }
            }
        }
    }

    /**
     * Computes bounded foreground retry delay (>0) if an automatic check hit a transient error or debounce,
     * or returns -1 when retries are exhausted / ineligible.
     */
    public long nextBoundedRetryDelayMs(CheckResult result, boolean manual)
    {
        synchronized (lock)
        {
            if (disposed || !foreground || !canPrompt || offerOpen || manual)
            {
                return -1L;
            }
            if (foregroundRetries >= MAX_FOREGROUND_RETRIES)
            {
                return -1L;
            }
            boolean retryable = result.kind == ResultKind.SILENT_ERROR
                    || (result.kind == ResultKind.THROTTLED && result.retryAfterMs > 0L);
            if (!retryable)
            {
                return -1L;
            }
            long base = foregroundRetries == 0 ? RETRY_FIRST_DELAY_MS : RETRY_SECOND_DELAY_MS;
            foregroundRetries++;
            return Math.max(result.retryAfterMs, base);
        }
    }

    /**
     * Synchronous UI presentation boundary. Persists promptedVersionCode BEFORE showing modal;
     * fails closed if storage fails or route became unsafe, rolling back if show() throws.
     */
    public boolean present(OfferPresenter presenter, boolean manual)
    {
        synchronized (lock)
        {
            ActiveOffer offer = requireValidOfferLocked();
            long now = clock.nowMs();
            PersistedState state = readStateLocked();
            if (!manual && isSuppressed(state, offer.release.versionCode, now))
            {
                return false;
            }
            PersistedState previous = state.copy();
            state.promptedVersionCode = offer.release.versionCode;
            state.snoozedVersionCode = null;
            state.snoozedUntil = 0L;
            saveStateLocked(state);

            if (!isOfferStillValidLocked(offer))
            {
                trySaveRollbackLocked(previous);
                return false;
            }
            try
            {
                offerOpen = true;
                presenter.show(offer.release);
                return true;
            }
            catch (RuntimeException e)
            {
                offerOpen = false;
                trySaveRollbackLocked(previous);
                throw e;
            }
        }
    }

    public void markDismissed()
    {
        synchronized (lock)
        {
            offerOpen = false;
        }
    }

    public void ignore()
    {
        synchronized (lock)
        {
            ActiveOffer offer = requireValidOfferLocked();
            PersistedState state = readStateLocked();
            state.ignoredVersionCode = offer.release.versionCode;
            saveStateLocked(state);
            if (currentOffer == offer)
            {
                currentOffer = null;
            }
            offerOpen = false;
        }
    }

    public void later()
    {
        synchronized (lock)
        {
            ActiveOffer offer = requireValidOfferLocked();
            PersistedState state = readStateLocked();
            state.snoozedVersionCode = offer.release.versionCode;
            state.snoozedUntil = clock.nowMs() + HaokeUpdateValidator.DAY_MS;
            saveStateLocked(state);
            if (currentOffer == offer)
            {
                currentOffer = null;
            }
            offerOpen = false;
        }
    }

    public void openFromUserGesture(UrlOpener opener, boolean showVersionPage)
    {
        if (opener == null)
        {
            throw new HaokeUpdateError("OPEN_HANDLER_REQUIRED");
        }
        String url;
        synchronized (lock)
        {
            ActiveOffer offer = requireValidOfferLocked();
            url = showVersionPage ? offer.release.pageUrl : offer.release.actionUrl;
        }
        opener.openExternal(url);
    }

    private boolean isCurrentLocked(Flight flight)
    {
        return !disposed && foreground && canPrompt
                && flight.generation == generation
                && !flight.cancelled.get();
    }

    private ActiveOffer requireValidOfferLocked()
    {
        if (currentOffer == null || !isOfferStillValidLocked(currentOffer))
        {
            throw new HaokeUpdateError("NO_CURRENT_OFFER");
        }
        return currentOffer;
    }

    private boolean isOfferStillValidLocked(ActiveOffer offer)
    {
        return currentOffer == offer
                && !disposed
                && foreground
                && canPrompt
                && offer.generation == generation
                && offer.expiresAtMs > clock.nowMs();
    }

    private boolean isSuppressed(PersistedState state, long versionCode, long now)
    {
        if (state.ignoredVersionCode != null && state.ignoredVersionCode == versionCode)
        {
            return true;
        }
        if (state.snoozedVersionCode == null || state.snoozedVersionCode == versionCode)
        {
            if (state.snoozedUntil > now)
            {
                return true;
            }
            if (state.snoozedVersionCode != null && state.snoozedVersionCode == versionCode
                    && state.snoozedUntil > 0L)
            {
                return false;
            }
        }
        return state.promptedVersionCode != null && state.promptedVersionCode == versionCode;
    }

    private static ResultKind mapAvailability(Availability a)
    {
        switch (a)
        {
            case NONE:
                return ResultKind.NONE;
            case WITHDRAWN:
                return ResultKind.WITHDRAWN;
            case CURRENT:
                return ResultKind.CURRENT;
            case INCOMPATIBLE:
                return ResultKind.INCOMPATIBLE;
            case AVAILABLE:
                return ResultKind.AVAILABLE;
            default:
                return ResultKind.NONE;
        }
    }

    private PersistedState readStateLocked()
    {
        String raw = store.load(scope);
        if (raw == null || raw.isEmpty())
        {
            PersistedState empty = new PersistedState();
            empty.scope = scope;
            empty.snoozedUntil = 0L;
            return empty;
        }
        Map<String, Object> obj;
        try
        {
            obj = StrictJson.parseObject(raw);
        }
        catch (IllegalArgumentException e)
        {
            throw new HaokeUpdateError("INVALID_STORED_STATE");
        }
        Object savedScope = obj.get("scope");
        if (!scope.equals(savedScope))
        {
            throw new HaokeUpdateError("INVALID_STORED_STATE");
        }

        PersistedState state = new PersistedState();
        state.scope = scope;
        state.lastAutomaticAt = optionalNonNegLong(obj.get("lastAutomaticAt"));
        state.lastCheckAt = optionalNonNegLong(obj.get("lastCheckAt"));
        // Migrate legacy lastAutomaticAt without clearing checkpoint or user choices.
        if (state.lastCheckAt == null && state.lastAutomaticAt != null)
        {
            state.lastCheckAt = state.lastAutomaticAt;
            state.lastAutomaticAt = null;
        }
        state.promptedVersionCode = optionalNonNegLong(obj.get("promptedVersionCode"));
        state.ignoredVersionCode = optionalNonNegLong(obj.get("ignoredVersionCode"));
        state.snoozedVersionCode = optionalNonNegLong(obj.get("snoozedVersionCode"));
        Long snoozedUntil = optionalNonNegLong(obj.get("snoozedUntil"));
        state.snoozedUntil = snoozedUntil != null ? snoozedUntil : 0L;

        Object rawCp = obj.get("checkpoint");
        if (rawCp != null)
        {
            if (!(rawCp instanceof Map))
            {
                throw new HaokeUpdateError("INVALID_STORED_STATE");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> cp = (Map<String, Object>) rawCp;
            Long rev = optionalNonNegLong(cp.get("revision"));
            Long maxVer = optionalNonNegLong(cp.get("maxVersionCode"));
            Object dig = cp.get("digest");
            if (rev == null || maxVer == null || !(dig instanceof String)
                    || !((String) dig).matches("^[a-f0-9]{64}$"))
            {
                throw new HaokeUpdateError("INVALID_STORED_STATE");
            }
            state.checkpoint = new Checkpoint(rev, (String) dig, maxVer);
        }
        return state;
    }

    private void saveStateLocked(PersistedState state)
    {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("scope", state.scope);
        if (state.checkpoint != null)
        {
            Map<String, Object> cp = new LinkedHashMap<>();
            cp.put("revision", state.checkpoint.revision);
            cp.put("digest", state.checkpoint.digest);
            cp.put("maxVersionCode", state.checkpoint.maxVersionCode);
            obj.put("checkpoint", cp);
        }
        else
        {
            obj.put("checkpoint", null);
        }
        obj.put("lastAutomaticAt", null);
        if (state.lastCheckAt != null)
        {
            obj.put("lastCheckAt", state.lastCheckAt);
        }
        if (state.promptedVersionCode != null)
        {
            obj.put("promptedVersionCode", state.promptedVersionCode);
        }
        obj.put("ignoredVersionCode", state.ignoredVersionCode);
        if (state.snoozedVersionCode != null)
        {
            obj.put("snoozedVersionCode", state.snoozedVersionCode);
        }
        obj.put("snoozedUntil", state.snoozedUntil);
        store.save(scope, StrictJson.canonicalize(obj));
    }

    private void trySaveRollbackLocked(PersistedState previous)
    {
        try
        {
            saveStateLocked(previous);
        }
        catch (RuntimeException ignored)
        {
            // Preserve fail-closed original failure without masking it.
        }
    }

    private static Long optionalNonNegLong(Object value)
    {
        if (value == null)
        {
            return null;
        }
        if (!(value instanceof Long) && !(value instanceof Integer))
        {
            throw new HaokeUpdateError("INVALID_STORED_STATE");
        }
        long v = ((Number) value).longValue();
        if (v < 0L)
        {
            throw new HaokeUpdateError("INVALID_STORED_STATE");
        }
        return v;
    }
}

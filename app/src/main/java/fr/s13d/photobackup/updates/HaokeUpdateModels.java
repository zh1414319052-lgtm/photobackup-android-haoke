/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable data models for Haoke signed client updates v2 (Android).
 */
public final class HaokeUpdateModels
{
    private HaokeUpdateModels()
    {
    }

    public static final class Config
    {
        public final String softwareId;
        public final String applicationId;
        public final String platform;
        public final String channel;
        public final String certificateSha256;
        public final Map<String, String> publicKeys;

        public Config(String softwareId, String applicationId, String channel,
                      String certificateSha256, Map<String, String> publicKeys)
        {
            this.softwareId = softwareId;
            this.applicationId = applicationId;
            this.platform = "Android";
            this.channel = channel;
            this.certificateSha256 = certificateSha256;
            this.publicKeys = publicKeys == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(publicKeys));
        }

        public Map<String, Object> identityMap()
        {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("kind", "android");
            map.put("certificateSha256", certificateSha256);
            return map;
        }
    }

    public static final class Device
    {
        public final long versionCode;
        public final String osVersion;
        public final String architecture;

        public Device(long versionCode, String osVersion, String architecture)
        {
            this.versionCode = versionCode;
            this.osVersion = osVersion;
            this.architecture = architecture;
        }
    }

    public static final class Checkpoint
    {
        public final long revision;
        public final String digest;
        public final long maxVersionCode;

        public Checkpoint(long revision, String digest, long maxVersionCode)
        {
            this.revision = revision;
            this.digest = digest;
            this.maxVersionCode = maxVersionCode;
        }
    }

    public static final class Release
    {
        public final String releaseId;
        public final String softwareId;
        public final long versionCode;
        public final String versionName;
        public final String publishedAt;
        public final String notesZh;
        public final String notesEn;
        public final String pageUrl;
        public final String distribution;
        public final String sha256;
        public final long sizeBytes;
        public final String minOS;
        public final List<String> architectures;
        public final String actionUrl;

        public Release(String releaseId, String softwareId, long versionCode, String versionName,
                       String publishedAt, String notesZh, String notesEn, String pageUrl,
                       String distribution, String sha256, long sizeBytes, String minOS,
                       List<String> architectures, String actionUrl)
        {
            this.releaseId = releaseId;
            this.softwareId = softwareId;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.publishedAt = publishedAt;
            this.notesZh = notesZh;
            this.notesEn = notesEn;
            this.pageUrl = pageUrl;
            this.distribution = distribution;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
            this.minOS = minOS;
            this.architectures = Collections.unmodifiableList(architectures);
            this.actionUrl = actionUrl;
        }
    }

    public enum Availability
    {
        NONE,
        WITHDRAWN,
        CURRENT,
        INCOMPATIBLE,
        AVAILABLE
    }

    public static final class VerificationResult
    {
        public final long revision;
        public final long issuedAtMs;
        public final long expiresAtMs;
        public final String status;
        public final Availability availability;
        public final Release release;
        public final Checkpoint checkpoint;

        public VerificationResult(long revision, long issuedAtMs, long expiresAtMs, String status,
                                  Availability availability, Release release, Checkpoint checkpoint)
        {
            this.revision = revision;
            this.issuedAtMs = issuedAtMs;
            this.expiresAtMs = expiresAtMs;
            this.status = status;
            this.availability = availability;
            this.release = release;
            this.checkpoint = checkpoint;
        }
    }

    public enum ResultKind
    {
        AVAILABLE,
        CURRENT,
        INCOMPATIBLE,
        NONE,
        WITHDRAWN,
        THROTTLED,
        SUPPRESSED,
        DEFERRED,
        CANCELLED,
        DISPOSED,
        ERROR,
        SILENT_ERROR
    }

    public static final class CheckResult
    {
        public final ResultKind kind;
        public final Release release;
        public final String errorCode;
        public final long retryAfterMs;

        public CheckResult(ResultKind kind, Release release, String errorCode, long retryAfterMs)
        {
            this.kind = kind;
            this.release = release;
            this.errorCode = errorCode;
            this.retryAfterMs = retryAfterMs;
        }

        public static CheckResult simple(ResultKind kind)
        {
            return new CheckResult(kind, null, null, 0L);
        }

        public static CheckResult throttled(long retryAfterMs)
        {
            return new CheckResult(ResultKind.THROTTLED, null, null, Math.max(0L, retryAfterMs));
        }

        public static CheckResult available(Release release)
        {
            return new CheckResult(ResultKind.AVAILABLE, release, null, 0L);
        }

        public static CheckResult error(boolean manual, String code)
        {
            return new CheckResult(manual ? ResultKind.ERROR : ResultKind.SILENT_ERROR, null, code, 0L);
        }
    }
}

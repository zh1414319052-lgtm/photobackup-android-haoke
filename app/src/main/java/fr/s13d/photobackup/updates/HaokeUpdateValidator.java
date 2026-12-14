/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import fr.s13d.photobackup.updates.HaokeUpdateModels.Availability;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Checkpoint;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Config;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Device;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.updates.HaokeUpdateModels.VerificationResult;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Strict Android v2 envelope/payload validator matching haoke-updates.mjs semantics.
 * Works identically on Android API 21+ and standard JVM unit tests.
 */
public final class HaokeUpdateValidator
{
    public static final long DAY_MS = 86_400_000L;
    public static final long AUTOMATIC_INTERVAL_MS = 60_000L;
    public static final int MAX_ENVELOPE_BYTES = 65_536;
    public static final int MAX_PAYLOAD_BYTES = 32_768;
    public static final long CLOCK_SKEW_MS = 300_000L;

    private static final Set<String> ANDROID_ARCHS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("arm64-v8a", "armeabi-v7a", "x86", "x86_64")));
    private static final Pattern ID_RE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$");
    private static final Pattern ANDROID_APP_ID_RE =
            Pattern.compile("^[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)+$");
    private static final Pattern HEX64_RE = Pattern.compile("^[a-f0-9]{64}$");
    private static final Pattern ANDROID_OS_RE = Pattern.compile("^\\d{1,3}$");
    private static final Pattern ISO_UTC_MS_RE =
            Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})Z$");
    private static final Pattern BASE64_RE =
            Pattern.compile("^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$");

    private static final char[] B64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] B64_REVERSE = new int[128];

    static
    {
        Arrays.fill(B64_REVERSE, -1);
        for (int i = 0; i < B64_ALPHABET.length; i++)
        {
            B64_REVERSE[B64_ALPHABET[i]] = i;
        }
    }

    private HaokeUpdateValidator()
    {
    }

    public static String updateFeedUrl(Config config)
    {
        return "https://haoke.org/api/client-updates/v2/Android/"
                + urlEncodeSegment(config.applicationId) + "/" + config.channel;
    }

    public static String expectedPageUrl(Config config, String releaseId)
    {
        return "https://haoke.org/software/" + urlEncodeSegment(config.softwareId)
                + "/releases/v2/Android/" + config.channel + "/" + urlEncodeSegment(releaseId);
    }

    public static String expectedActionUrl(Config config, String releaseId)
    {
        return "https://haoke.org/api/client-updates/v2/releases/"
                + urlEncodeSegment(config.softwareId) + "/Android/" + config.channel + "/"
                + urlEncodeSegment(releaseId) + "/download";
    }

    public static void validateConfig(Config config, Device device)
    {
        require(config != null
                        && config.softwareId != null && ID_RE.matcher(config.softwareId).matches()
                        && config.applicationId != null && config.applicationId.length() <= 128
                        && ANDROID_APP_ID_RE.matcher(config.applicationId).matches()
                        && "Android".equals(config.platform)
                        && ("stable".equals(config.channel) || "qa".equals(config.channel)),
                "INVALID_CONFIGURATION");
        require(config.certificateSha256 != null && HEX64_RE.matcher(config.certificateSha256).matches(),
                "INVALID_IDENTITY");
        require(config.publicKeys != null && !config.publicKeys.isEmpty(), "MISSING_PIN");
        for (Map.Entry<String, String> entry : config.publicKeys.entrySet())
        {
            require(entry.getKey() != null && !entry.getKey().isEmpty(), "MISSING_PIN");
            decodeBase64Strict(entry.getValue(), 32, 32);
        }
        require(device != null
                        && device.versionCode >= 0
                        && device.architecture != null && ANDROID_ARCHS.contains(device.architecture)
                        && device.osVersion != null && ANDROID_OS_RE.matcher(device.osVersion).matches(),
                "INVALID_DEVICE");
    }

    public static VerificationResult verifyEnvelope(String envelopeText, Config config, Device device,
                                                    Checkpoint checkpoint, long nowMs)
    {
        validateConfig(config, device);
        require(envelopeText != null, "INVALID_ENVELOPE");
        byte[] envelopeUtf8 = envelopeText.getBytes(StandardCharsets.UTF_8);
        require(envelopeUtf8.length <= MAX_ENVELOPE_BYTES, "INVALID_ENVELOPE");

        Map<String, Object> envelope;
        try
        {
            envelope = StrictJson.parseObject(envelopeText);
        }
        catch (IllegalArgumentException e)
        {
            throw new HaokeUpdateError("INVALID_ENVELOPE");
        }

        requireExactKeys(envelope, "algorithm", "keyId", "payload", "signature");
        String algorithm = asString(envelope.get("algorithm"));
        String keyId = asString(envelope.get("keyId"));
        require("Ed25519".equals(algorithm) && keyId != null && config.publicKeys.containsKey(keyId),
                "UNTRUSTED_KEY");

        byte[] payloadBytes = decodeBase64Strict(asString(envelope.get("payload")), -1, MAX_PAYLOAD_BYTES);
        byte[] signatureBytes = decodeBase64Strict(asString(envelope.get("signature")), 64, 64);
        byte[] pinnedKeyBytes = decodeBase64Strict(config.publicKeys.get(keyId), 32, 32);

        boolean verified;
        try
        {
            verified = Ed25519Verifier.verify(pinnedKeyBytes, payloadBytes, signatureBytes);
        }
        catch (RuntimeException e)
        {
            throw new HaokeUpdateError("CRYPTO_UNAVAILABLE");
        }
        require(verified, "INVALID_SIGNATURE");

        // Decode UTF-8 strictly ONLY AFTER exact payload byte signature is verified.
        String payloadText = decodeUtf8Strict(payloadBytes);
        Map<String, Object> payload;
        try
        {
            payload = StrictJson.parseObject(payloadText);
        }
        catch (IllegalArgumentException e)
        {
            throw new HaokeUpdateError("INVALID_PAYLOAD");
        }

        requireExactKeys(payload,
                "schemaVersion", "platform", "softwareId", "applicationId", "channel",
                "identity", "revision", "issuedAt", "expiresAt", "status", "release");

        long schemaVersion = requireNonNegInt(payload.get("schemaVersion"), "UNKNOWN_SCHEMA");
        require(schemaVersion == 2L, "UNKNOWN_SCHEMA");

        require(config.softwareId.equals(asString(payload.get("softwareId")))
                        && config.applicationId.equals(asString(payload.get("applicationId")))
                        && config.platform.equals(asString(payload.get("platform")))
                        && config.channel.equals(asString(payload.get("channel"))),
                "IDENTITY_MISMATCH");

        Map<String, Object> identity = asObject(payload.get("identity"));
        require(identity != null, "INVALID_IDENTITY");
        requireExactKeys(identity, "kind", "certificateSha256");
        String idKind = asString(identity.get("kind"));
        String idCert = asString(identity.get("certificateSha256"));
        require("android".equals(idKind) && idCert != null && HEX64_RE.matcher(idCert).matches(),
                "INVALID_IDENTITY");
        require(config.certificateSha256.equals(idCert), "IDENTITY_MISMATCH");

        long revision = requireNonNegInt(payload.get("revision"), "INVALID_STATE");
        String status = asString(payload.get("status"));
        require("none".equals(status) || "published".equals(status) || "withdrawn".equals(status),
                "INVALID_STATE");

        long issuedAtMs = parseUtcIsoMillis(asString(payload.get("issuedAt")));
        long expiresAtMs = parseUtcIsoMillis(asString(payload.get("expiresAt")));
        require(issuedAtMs <= nowMs + CLOCK_SKEW_MS
                        && expiresAtMs > nowMs
                        && expiresAtMs > issuedAtMs
                        && (expiresAtMs - issuedAtMs) <= 2L * DAY_MS,
                "EXPIRED_OR_FUTURE");

        Availability availability;
        Release parsedRelease = null;
        Object rawRelease = payload.get("release");
        if (!"published".equals(status))
        {
            require(rawRelease == null && ("none".equals(status) ? revision == 0L : revision > 0L),
                    "INVALID_STATE");
            availability = "none".equals(status) ? Availability.NONE : Availability.WITHDRAWN;
        }
        else
        {
            require(revision > 0L, "INVALID_STATE");
            Map<String, Object> rel = asObject(rawRelease);
            require(rel != null, "INVALID_RELEASE");
            requireExactKeys(rel,
                    "releaseId", "softwareId", "versionCode", "versionName",
                    "publishedAt", "notes", "pageUrl", "artifact");

            String releaseId = asString(rel.get("releaseId"));
            String relSoftwareId = asString(rel.get("softwareId"));
            long versionCode = requireIntMin(rel.get("versionCode"), 1L, "INVALID_RELEASE");
            String versionName = asString(rel.get("versionName"));
            require(releaseId != null && ID_RE.matcher(releaseId).matches()
                            && config.softwareId.equals(relSoftwareId)
                            && isSafePlainText(versionName, 80) && !versionName.trim().isEmpty(),
                    "INVALID_RELEASE");

            String publishedAt = asString(rel.get("publishedAt"));
            long publishedAtMs = parseUtcIsoMillis(publishedAt);
            require(publishedAtMs <= issuedAtMs + CLOCK_SKEW_MS, "INVALID_TIME");

            Map<String, Object> notes = asObject(rel.get("notes"));
            require(notes != null, "INVALID_NOTES");
            requireExactKeys(notes, "zh", "en");
            String notesZh = asString(notes.get("zh"));
            String notesEn = asString(notes.get("en"));
            require(isSafePlainText(notesZh, 4000) && isSafePlainText(notesEn, 4000), "INVALID_NOTES");

            Map<String, Object> artifact = asObject(rel.get("artifact"));
            require(artifact != null, "INVALID_ARTIFACT");
            requireExactKeys(artifact,
                    "distribution", "sha256", "sizeBytes", "minOS", "architectures", "actionUrl");

            String pageUrl = asString(rel.get("pageUrl"));
            String actionUrl = asString(artifact.get("actionUrl"));
            require(expectedPageUrl(config, releaseId).equals(pageUrl)
                            && expectedActionUrl(config, releaseId).equals(actionUrl),
                    "UNTRUSTED_URL");

            String distribution = asString(artifact.get("distribution"));
            require("direct".equals(distribution), "DISTRIBUTION_MISMATCH");

            String artifactSha256 = asString(artifact.get("sha256"));
            long sizeBytes = requireIntMin(artifact.get("sizeBytes"), 1L, "INVALID_ARTIFACT");
            require(artifactSha256 != null && HEX64_RE.matcher(artifactSha256).matches(),
                    "INVALID_ARTIFACT");

            String minOS = asString(artifact.get("minOS"));
            require(minOS != null && ANDROID_OS_RE.matcher(minOS).matches(), "INVALID_OS_VERSION");

            List<String> archList = parseUniqueAndroidArchs(artifact.get("architectures"));
            parsedRelease = new Release(
                    releaseId, relSoftwareId, versionCode, versionName, publishedAt,
                    notesZh, notesEn, pageUrl, distribution, artifactSha256, sizeBytes,
                    minOS, archList, actionUrl);

            int deviceApi = Integer.parseInt(device.osVersion);
            int minApi = Integer.parseInt(minOS);
            if (versionCode <= device.versionCode)
            {
                availability = Availability.CURRENT;
            }
            else if (!archList.contains(device.architecture) || deviceApi < minApi)
            {
                availability = Availability.INCOMPATIBLE;
            }
            else
            {
                availability = Availability.AVAILABLE;
            }
        }

        // Canonical business-field SHA-256 excludes only issuedAt and expiresAt so hourly renewal works.
        Map<String, Object> business = new LinkedHashMap<>(payload);
        business.remove("issuedAt");
        business.remove("expiresAt");
        String digest = sha256Hex(StrictJson.canonicalize(business).getBytes(StandardCharsets.UTF_8));
        Checkpoint nextCheckpoint = acceptCheckpoint(revision, parsedRelease, digest, checkpoint);

        return new VerificationResult(
                revision, issuedAtMs, expiresAtMs, status, availability, parsedRelease, nextCheckpoint);
    }

    public static Checkpoint acceptCheckpoint(long revision, Release release, String digest, Checkpoint previous)
    {
        if (previous != null)
        {
            require(previous.revision >= 0L
                            && previous.digest != null && HEX64_RE.matcher(previous.digest).matches()
                            && previous.maxVersionCode >= 0L,
                    "INVALID_CHECKPOINT");
            require(revision >= previous.revision, "REVISION_ROLLBACK");
            require(revision != previous.revision || digest.equals(previous.digest),
                    "REVISION_CONTENT_CHANGED");
            if (release != null)
            {
                require(release.versionCode >= previous.maxVersionCode, "VERSION_ROLLBACK");
            }
        }
        long maxVer = previous != null ? previous.maxVersionCode : 0L;
        if (release != null && release.versionCode > maxVer)
        {
            maxVer = release.versionCode;
        }
        return new Checkpoint(revision, digest, maxVer);
    }

    public static String computeScope(Config config)
    {
        Map<String, Object> scopeObj = new LinkedHashMap<>();
        scopeObj.put("softwareId", config.softwareId);
        scopeObj.put("applicationId", config.applicationId);
        scopeObj.put("platform", config.platform);
        scopeObj.put("channel", config.channel);
        scopeObj.put("identity", config.identityMap());
        return "haoke-updates:v2:" + StrictJson.canonicalize(scopeObj);
    }

    public static byte[] decodeBase64Strict(String value, int exactLen, int maxLen)
    {
        int maxEncoded = ((maxLen + 2) / 3) * 4;
        require(value != null && value.length() <= maxEncoded && BASE64_RE.matcher(value).matches(),
                "INVALID_BASE64");
        if (value.isEmpty())
        {
            require(exactLen <= 0, "INVALID_BASE64");
            return new byte[0];
        }
        int pad = 0;
        if (value.endsWith("=="))
        {
            pad = 2;
        }
        else if (value.endsWith("="))
        {
            pad = 1;
        }
        int outLen = (value.length() / 4) * 3 - pad;
        require(outLen <= maxLen && (exactLen <= 0 || outLen == exactLen), "INVALID_BASE64");

        byte[] out = new byte[outLen];
        int outIdx = 0;
        int len = value.length();
        for (int i = 0; i < len; i += 4)
        {
            int c0 = b64Val(value.charAt(i));
            int c1 = b64Val(value.charAt(i + 1));
            char ch2 = value.charAt(i + 2);
            char ch3 = value.charAt(i + 3);
            int c2 = ch2 == '=' ? 0 : b64Val(ch2);
            int c3 = ch3 == '=' ? 0 : b64Val(ch3);
            int triple = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
            out[outIdx++] = (byte) ((triple >>> 16) & 0xFF);
            if (ch2 != '=')
            {
                out[outIdx++] = (byte) ((triple >>> 8) & 0xFF);
            }
            if (ch3 != '=')
            {
                out[outIdx++] = (byte) (triple & 0xFF);
            }
        }
        // Canonical re-encode check rejects non-zero trailing pad bits.
        require(encodeBase64(out).equals(value), "INVALID_BASE64");
        return out;
    }

    public static String encodeBase64(byte[] bytes)
    {
        if (bytes.length == 0)
        {
            return "";
        }
        StringBuilder sb = new StringBuilder(((bytes.length + 2) / 3) * 4);
        int i = 0;
        while (i < bytes.length)
        {
            int b0 = bytes[i++] & 0xFF;
            boolean has1 = i < bytes.length;
            int b1 = has1 ? (bytes[i++] & 0xFF) : 0;
            boolean has2 = i < bytes.length;
            int b2 = has2 ? (bytes[i++] & 0xFF) : 0;

            int triple = (b0 << 16) | (b1 << 8) | b2;
            sb.append(B64_ALPHABET[(triple >>> 18) & 0x3F]);
            sb.append(B64_ALPHABET[(triple >>> 12) & 0x3F]);
            sb.append(has1 ? B64_ALPHABET[(triple >>> 6) & 0x3F] : '=');
            sb.append(has2 ? B64_ALPHABET[triple & 0x3F] : '=');
        }
        return sb.toString();
    }

    public static long parseUtcIsoMillis(String value)
    {
        require(value != null, "INVALID_TIME");
        Matcher m = ISO_UTC_MS_RE.matcher(value);
        require(m.matches(), "INVALID_TIME");
        int year = Integer.parseInt(m.group(1));
        int month = Integer.parseInt(m.group(2));
        int day = Integer.parseInt(m.group(3));
        int hour = Integer.parseInt(m.group(4));
        int minute = Integer.parseInt(m.group(5));
        int second = Integer.parseInt(m.group(6));
        int millis = Integer.parseInt(m.group(7));

        GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        cal.setGregorianChange(new java.util.Date(Long.MIN_VALUE));
        cal.setLenient(false);
        cal.clear();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month - 1);
        cal.set(Calendar.DAY_OF_MONTH, day);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, second);
        cal.set(Calendar.MILLISECOND, millis);
        long ms;
        try
        {
            ms = cal.getTimeInMillis();
        }
        catch (IllegalArgumentException e)
        {
            throw new HaokeUpdateError("INVALID_TIME");
        }
        String roundTrip = String.format(Locale.US, "%04d-%02d-%02dT%02d:%02d:%02d.%03dZ",
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                cal.get(Calendar.SECOND),
                cal.get(Calendar.MILLISECOND));
        require(roundTrip.equals(value), "INVALID_TIME");
        return ms;
    }

    public static String decodeUtf8Strict(byte[] bytes)
    {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try
        {
            CharBuffer chars = decoder.decode(ByteBuffer.wrap(bytes));
            return chars.toString();
        }
        catch (CharacterCodingException e)
        {
            throw new HaokeUpdateError("INVALID_UTF8");
        }
    }

    public static String sha256Hex(byte[] data)
    {
        try
        {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest)
            {
                sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new HaokeUpdateError("CRYPTO_UNAVAILABLE");
        }
    }

    private static int b64Val(char c)
    {
        if (c >= 128 || B64_REVERSE[c] < 0)
        {
            throw new HaokeUpdateError("INVALID_BASE64");
        }
        return B64_REVERSE[c];
    }

    @SuppressWarnings("unchecked")
    private static List<String> parseUniqueAndroidArchs(Object raw)
    {
        require(raw instanceof List, "INVALID_ARCHITECTURE");
        List<Object> list = (List<Object>) raw;
        require(!list.isEmpty(), "INVALID_ARCHITECTURE");
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list)
        {
            String arch = asString(item);
            require(arch != null && ANDROID_ARCHS.contains(arch) && seen.add(arch),
                    "INVALID_ARCHITECTURE");
            out.add(arch);
        }
        return out;
    }

    private static boolean isSafePlainText(String value, int maxLen)
    {
        if (value == null || value.length() > maxLen)
        {
            return false;
        }
        for (int i = 0; i < value.length(); i++)
        {
            char c = value.charAt(i);
            if (c == '<' || c == '>' || c == 0x7F)
            {
                return false;
            }
            if (c <= 0x08 || c == 0x0B || c == 0x0C || (c >= 0x0E && c <= 0x1F))
            {
                return false;
            }
        }
        return true;
    }

    private static void requireExactKeys(Map<String, Object> map, String... expected)
    {
        require(map != null && map.size() == expected.length, "INVALID_FIELDS");
        for (String key : expected)
        {
            require(map.containsKey(key), "INVALID_FIELDS");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value)
    {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    private static String asString(Object value)
    {
        return value instanceof String ? (String) value : null;
    }

    private static long requireNonNegInt(Object value, String code)
    {
        return requireIntMin(value, 0L, code);
    }

    private static long requireIntMin(Object value, long min, String code)
    {
        require(value instanceof Long || value instanceof Integer, code);
        long v = ((Number) value).longValue();
        require(v >= min, code);
        return v;
    }

    private static void require(boolean condition, String code)
    {
        if (!condition)
        {
            throw new HaokeUpdateError(code);
        }
    }

    private static String urlEncodeSegment(String segment)
    {
        try
        {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        }
        catch (UnsupportedEncodingException e)
        {
            throw new IllegalStateException(e);
        }
    }
}

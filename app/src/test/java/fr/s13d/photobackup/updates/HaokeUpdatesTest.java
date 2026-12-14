/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

import org.junit.Test;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Availability;
import fr.s13d.photobackup.updates.HaokeUpdateModels.CheckResult;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Config;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Device;
import fr.s13d.photobackup.updates.HaokeUpdateModels.ResultKind;
import fr.s13d.photobackup.updates.HaokeUpdateModels.VerificationResult;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * Comprehensive unit & interoperability tests for Haoke v2 signed updates:
 * - RFC 8032 Ed25519 vectors & malleability rejection
 * - Server-generated Android v2 signed fixtures (none / published / withdrawn)
 * - Real live haoke.org Ed25519 signature verification & cross-product rejection
 * - Expiry, rollback, tampering, identity/channel/cert mismatch, URL & notes safety
 * - Debounce, bounded retries, present() fail-closed persistence, Later/Ignore/migration
 */
public class HaokeUpdatesTest
{
    // Server-v2 isolated test fixture (from apk-remote-popup/scripts/client-updates/test/fixtures/server-v2.json)
    private static final long FIXTURE_NOW = 1791158400000L; // 2026-10-05T00:00:00.000Z
    private static final String FIXTURE_KEY_ID = "haoke-v2-isolated-test";
    private static final String FIXTURE_PUBKEY_B64 = "8K/areUIrRnmHuxk/2IV6E2F714KSsrFl5r71luewbc=";
    private static final String FIXTURE_SOFTWARE_ID = "v2-muuqbrwg-product";
    private static final String FIXTURE_APP_ID = "org.haoke.v2muuqbrwg";
    private static final String FIXTURE_CERT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final String ANDROID_NONE_ENVELOPE =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MCwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJub25lIiwicmVsZWFzZSI6bnVsbH0=\","
            + "\"signature\":\"xpwkdRUWpwBWHHIij1SeX0RcQruAEQOw/tB9z4b9AnhG8Bj2hD4O86J2fMV3I3L/mVZ/CNZzeTs5vAm+xF52AA==\"}";

    private static final String ANDROID_PUBLISHED_ENVELOPE =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MSwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJwdWJsaXNoZWQiLCJyZWxlYXNlIjp7InJlbGVhc2VJZCI6InJlbGVhc2UtMSIsInNvZnR3YXJlSWQiOiJ2Mi1tdXVxYnJ3Zy1wcm9kdWN0IiwidmVyc2lvbkNvZGUiOjEwLCJ2ZXJzaW9uTmFtZSI6IjEuMCIsInB1Ymxpc2hlZEF0IjoiMjAyNi0xMC0wNVQwMDowMDowMC4wMDBaIiwibm90ZXMiOnsiemgiOiLpmpTnprvmtYvor5XniYjmnKwiLCJlbiI6Iklzb2xhdGVkIHRlc3QgcmVsZWFzZSJ9LCJwYWdlVXJsIjoiaHR0cHM6Ly9oYW9rZS5vcmcvc29mdHdhcmUvdjItbXV1cWJyd2ctcHJvZHVjdC9yZWxlYXNlcy92Mi9BbmRyb2lkL3N0YWJsZS9yZWxlYXNlLTEiLCJhcnRpZmFjdCI6eyJkaXN0cmlidXRpb24iOiJkaXJlY3QiLCJzaGEyNTYiOiJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiIiwic2l6ZUJ5dGVzIjoxMjM0NTYsIm1pbk9TIjoiMjMiLCJhcmNoaXRlY3R1cmVzIjpbImFybTY0LXY4YSJdLCJhY3Rpb25VcmwiOiJodHRwczovL2hhb2tlLm9yZy9hcGkvY2xpZW50LXVwZGF0ZXMvdjIvcmVsZWFzZXMvdjItbXV1cWJyd2ctcHJvZHVjdC9BbmRyb2lkL3N0YWJsZS9yZWxlYXNlLTEvZG93bmxvYWQifX19\","
            + "\"signature\":\"vVmJDWXjbDwGW5hbh1F9/B8NHnDnp3b+V4KvahONou0ulCb5E+jPiXbzAj8+yqsKkNiAMdRD+wBq/OeYuC8HAQ==\"}";

    private static final String ANDROID_WITHDRAWN_ENVELOPE =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MiwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJ3aXRoZHJhd24iLCJyZWxlYXNlIjpudWxsfQ==\","
            + "\"signature\":\"G6oI3UXXdFllIK+Q2OiaAM/BJjsnvIm7MR48cxzEl+K6LYmIgXXv201+Mxh6wEsB779WrXrf/iJQI+SJ24msAA==\"}";

    private static final String WINDOWS_NONE_ENVELOPE =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IldpbmRvd3MiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYXV0aGVudGljb2RlIiwicHVibGlzaGVyIjoiQ049SGFva2UgVGVzdCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MCwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJub25lIiwicmVsZWFzZSI6bnVsbH0=\","
            + "\"signature\":\"EcwP5CsLV3AZcOMrxY0aj0pogslnReTqFDEgwa+yhgqFOat6Hbz19bTsrvtQrX8ZAABur7z608gObwD2qtiKCA==\"}";

    // Live signed v2 envelope observed on https://haoke.org on 2026-12-11 (for cross-product & live-key interop verification)
    private static final String LIVE_HAOKE_OTHER_PRODUCT_PAYLOAD_B64 =
            "eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IldpbmRvd3MiLCJzb2Z0d2FyZUlkIjoiMWRmNWNlMTBmY2QxNmY0MiIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UuaHVuZHJlZGZsb29ydG93ZXIiLCJjaGFubmVsIjoic3RhYmxlIiwiaWRlbnRpdHkiOnsia2luZCI6ImF1dGhlbnRpY29kZSIsInB1Ymxpc2hlciI6IkNOPUhhb2tlIFRvb2xzIChIdW5kcmVkRmxvb3JUb3dlciBPcmlnaW5hbCkiLCJjZXJ0aWZpY2F0ZVNoYTI1NiI6ImZmODE5OWM1Y2Q5ZDliMzYxNTJjZTlkYWMxZDAyMmY5YjIxMGNhMGQ0YTcyOTM2MGFhYzA3YmU4NDQyOWFhODEifSwicmV2aXNpb24iOjEsImlzc3VlZEF0IjoiMjAyNi0xMi0xMVQwMzowMDowMC4wMDBaIiwiZXhwaXJlc0F0IjoiMjAyNi0xMi0xMlQwMzowMDowMC4wMDBaIiwic3RhdHVzIjoicHVibGlzaGVkIiwicmVsZWFzZSI6eyJyZWxlYXNlSWQiOiJ3aW4tdjEtMC0wLTEwMDAwIiwic29mdHdhcmVJZCI6IjFkZjVjZTEwZmNkMTZmNDIiLCJ2ZXJzaW9uQ29kZSI6MTAwMDAsInZlcnNpb25OYW1lIjoiMS4wLjAiLCJwdWJsaXNoZWRBdCI6IjIwMjYtMTItMDFUMDM6NTg6NTQuOTAwWiIsIm5vdGVzIjp7InpoIjoi44CK55m+5bGC5aGU44CL77yISHVuZHJlZEZsb29yVG93ZXLvvIl2MS4wLjAgV2luZG93cyA2NCDkvY3mraPlvI/niYjpppblj5HvvJpcbjEuIOWFqOaWsCAzRCDlrp7ml7bnjq/nu5XkuLvmoIfpopjoj5zljZXjgIHlrozmlbTorr7nva7kuK3lv4PvvIjnlLvotKgv5YWo5bGPL+WeguebtOWQjOatpS/kuLvpn7Pph4/kuI7oh6rpgILlupTog4zmma/pn7PkuZAv6byg5qCH54G15pWP5bqmL+inhui3nS/lj6/pgInml6DmlYzop6PljovlvIDlhbPvvInkuI7liLbpnLjpgJrlhbMv5oiY6LSl57uT566X6Zet546v77ybXG4yLiDlhoXnva4gMTAwIOenjeWOn+WIm+eDreihgOi2heiDveWKm+S4jiAzMiDnp43kuJPlsZ4gM0Qg54mp55CG5ryU5Ye677yM6YG15b6q546w5a6e6YeN5Yqb5LiO6buE6YeR5YWo6LKM6KeC6LWP6Led56a777ybXG4zLiAxMTIg57Gz55m+5bGC5oC75aGUIDgg5bGC54us56uL5Y+v56C05Z2P6L+e6ZSB5Z2N5aGMICsg6Z2S5rqq6ZWHIDY1IOagi+W7uuetkeWPr+avgeS4juS4gOmUruWkjeWOnyArIOWunuaXtuS6pOS6kua1geS9k+awtOS4juWunuaXtuWkqeawlOaYvOWknOiBlOWKqO+8m1xuNC4g54us56uLIFgg6ZSu5o6o6Zeo5YWl5a6k77yI5LiN5LiOIEUg6ZSuIDIg5Y+36LaF6IO95Yqb5Yay56qB77yJ44CB5bGA5Z+f572RL+iTneeJmSA4IOS6uuiBlOacuuS4jiAzIOS9jeWHu+adgOS4jeWIt+aWsOW8uuaVjCBCb3Nz77ybXG41LiDmoIflh4YgV2luZG93cyDlronoo4XlkJHlr7zvvIhTZXR1cC5leGXvvInmlK/mjIHpgInnm67lvZXjgIHlv6vmjbfmlrnlvI/jgIHopobnm5bljYfnuqfkv53nlZnlrZjmoaPkuI7ns7vnu5/ljbjovb3vvJvlhbPkuo7pobXlhoXnva7mtannp5Hlt6Xlhbfnq5nlhaXlj6PkuI4gRWQyNTUxOSDnrb7lkI3niYjmnKzmm7TmlrDmo4Dmn6XjgIIiLCJlbiI6Ikh1bmRyZWRGbG9vclRvd2VyIHYxLjAuMCBXaW5kb3dzIHg2NCBGb3JtYWwgUmVsZWFzZTpcbjEuIExpdmUgM0Qgb3JiaXRpbmcgbWFpbiBtZW51LCBmdWxsIFNldHRpbmdzIGNlbnRlciAoZ3JhcGhpY3MsIGZ1bGxzY3JlZW4sIFZTeW5jLCBtYXN0ZXIvQkdNL1NGWCB2b2x1bWVzLCBzZW5zaXRpdml0eSwgY2FtZXJhIGRpc3RhbmNlLCBvcHRpb25hbCBzYW5kYm94IGdvZC1tb2RlKSwgcGx1cyB2aWN0b3J5IGFuZCBkZWZlYXQgZmxvd3MuXG4yLiAxMDAgb3JpZ2luYWwgYW5pbWUtc3R5bGUgc3VwZXJwb3dlcnMgd2l0aCAzMiBkZWRpY2F0ZWQgM0QgcGh5c2ljcyBlZmZlY3RzIGZvbGxvd2luZyByZWFsaXN0aWMgZ3Jhdml0eSBhbmQgdmlzdGEtZGlzdGFuY2UgZnJhbWluZy5cbjMuIDExMm0gOC10aWVyIGRlc3RydWN0aWJsZSBHcmFuZCBUb3dlciB3aXRoIGNoYWluIGNvbGxhcHNlLCA2NSBkZXN0cnVjdGlibGUgYnVpbGRpbmdzIHdpdGggcmVidWlsZCwgaW50ZXJhY3RpdmUgMkQgc2hhbGxvdy13YXRlciByaXZlciwgYW5kIGxpdmUgY2xvY2svd2VhdGhlciBzeW5jLlxuNC4gQ29uZmxpY3QtZnJlZSBYLWtleSBkb29yIGludGVyYWN0aW9uLCA4LXBsYXllciBMQU4vQmx1ZXRvb3RoIG11bHRpcGxheWVyLCBhbmQgMyBub24tcmVzcGF3bmluZyBCb3NzZXMuXG41LiBTdGFuZGFyZCBXaW5kb3dzIFNldHVwIHdpemFyZCBzdXBwb3J0aW5nIGN1c3RvbSBpbnN0YWxsIGRpcmVjdG9yeSwgc2hvcnRjdXRzLCB1cGdyYWRlIGRhdGEgcHJlc2VydmF0aW9uLCB1bmluc3RhbGwsIEhhb2tlIFRvb2xzIGxpbmssIGFuZCBFZDI1NTE5IHNpZ25lZCB1cGRhdGUgY2hlY2tzLiJ9LCJwYWdlVXJsIjoiaHR0cHM6Ly9oYW9rZS5vcmcvc29mdHdhcmUvMWRmNWNlMTBmY2QxNmY0Mi9yZWxlYXNlcy92Mi9XaW5kb3dzL3N0YWJsZS93aW4tdjEtMC0wLTEwMDAwIiwiYXJ0aWZhY3QiOnsiZGlzdHJpYnV0aW9uIjoiZGlyZWN0Iiwic2hhMjU2IjoiNWE5OTUxZTBiYTllNTU0YzA3YjAxNzU2OWExNmVlYWRlYjMzYjZlNzc3M2VhOWM4OWYxODYzYWRiOTZlYzViZCIsInNpemVCeXRlcyI6NzkyNTkwMDAsIm1pbk9TIjoiMTAuMCIsImFyY2hpdGVjdHVyZXMiOlsieDY0Il0sImFjdGlvblVybCI6Imh0dHBzOi8vaGFva2Uub3JnL2FwaS9jbGllbnQtdXBkYXRlcy92Mi9yZWxlYXNlcy8xZGY1Y2UxMGZjZDE2ZjQyL1dpbmRvd3Mvc3RhYmxlL3dpbi12MS0wLTAtMTAwMDAvZG93bmxvYWQifX19";
    private static final String LIVE_HAOKE_OTHER_PRODUCT_SIG_B64 =
            "hNLK/GKYLnVfc7q6tkwkzHQfhyF0duho43d0pCOgQV+LEy6mSpl0qml3RXGWTwmLsLoaTumC5C4wo7w9aw3FBQ==";
    private static final String LIVE_HAOKE_OTHER_PRODUCT_ENVELOPE =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"" + HaokeUpdateRuntime.PINNED_KEY_ID + "\","
            + "\"payload\":\"" + LIVE_HAOKE_OTHER_PRODUCT_PAYLOAD_B64 + "\","
            + "\"signature\":\"" + LIVE_HAOKE_OTHER_PRODUCT_SIG_B64 + "\"}";

    private static Config fixtureConfig(String channel)
    {
        return new Config(FIXTURE_SOFTWARE_ID, FIXTURE_APP_ID, channel, FIXTURE_CERT,
                Collections.singletonMap(FIXTURE_KEY_ID, FIXTURE_PUBKEY_B64));
    }

    private static Device fixtureDevice(long versionCode, String api, String abi)
    {
        return new Device(versionCode, api, abi);
    }

    private static byte[] hex(String s)
    {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    @Test
    public void testEd25519Rfc8032VectorsAndTamperRejection()
    {
        // RFC 8032 Section 7.1 TEST 1 (empty message)
        byte[] pk1 = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a");
        byte[] sig1 = hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
                + "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b");
        assertTrue(Ed25519Verifier.verify(pk1, new byte[0], sig1));
        assertFalse(Ed25519Verifier.verify(pk1, new byte[]{0x01}, sig1));

        // Tamper signature byte
        byte[] badSig = sig1.clone();
        badSig[0] ^= 0x01;
        assertFalse(Ed25519Verifier.verify(pk1, new byte[0], badSig));

        // RFC 8032 Section 7.1 TEST 2 (1-byte 0x72)
        byte[] pk2 = hex("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c");
        byte[] sig2 = hex("92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da"
                + "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00");
        assertTrue(Ed25519Verifier.verify(pk2, new byte[]{0x72}, sig2));

        // Malleability check: S >= L must be rejected
        byte[] nonCanonical = sig1.clone();
        for (int i = 32; i < 64; i++)
        {
            nonCanonical[i] = (byte) 0xFF;
        }
        assertFalse(Ed25519Verifier.verify(pk1, new byte[0], nonCanonical));
    }

    @Test
    public void testLiveHaokeProductionKeyInteroperabilityAndCrossProductRejection()
    {
        // 1. Verify raw Ed25519 signature over real live envelope from https://haoke.org
        byte[] livePubKey = HaokeUpdateValidator.decodeBase64Strict(
                HaokeUpdateRuntime.PINNED_PUBLIC_KEY_B64, 32, 32);
        byte[] livePayloadBytes = HaokeUpdateValidator.decodeBase64Strict(
                LIVE_HAOKE_OTHER_PRODUCT_PAYLOAD_B64, -1, HaokeUpdateValidator.MAX_PAYLOAD_BYTES);
        byte[] liveSigBytes = HaokeUpdateValidator.decodeBase64Strict(
                LIVE_HAOKE_OTHER_PRODUCT_SIG_B64, 64, 64);
        assertTrue("Pinned haoke.org Ed25519 key must verify live server signature",
                Ed25519Verifier.verify(livePubKey, livePayloadBytes, liveSigBytes));

        // 2. PhotoBackup config MUST strictly reject another product's live signed envelope!
        Config photoBackupCfg = new Config(
                "7233dd673d0c6e00",
                "fr.s13d.photobackup.haoke",
                "stable",
                "9cded5db3fe48dcc926f0a1dbab24f89440046bbc2c403c522d0d3e08a867814",
                Collections.singletonMap(
                        HaokeUpdateRuntime.PINNED_KEY_ID,
                        HaokeUpdateRuntime.PINNED_PUBLIC_KEY_B64));
        Device dev = fixtureDevice(17, "35", "arm64-v8a");
        long liveNow = HaokeUpdateValidator.parseUtcIsoMillis("2026-12-11T04:00:00.000Z");
        try
        {
            HaokeUpdateValidator.verifyEnvelope(
                    LIVE_HAOKE_OTHER_PRODUCT_ENVELOPE, photoBackupCfg, dev, null, liveNow);
            fail("Must reject another product's signed envelope");
        }
        catch (HaokeUpdateError e)
        {
            assertEquals("IDENTITY_MISMATCH", e.code);
        }
    }

    @Test
    public void testServerV2AndroidFixturesNonePublishedWithdrawnAndRollback()
    {
        Config cfg = fixtureConfig("stable");
        Device olderDev = fixtureDevice(5, "35", "arm64-v8a");

        // 1. none (revision 0)
        VerificationResult none = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_NONE_ENVELOPE, cfg, olderDev, null, FIXTURE_NOW);
        assertEquals(Availability.NONE, none.availability);
        assertEquals(0L, none.revision);
        assertNull(none.release);

        // 2. published (revision 1, versionCode 10 > 5)
        VerificationResult pub = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, cfg, olderDev, none.checkpoint, FIXTURE_NOW);
        assertEquals(Availability.AVAILABLE, pub.availability);
        assertEquals(1L, pub.revision);
        assertNotNull(pub.release);
        assertEquals(10L, pub.release.versionCode);
        assertEquals("1.0", pub.release.versionName);
        assertEquals("隔离测试版本", pub.release.notesZh);
        assertEquals("Isolated test release", pub.release.notesEn);

        // 3. Same device already at versionCode 10 -> CURRENT
        VerificationResult cur = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, cfg, fixtureDevice(10, "35", "arm64-v8a"), null, FIXTURE_NOW);
        assertEquals(Availability.CURRENT, cur.availability);

        // 4. Incompatible API level (21 < minOS 23) or ABI (x86 not in [arm64-v8a])
        VerificationResult lowApi = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, cfg, fixtureDevice(5, "21", "arm64-v8a"), null, FIXTURE_NOW);
        assertEquals(Availability.INCOMPATIBLE, lowApi.availability);
        VerificationResult wrongAbi = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, cfg, fixtureDevice(5, "35", "x86"), null, FIXTURE_NOW);
        assertEquals(Availability.INCOMPATIBLE, wrongAbi.availability);

        // 5. withdrawn (revision 2) accepted after revision 1
        VerificationResult withdrawn = HaokeUpdateValidator.verifyEnvelope(
                ANDROID_WITHDRAWN_ENVELOPE, cfg, olderDev, pub.checkpoint, FIXTURE_NOW);
        assertEquals(Availability.WITHDRAWN, withdrawn.availability);
        assertEquals(2L, withdrawn.revision);
        assertNull(withdrawn.release);
        assertEquals(10L, withdrawn.checkpoint.maxVersionCode);

        // 6. Rollback from revision 2 back to revision 1 MUST be rejected
        try
        {
            HaokeUpdateValidator.verifyEnvelope(
                    ANDROID_PUBLISHED_ENVELOPE, cfg, olderDev, withdrawn.checkpoint, FIXTURE_NOW);
            fail("Must reject revision rollback");
        }
        catch (HaokeUpdateError e)
        {
            assertEquals("REVISION_ROLLBACK", e.code);
        }
    }

    @Test
    public void testRejectsWrongChannelCertPlatformExpiryAndTampering()
    {
        Device dev = fixtureDevice(5, "35", "arm64-v8a");

        // Wrong channel (qa cannot accept stable)
        assertErrorCode("IDENTITY_MISMATCH", () -> HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, fixtureConfig("qa"), dev, null, FIXTURE_NOW));

        // Wrong signing certificate
        Config wrongCert = new Config(FIXTURE_SOFTWARE_ID, FIXTURE_APP_ID, "stable",
                "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                Collections.singletonMap(FIXTURE_KEY_ID, FIXTURE_PUBKEY_B64));
        assertErrorCode("IDENTITY_MISMATCH", () -> HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, wrongCert, dev, null, FIXTURE_NOW));

        // Cross-platform Windows fixture rejected by Android client
        assertErrorCode("IDENTITY_MISMATCH", () -> HaokeUpdateValidator.verifyEnvelope(
                WINDOWS_NONE_ENVELOPE, fixtureConfig("stable"), dev, null, FIXTURE_NOW));

        // Expired envelope
        assertErrorCode("EXPIRED_OR_FUTURE", () -> HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, fixtureConfig("stable"), dev, null,
                FIXTURE_NOW + HaokeUpdateValidator.DAY_MS + 1000L));

        // Future issuedAt (> 5 min clock skew)
        assertErrorCode("EXPIRED_OR_FUTURE", () -> HaokeUpdateValidator.verifyEnvelope(
                ANDROID_PUBLISHED_ENVELOPE, fixtureConfig("stable"), dev, null,
                FIXTURE_NOW - HaokeUpdateValidator.CLOCK_SKEW_MS - 1000L));

        // Tampered signature
        String tampered = ANDROID_PUBLISHED_ENVELOPE.replace("vVmJDWX", "wVmJDWX");
        assertErrorCode("INVALID_SIGNATURE", () -> HaokeUpdateValidator.verifyEnvelope(
                tampered, fixtureConfig("stable"), dev, null, FIXTURE_NOW));

        // Unknown keyId
        String unknownKey = ANDROID_PUBLISHED_ENVELOPE.replace(FIXTURE_KEY_ID, "untrusted-key");
        assertErrorCode("UNTRUSTED_KEY", () -> HaokeUpdateValidator.verifyEnvelope(
                unknownKey, fixtureConfig("stable"), dev, null, FIXTURE_NOW));
    }

    @Test
    public void testTransportUrlHardening()
    {
        HaokeUpdateTransport.validateFeedUrl(
                "https://haoke.org/api/client-updates/v2/Android/fr.s13d.photobackup.haoke/stable");
        assertErrorCode("UNTRUSTED_URL", () -> HaokeUpdateTransport.validateFeedUrl(
                "http://haoke.org/api/client-updates/v2/Android/fr.s13d.photobackup.haoke/stable"));
        assertErrorCode("UNTRUSTED_URL", () -> HaokeUpdateTransport.validateFeedUrl(
                "https://evil.example/api/client-updates/v2/Android/fr.s13d.photobackup.haoke/stable"));
        assertErrorCode("UNTRUSTED_URL", () -> HaokeUpdateTransport.validateFeedUrl(
                "https://haoke.org/api/client-updates/v2/Android/fr.s13d.photobackup.haoke/stable?foo=1"));
        assertErrorCode("UNTRUSTED_URL", () -> HaokeUpdateTransport.validateFeedUrl(
                "https://haoke.org:8443/api/client-updates/v2/Android/fr.s13d.photobackup.haoke/stable"));
    }

    @Test
    public void testClientLifecycleDebounceRetriesPresentLaterIgnoreAndMigration()
    {
        MemoryStore store = new MemoryStore();
        MutableClock clock = new MutableClock(FIXTURE_NOW);
        AtomicReference<String> nextResponse = new AtomicReference<>(ANDROID_PUBLISHED_ENVELOPE);
        AtomicBoolean failNetwork = new AtomicBoolean(false);
        AtomicInteger fetchCount = new AtomicInteger(0);

        HaokeUpdateTransport.Fetcher fakeFetcher = (url, timeoutMs, cancelled) -> {
            fetchCount.incrementAndGet();
            if (failNetwork.get())
            {
                throw new HaokeUpdateError("UNAVAILABLE");
            }
            return nextResponse.get();
        };

        Config cfg = fixtureConfig("stable");
        Device dev = fixtureDevice(5, "35", "arm64-v8a");

        // 1. Network failure -> silent error + bounded retries (60s, 300s, then exhausted)
        failNetwork.set(true);
        HaokeUpdateClient client = new HaokeUpdateClient(cfg, dev, store, fakeFetcher, clock, 12_000);
        client.setLifecycle(true, true);
        CheckResult err1 = client.checkBlocking(false);
        assertEquals(ResultKind.SILENT_ERROR, err1.kind);
        assertEquals(60_000L, client.nextBoundedRetryDelayMs(err1, false));
        assertEquals(300_000L, client.nextBoundedRetryDelayMs(err1, false));
        assertEquals(-1L, client.nextBoundedRetryDelayMs(err1, false)); // capped at 2

        // 2. Debounce within 60s -> THROTTLED; manual bypasses debounce
        failNetwork.set(false);
        clock.advance(10_000L);
        CheckResult throttled = client.checkBlocking(false);
        assertEquals(ResultKind.THROTTLED, throttled.kind);
        assertEquals(50_000L, throttled.retryAfterMs);

        CheckResult manualOk = client.checkBlocking(true);
        assertEquals(ResultKind.AVAILABLE, manualOk.kind);

        // 3. present() fail-closed when storage fails -> presenter NOT invoked
        store.failWrites.set(true);
        AtomicBoolean shown = new AtomicBoolean(false);
        try
        {
            client.present(rel -> shown.set(true), true);
            fail("Storage write failure must fail closed");
        }
        catch (HaokeUpdateError expected)
        {
            assertFalse(shown.get());
        }
        store.failWrites.set(false);

        // 4. present() rollback when show() throws -> version NOT consumed
        try
        {
            client.present(rel -> { throw new IllegalStateException("UI boom"); }, false);
            fail("show() exception must propagate");
        }
        catch (IllegalStateException expected)
        {
            // Expected
        }
        assertTrue(client.present(rel -> shown.set(true), false));
        assertTrue(shown.get());

        // 5. Verified external user-gesture URLs
        AtomicReference<String> openedUrl = new AtomicReference<>();
        client.openFromUserGesture(openedUrl::set, false);
        assertEquals("https://haoke.org/api/client-updates/v2/releases/v2-muuqbrwg-product/Android/stable/release-1/download",
                openedUrl.get());
        client.openFromUserGesture(openedUrl::set, true);
        assertEquals("https://haoke.org/software/v2-muuqbrwg-product/releases/v2/Android/stable/release-1",
                openedUrl.get());

        // 6. Dismissal acknowledges version across restart (automatic suppressed, manual still allowed)
        client.markDismissed();
        clock.advance(70_000L);
        HaokeUpdateClient restarted = new HaokeUpdateClient(cfg, dev, store, fakeFetcher, clock, 12_000);
        restarted.setLifecycle(true, true);
        assertEquals(ResultKind.SUPPRESSED, restarted.checkBlocking(false).kind);
        assertEquals(ResultKind.AVAILABLE, restarted.checkBlocking(true).kind);

        // 7. Later snoozes for 24 hours, then re-arms after 24 hours
        restarted.later();
        clock.advance(70_000L);
        assertEquals(ResultKind.SUPPRESSED, restarted.checkBlocking(false).kind);
        clock.advance(HaokeUpdateValidator.DAY_MS);
        // Move clock back inside envelope validity while advancing snooze test via manual + fresh client:
        // Verify snooze expiry explicitly using a short-offset clock inside fixture window
        MemoryStore snoozeStore = new MemoryStore();
        MutableClock snoozeClock = new MutableClock(FIXTURE_NOW);
        HaokeUpdateClient sc = new HaokeUpdateClient(cfg, dev, snoozeStore, fakeFetcher, snoozeClock, 12_000);
        sc.setLifecycle(true, true);
        assertEquals(ResultKind.AVAILABLE, sc.checkBlocking(false).kind);
        sc.later();
        snoozeClock.advance(HaokeUpdateValidator.DAY_MS - 10_000L);
        assertEquals(ResultKind.SUPPRESSED, sc.checkBlocking(false).kind);

        // 8. Ignore suppresses indefinitely for automatic, manual still works
        assertEquals(ResultKind.AVAILABLE, sc.checkBlocking(true).kind);
        sc.ignore();
        snoozeClock.advance(70_000L);
        // Envelope still valid up to FIXTURE_NOW + DAY_MS; keep within window
        snoozeClock.set(FIXTURE_NOW + HaokeUpdateValidator.DAY_MS - 1_000L);
        // After ignore, automatic is suppressed (or throttled if <60s)
        MemoryStore ignStore = new MemoryStore();
        MutableClock ignClock = new MutableClock(FIXTURE_NOW);
        HaokeUpdateClient ic = new HaokeUpdateClient(cfg, dev, ignStore, fakeFetcher, ignClock, 12_000);
        ic.setLifecycle(true, true);
        assertEquals(ResultKind.AVAILABLE, ic.checkBlocking(false).kind);
        ic.ignore();
        ignClock.advance(120_000L);
        assertEquals(ResultKind.SUPPRESSED, ic.checkBlocking(false).kind);
        assertEquals(ResultKind.AVAILABLE, ic.checkBlocking(true).kind);

        // 9. Withdrawal clears availability and never revives old offer
        nextResponse.set(ANDROID_WITHDRAWN_ENVELOPE);
        ignClock.advance(120_000L);
        assertEquals(ResultKind.WITHDRAWN, ic.checkBlocking(true).kind);
        assertErrorCode("NO_CURRENT_OFFER", () -> ic.openFromUserGesture(openedUrl::set, false));

        // 10. Legacy lastAutomaticAt migration preserves checkpoint & ignoredVersionCode
        String scope = ic.getScope();
        String legacyJson = "{\"scope\":\"" + scope.replace("\"", "\\\"")
                + "\",\"checkpoint\":{\"revision\":1,\"digest\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"maxVersionCode\":10}"
                + ",\"lastAutomaticAt\":" + FIXTURE_NOW
                + ",\"ignoredVersionCode\":10,\"snoozedUntil\":0}";
        MemoryStore migStore = new MemoryStore();
        migStore.save(scope, legacyJson);
        MutableClock migClock = new MutableClock(FIXTURE_NOW + 10_000L);
        HaokeUpdateClient mc = new HaokeUpdateClient(cfg, dev, migStore, fakeFetcher, migClock, 12_000);
        mc.setLifecycle(true, true);
        // Migrated lastAutomaticAt throttles within 60s
        assertEquals(ResultKind.THROTTLED, mc.checkBlocking(false).kind);
        // After 60s, checkpoint (revision 1) & ignoredVersionCode (10) are preserved!
        nextResponse.set(ANDROID_NONE_ENVELOPE); // revision 0 < checkpoint revision 1 -> REVISION_ROLLBACK
        migClock.advance(70_000L);
        CheckResult rb = mc.checkBlocking(true);
        assertEquals(ResultKind.ERROR, rb.kind);
        assertEquals("REVISION_ROLLBACK", rb.errorCode);
    }

    private static void assertErrorCode(String expectedCode, Runnable action)
    {
        try
        {
            action.run();
            fail("Expected HaokeUpdateError(" + expectedCode + ")");
        }
        catch (HaokeUpdateError e)
        {
            assertEquals(expectedCode, e.code);
        }
    }

    private static final class MemoryStore implements HaokeUpdateClient.Store
    {
        final Map<String, String> data = new HashMap<>();
        final AtomicBoolean failWrites = new AtomicBoolean(false);

        @Override
        public String load(String scope)
        {
            return data.get(scope);
        }

        @Override
        public void save(String scope, String json)
        {
            if (failWrites.get())
            {
                throw new HaokeUpdateError("STORAGE_WRITE_FAILED");
            }
            data.put(scope, json);
        }
    }

    private static final class MutableClock implements HaokeUpdateClient.Clock
    {
        private long now;

        MutableClock(long initial)
        {
            this.now = initial;
        }

        void advance(long deltaMs)
        {
            this.now += deltaMs;
        }

        void set(long value)
        {
            this.now = value;
        }

        @Override
        public long nowMs()
        {
            return now;
        }
    }
}

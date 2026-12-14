package fr.s13d.photobackup;

import org.junit.Test;

import java.util.List;
import java.util.Locale;

import fr.s13d.photobackup.media.PBMediaSender;
import fr.s13d.photobackup.transport.PBServerProfile;
import fr.s13d.photobackup.transport.PBSmbTransport;
import fr.s13d.photobackup.transport.PBUploadProgress;
import fr.s13d.photobackup.util.PBDevicePolicyHelper;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Focused unit tests covering primary-language rules, preference migration, multi-backend profiles,
 * QR serialization, SSID matching, speed formatting and protocol helpers.
 */
public class PBLocaleAndMigratorTest {

    @Test
    public void primaryLanguageMappingFollowsContract() {
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh-CN"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh-SG"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh-Hans-CN"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh-Hant-TW"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh_HK"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, PBLocaleManager.resolveTargetLocale("zh-TW"));

        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale("en"));
        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale("en-US"));
        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale("ja-JP"));
        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale("fr-FR"));
        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale(""));
        assertEquals(Locale.ENGLISH, PBLocaleManager.resolveTargetLocale(null));
    }

    @Test
    public void legacyLocalizedPreferencesMigrateCleanly() {
        assertEquals(PBConstants.VALUE_WIFI_ONLY, PBPreferenceMigrator.canonicalizeWifiPolicy(Boolean.TRUE));
        assertEquals(PBConstants.VALUE_WIFI_AND_MOBILE, PBPreferenceMigrator.canonicalizeWifiPolicy(Boolean.FALSE));
        assertEquals(PBConstants.VALUE_WIFI_AND_MOBILE, PBPreferenceMigrator.canonicalizeWifiPolicy("Over Wi-Fi or mobile network"));
        assertEquals(PBConstants.VALUE_WIFI_AND_MOBILE, PBPreferenceMigrator.canonicalizeWifiPolicy("Via Wi-Fi ou réseau mobile"));

        assertEquals(PBConstants.VALUE_RECENT_ONLY, PBPreferenceMigrator.canonicalizeUploadScope("Newly taken only"));
        assertEquals(PBConstants.VALUE_ALL_MEDIA, PBPreferenceMigrator.canonicalizeUploadScope("All pictures of the device"));
        assertEquals(PBConstants.VALUE_ALL_MEDIA, PBPreferenceMigrator.canonicalizeUploadScope("备份所选目录中的全部照片"));
    }

    @Test
    public void serverUrlAndRedirectNormalizationAreSafe() {
        assertEquals("", PBPreferenceMigrator.normalizeServerUrl("///"));
        assertEquals("https://backup.local:8420", PBPreferenceMigrator.normalizeServerUrl("  https://backup.local:8420///  "));
        assertTrue(PBPreferenceMigrator.isValidServerUrl("http://192.168.1.10:8420"));
        assertFalse(PBPreferenceMigrator.isValidServerUrl("ftp://example.org"));

        final HttpUrl origin = HttpUrl.parse("http://192.168.1.10:8420/test");
        assertEquals("https://192.168.1.10:8420/test",
                PBMediaSender.resolveRedirectUrl(origin, "https://192.168.1.10:8420/test"));
        assertNull(PBMediaSender.resolveRedirectUrl(origin, ""));
        assertEquals("https://192.168.1.10:8420",
                PBMediaSender.stripTestSuffix("https://192.168.1.10:8420/test/"));
    }

    @Test
    public void sha512HashMatchesProtocolVector() {
        final String expected = "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"
                + "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f";
        assertEquals(expected, PBPreferenceMigrator.hashServerPasswordSha512("abc"));
    }

    @Test
    public void multiBackendProfilesAndQrRoundTripWork() throws Exception {
        final PBServerProfile webdav = new PBServerProfile(
                PBServerProfile.BackendType.WEBDAV,
                "https://192.168.1.20:5006/dav/Photos",
                "https://nas.example.com/dav/Photos",
                "", false, "", "", true,
                "alice", "secret",
                "", "", 445, "", "", "", "", "",
                true
        );
        assertTrue(webdav.isValid());
        assertTrue(webdav.hasFallback());

        final String safeQr = webdav.toQrPayload(false);
        assertFalse(safeQr.contains("secret"));
        final PBServerProfile parsed = PBServerProfile.fromQrPayload(safeQr, webdav);
        assertNotNull(parsed);
        assertEquals(PBServerProfile.BackendType.WEBDAV, parsed.backendType);
        assertEquals("https://192.168.1.20:5006/dav/Photos", parsed.primaryUrl);
        assertEquals("https://nas.example.com/dav/Photos", parsed.fallbackUrl);
    }

    @Test
    public void ssidWhitelistAndSpeedFormattingWork() {
        final List<String> allowed = PBDevicePolicyHelper.parseAllowedSsids("\"Home_5G\", Home_2.4G，Office_LAN");
        assertEquals(3, allowed.size());
        assertTrue(PBDevicePolicyHelper.matchesAllowedSsid("\"Home_5G\"", allowed));
        assertTrue(PBDevicePolicyHelper.matchesAllowedSsid("home_2.4g", allowed));
        assertFalse(PBDevicePolicyHelper.matchesAllowedSsid("CoffeeShop", allowed));

        assertEquals("0 KB/s", PBUploadProgress.formatSpeed(0L));
        assertEquals("512 KB/s", PBUploadProgress.formatSpeed(512L * 1024L));
        assertEquals("2.5 MB/s", PBUploadProgress.formatSpeed((long) (2.5 * 1024 * 1024)));
        assertEquals("IMG_001_2026.jpg", PBSmbTransport.sanitizeSmbFileName("IMG:001/2026.jpg"));
    }
}

package fr.s13d.photobackup;

/**
 * Public constants shared across PhotoBackup components.
 * Keeps legacy SharedPreferences keys intact for seamless upgrades.
 */
public final class PBConstants {

    // Preserved legacy preference keys
    public static final String PREF_SERVICE_RUNNING = "PREF_SERVICE_RUNNING";
    public static final String PREF_SERVER = "PREF_SERVER";
    public static final String PREF_WIFI_ONLY = "PREF_WIFI_ONLY";
    public static final String PREF_MEDIAS_TO_BACKUP = "PREF_MEDIAS_TO_BACKUP";
    public static final String PREF_RECENT_UPLOAD_ONLY = "PREF_RECENT_UPLOAD_ONLY";
    public static final String PREF_PICTURE_FOLDER_LIST = "PREF_PICTURE_FOLDER_LIST";
    public static final String PREF_MEDIA_BACKUP_VIDEO = "PREF_MEDIA_BACKUP_VIDEO";
    public static final String PREF_UPLOAD_JOURNAL = "PREF_UPLOAD_JOURNAL";
    public static final String PREF_ABOUT = "PREF_ABOUT";

    // Server & multi-backend preference keys
    public static final String PREF_BACKEND_TYPE = "PREF_BACKEND_TYPE";
    public static final String PREF_SERVER_NAME = "PREF_SERVER_NAME";
    public static final String PREF_SERVER_URL = "PREF_SERVER_URL";
    public static final String PREF_SERVER_FALLBACK_URL = "PREF_SERVER_FALLBACK_URL";
    public static final String PREF_SERVER_PASS = "PREF_SERVER_PASS";
    public static final String PREF_SERVER_PASS_HASH = "PREF_SERVER_PASS_HASH";
    public static final String PREF_SERVER_HTTP_AUTH_SWITCH = "PREF_SERVER_HTTP_AUTH_SWITCH";
    public static final String PREF_SERVER_HTTP_AUTH_LOGIN = "PREF_SERVER_HTTP_AUTH_LOGIN";
    public static final String PREF_SERVER_HTTP_AUTH_PASS = "PREF_SERVER_HTTP_AUTH_PASS";
    public static final String PREF_SERVER_TRUST_SELF_SIGNED = "PREF_SERVER_TRUST_SELF_SIGNED";
    public static final String PREF_ORGANIZE_BY_DATE = "PREF_ORGANIZE_BY_DATE";

    // WebDAV credentials
    public static final String PREF_WEBDAV_USER = "PREF_WEBDAV_USER";
    public static final String PREF_WEBDAV_PASS = "PREF_WEBDAV_PASS";

    // SMB shared folder settings
    public static final String PREF_SMB_HOST = "PREF_SMB_HOST";
    public static final String PREF_SMB_FALLBACK_HOST = "PREF_SMB_FALLBACK_HOST";
    public static final String PREF_SMB_PORT = "PREF_SMB_PORT";
    public static final String PREF_SMB_SHARE = "PREF_SMB_SHARE";
    public static final String PREF_SMB_PATH = "PREF_SMB_PATH";
    public static final String PREF_SMB_USER = "PREF_SMB_USER";
    public static final String PREF_SMB_PASS = "PREF_SMB_PASS";
    public static final String PREF_SMB_DOMAIN = "PREF_SMB_DOMAIN";

    // Smart policies: home Wi-Fi, battery & file size filters
    public static final String PREF_HOME_WIFI_SSIDS = "PREF_HOME_WIFI_SSIDS";
    public static final String PREF_CHARGING_ONLY = "PREF_CHARGING_ONLY";
    public static final String PREF_LOW_BATTERY_THRESHOLD = "PREF_LOW_BATTERY_THRESHOLD";
    public static final String PREF_MIN_FILE_SIZE_KB = "PREF_MIN_FILE_SIZE_KB";
    public static final String PREF_MOBILE_MAX_FILE_SIZE_MB = "PREF_MOBILE_MAX_FILE_SIZE_MB";

    // Backend type values
    public static final String BACKEND_PHOTOBACKUP = "photobackup";
    public static final String BACKEND_WEBDAV = "webdav";
    public static final String BACKEND_SMB = "smb";

    // Locale-independent canonical values
    public static final String VALUE_WIFI_ONLY = "wifi_only";
    public static final String VALUE_WIFI_AND_MOBILE = "wifi_and_mobile";
    public static final String VALUE_RECENT_ONLY = "recent_only";
    public static final String VALUE_ALL_MEDIA = "all_media";

    // Intent extras & actions
    public static final String EXTRA_JOURNAL_FOCUS_STATE = "EXTRA_JOURNAL_FOCUS_STATE";
    public static final String ACTION_START_SERVICE = "fr.s13d.photobackup.action.START";
    public static final String ACTION_STOP_SERVICE = "fr.s13d.photobackup.action.STOP";
    public static final String ACTION_UPLOAD_ALL = "fr.s13d.photobackup.action.UPLOAD_ALL";
    public static final String ACTION_RETRY_FAILED = "fr.s13d.photobackup.action.RETRY_FAILED";
    public static final String ACTION_UPLOAD_ONE = "fr.s13d.photobackup.action.UPLOAD_ONE";
    public static final String EXTRA_MEDIA_ID = "EXTRA_MEDIA_ID";

    // External URLs
    public static final String UPSTREAM_WEBSITE_URL = "https://photobackup.github.io/";
    public static final String HAOKE_TOOLS_URL = "https://haoke.org";

    private PBConstants() {
        throw new AssertionError("No instances");
    }
}

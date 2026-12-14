package fr.s13d.photobackup.util;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Enforces the primary-system-language localization contract:
 * - Only the FIRST item of the system preferred language list is inspected.
 * - Any Chinese variant (zh, zh-CN, zh-TW, zh-HK, zh-Hans, zh-Hant, etc.) -> Simplified Chinese (zh-CN).
 * - English (en*) or ANY other non-zh language (even when zh is a secondary fallback) -> English (en).
 */
public final class PBLocaleManager {

    private PBLocaleManager() {
    }

    /**
     * Pure helper resolving a BCP-47 / Java language tag into Simplified Chinese or English.
     */
    @NonNull
    public static Locale resolveTargetLocale(@Nullable final String primaryLanguageTag) {
        if (primaryLanguageTag == null) {
            return Locale.ENGLISH;
        }
        final String trimmed = primaryLanguageTag.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return Locale.ENGLISH;
        }
        final String normalized = trimmed.replace('_', '-');
        final int dashIdx = normalized.indexOf('-');
        final String primarySubtag = (dashIdx >= 0) ? normalized.substring(0, dashIdx) : normalized;
        if ("zh".equals(primarySubtag)) {
            return Locale.SIMPLIFIED_CHINESE;
        }
        return Locale.ENGLISH;
    }

    /**
     * Reads the FIRST entry of the real system language preference list, ignoring
     * any app-local Locale overrides or secondary fallback languages.
     */
    @NonNull
    public static Locale getSystemPrimaryLocale() {
        Locale primary = null;
        try {
            final Configuration sysConfig = Resources.getSystem().getConfiguration();
            if (sysConfig != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    final LocaleList list = sysConfig.getLocales();
                    if (list != null && !list.isEmpty()) {
                        primary = list.get(0);
                    }
                } else {
                    @SuppressWarnings("deprecation")
                    final Locale legacy = sysConfig.locale;
                    primary = legacy;
                }
            }
        } catch (Throwable ignored) {
            // Fall through to default locale if system resources are unavailable (e.g., JVM unit tests)
        }
        if (primary == null) {
            primary = Locale.getDefault();
        }
        return primary != null ? primary : Locale.ENGLISH;
    }

    /**
     * Resolves the effective app locale (zh-CN or en) from the current system primary language.
     */
    @NonNull
    public static Locale getEffectiveLocale() {
        final Locale primary = getSystemPrimaryLocale();
        final String tag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
                ? primary.toLanguageTag()
                : primary.getLanguage();
        return resolveTargetLocale(tag);
    }

    /**
     * Wraps a Context so all resource lookups, titles, dialogs, toasts and notifications
     * strictly use the resolved primary language (zh-CN or en).
     */
    @NonNull
    public static Context wrapContext(@NonNull final Context base) {
        final Locale target = getEffectiveLocale();
        Locale.setDefault(target);

        final Configuration config = new Configuration(base.getResources().getConfiguration());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            config.setLocales(new LocaleList(target));
            config.setLocale(target);
        } else {
            config.setLocale(target);
        }
        return base.createConfigurationContext(config);
    }

    @NonNull
    public static String getLocaleKey(@NonNull final Locale locale) {
        return "zh".equalsIgnoreCase(locale.getLanguage()) ? "zh-CN" : "en";
    }
}

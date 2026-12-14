/**
 * Copyright (C) 2013-2016 Stéphane Péchard.
 *
 * This file is part of PhotoBackup.
 *
 * PhotoBackup is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * PhotoBackup is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package fr.s13d.photobackup;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.NonNull;

import fr.s13d.photobackup.media.PBMediaSender;
import fr.s13d.photobackup.media.PBMediaStore;
import fr.s13d.photobackup.util.PBLocaleManager;
import fr.s13d.photobackup.util.PBNotificationHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;

/**
 * Application entry point managing primary-language wrapping, legacy preference migration,
 * shared media store and shared upload sender.
 */
public class PBApplication extends Application {

    private static final String LOG_TAG = "PBApplication";
    private static volatile PBApplication app;
    private static volatile PBMediaStore mediaStore;
    private static volatile PBMediaSender mediaSender;
    private static final Object LOCK = new Object();

    public static final String PB_USER_AGENT = "PhotoBackup Android Client v" + BuildConfig.VERSION_NAME;
    public static final String PB_MEDIAS_SHARED_PREFS = "PB_MEDIAS_SHARED_PREFS";
    public static final String PB_MEDIA_ERRORS_SHARED_PREFS = "PB_MEDIA_ERRORS_SHARED_PREFS";

    @Override
    protected void attachBaseContext(final Context base) {
        super.attachBaseContext(PBLocaleManager.wrapContext(base));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(LOG_TAG, "Initializing PhotoBackup");
        app = this;
        PBPreferenceMigrator.migrateIfNeeded(this);
        PBNotificationHelper.ensureChannels(this);
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        PBLocaleManager.wrapContext(this);
        PBNotificationHelper.ensureChannels(this);
    }

    public static PBApplication getApp() {
        return app;
    }

    public static Context getLocalizedAppContext() {
        return PBLocaleManager.wrapContext(app);
    }

    public static PBMediaStore getMediaStore() {
        if (mediaStore == null) {
            synchronized (LOCK) {
                if (mediaStore == null) {
                    mediaStore = new PBMediaStore(app);
                }
            }
        }
        return mediaStore;
    }

    public static PBMediaSender getMediaSender() {
        if (mediaSender == null) {
            synchronized (LOCK) {
                if (mediaSender == null) {
                    mediaSender = new PBMediaSender(app);
                }
            }
        }
        return mediaSender;
    }
}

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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import fr.s13d.photobackup.util.PBPreferenceMigrator;

/**
 * Legacy API < 24 connectivity fallback receiver.
 * On Android 7.0+ (API 24+), PBService uses ConnectivityManager.NetworkCallback directly (Issue #57).
 */
public class PBWifiBroadcastReceiver extends BroadcastReceiver {

    private static final String LOG_TAG = "PBWifiBroadcastReceiver";
    private static volatile long lastFiredSeconds = 0L;

    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return;
        }
        final long nowSeconds = System.currentTimeMillis() / 1000L;
        if (nowSeconds - lastFiredSeconds < 600L) {
            return;
        }
        final SharedPreferences prefs = PBPreferenceMigrator.getDefaultPrefs(context);
        if (!prefs.getBoolean(PBConstants.PREF_SERVICE_RUNNING, false)) {
            return;
        }
        if (PBApplication.getMediaSender().isAutoPolicySatisfiedNow() && PBService.isRunning()) {
            lastFiredSeconds = nowSeconds;
            Log.i(LOG_TAG, "Legacy network recovery detected; triggering retry");
            PBApplication.getMediaStore().sync();
        }
    }
}

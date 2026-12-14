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
package fr.s13d.photobackup.about;

import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import fr.s13d.photobackup.BuildConfig;
import fr.s13d.photobackup.PBConstants;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.databinding.ActivityAboutBinding;
import fr.s13d.photobackup.ui.PBBaseActivity;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.updates.HaokeUpdateModels.ResultKind;
import fr.s13d.photobackup.updates.HaokeUpdateRuntime;
import fr.s13d.photobackup.updates.UpdateAvailableDialog;
import fr.s13d.photobackup.util.PBEdgeToEdgeHelper;
import fr.s13d.photobackup.util.PBTactileMotion;

/**
 * About screen preserving upstream PhotoBackup attribution, full open-source licenses,
 * user-clicked external browser link to Haoke Tools (https://haoke.org), and manual
 * signed Haoke update verification.
 */
public class PBAboutActivity extends PBBaseActivity {

    private ActivityAboutBinding binding;
    private HaokeUpdateRuntime updateRuntime;
    @Nullable
    private AlertDialog activeUpdateDialog;

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAboutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        PBEdgeToEdgeHelper.apply(this, binding.rootContainer);

        binding.btnBack.setOnClickListener(v -> finish());
        setTitle(R.string.about_title);
        PBTactileMotion.attachPressFeedback(binding.btnBack, binding.oslButton);

        binding.versionTextView.setText(getString(
                R.string.app_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));

        updateRuntime = new HaokeUpdateRuntime(this, new HaokeUpdateRuntime.UiCallbacks() {
            @Override
            public boolean canPresentOfferNow() {
                return !isFinishing() && !isDestroyed();
            }

            @Override
            public void showUpdateOffer(@NonNull final Release release,
                                        @NonNull final HaokeUpdateRuntime runtime) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (activeUpdateDialog != null && activeUpdateDialog.isShowing()) {
                    activeUpdateDialog.dismiss();
                }
                activeUpdateDialog = UpdateAvailableDialog.show(PBAboutActivity.this, release, runtime);
            }

            @Override
            public void showManualStatus(@NonNull final ResultKind kind, @Nullable final String errorCode) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                final int msgRes;
                switch (kind) {
                    case CURRENT:
                        msgRes = R.string.update_status_current;
                        break;
                    case NONE:
                    case WITHDRAWN:
                        msgRes = R.string.update_status_none;
                        break;
                    case INCOMPATIBLE:
                        msgRes = R.string.update_status_incompatible;
                        break;
                    default:
                        msgRes = R.string.update_status_error;
                        break;
                }
                Toast.makeText(PBAboutActivity.this, msgRes, Toast.LENGTH_LONG).show();
            }

            @Override
            public void openExternalUrl(@NonNull final String url) {
                openExternalBrowser(url);
            }
        });

        binding.rowUpstreamSite.setOnClickListener(v ->
                openExternalBrowser(PBConstants.UPSTREAM_WEBSITE_URL));

        binding.rowHaokeTools.setOnClickListener(v ->
                openExternalBrowser(PBConstants.HAOKE_TOOLS_URL));

        binding.rowCheckUpdates.setOnClickListener(v -> {
            Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show();
            updateRuntime.checkManual();
        });

        binding.oslButton.setOnClickListener(v -> showOpenSourceLicensesDialog());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeUpdateDialog != null && activeUpdateDialog.isShowing()) {
            activeUpdateDialog.dismiss();
        }
        if (updateRuntime != null) {
            updateRuntime.dispose();
        }
    }

    private void showOpenSourceLicensesDialog() {
        final String notices = ""
                + "PhotoBackup Android Client\n"
                + "Copyright (C) 2013-2016 Stéphane Péchard\n"
                + "License: GNU General Public License (GPLv2 / GPLv3+)\n"
                + "https://github.com/PhotoBackup/client-android\n\n"
                + "AndroidX Libraries & Material Components for Android\n"
                + "Copyright (C) The Android Open Source Project\n"
                + "License: Apache License 2.0\n\n"
                + "OkHttp & Okio\n"
                + "Copyright (C) Square, Inc.\n"
                + "License: Apache License 2.0\n"
                + "https://square.github.io/okhttp/\n\n"
                + "SMBJ (SMB2/SMB3 Client)\n"
                + "Copyright (C) Jeroen van Erp (hierynomus)\n"
                + "License: Apache License 2.0\n"
                + "https://github.com/hierynomus/smbj\n\n"
                + "ZXing & zxing-android-embedded\n"
                + "Copyright (C) ZXing Authors & Journey Mobile\n"
                + "License: Apache License 2.0";

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.licenses_dialog_title)
                .setMessage(notices)
                .setPositiveButton(R.string.close, null)
                .show();
    }
}

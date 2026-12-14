package fr.s13d.photobackup.ui;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.io.InputStream;

import fr.s13d.photobackup.PBApplication;
import fr.s13d.photobackup.R;
import fr.s13d.photobackup.databinding.ActivityServerConfigBinding;
import fr.s13d.photobackup.transport.PBServerProfile;
import fr.s13d.photobackup.util.PBEdgeToEdgeHelper;
import fr.s13d.photobackup.util.PBPermissionHelper;
import fr.s13d.photobackup.util.PBPreferenceMigrator;
import fr.s13d.photobackup.util.PBQrCodeHelper;
import fr.s13d.photobackup.util.PBTactileMotion;

/**
 * Style C Soft Tactile 2.5D server configuration screen (PhotoBackup, WebDAV, SMB2/3)
 * with tactile 3-segment switcher, QR import/export, setup guide and live connection testing.
 */
public class PBServerConfigActivity extends PBBaseActivity {

    private static final int REQ_CAMERA_FOR_QR = 301;

    private ActivityServerConfigBinding binding;
    private SharedPreferences prefs;
    private PBServerProfile.BackendType selectedBackend = PBServerProfile.BackendType.PHOTOBACKUP;
    private String importedPhotoBackupPassHash = "";

    private final ActivityResultLauncher<ScanOptions> qrScanLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() != null) {
                    applyQrImport(result.getContents());
                }
            });

    private final ActivityResultLauncher<String> qrImagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) {
                    decodeQrFromImageUri(uri);
                }
            });

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityServerConfigBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        PBEdgeToEdgeHelper.apply(this, binding.rootContainer);
        setTitle(R.string.server_pref_title);

        binding.btnBack.setOnClickListener(v -> finish());
        prefs = PBPreferenceMigrator.getDefaultPrefs(this);
        populateFromProfile(PBServerProfile.fromPrefs(prefs));
        setupListeners();
        PBTactileMotion.attachPressFeedback(
                binding.btnBack,
                binding.btnScanQr,
                binding.btnExportQr,
                binding.btnSetupGuide,
                binding.btnTestConnection,
                binding.btnSaveServer
        );
        PBTactileMotion.styleSwitches(
                binding.selfSignedSwitch,
                binding.organizeByDateSwitch,
                binding.basicAuthSwitch
        );
    }

    private void populateFromProfile(@NonNull final PBServerProfile profile) {
        selectedBackend = profile.backendType;
        importedPhotoBackupPassHash = profile.photoBackupPassHash;

        binding.serverUrlInput.setText(profile.primaryUrl);
        binding.fallbackUrlInput.setText(profile.fallbackUrl);
        binding.serverPasswordInput.setText("");
        if (!profile.photoBackupPassHash.isEmpty()) {
            binding.serverPasswordHelperText.setText(R.string.server_password_summary_set);
            binding.serverPasswordInput.setHint(R.string.server_password_hint_keep);
        } else {
            binding.serverPasswordHelperText.setText(R.string.server_password_summary);
            binding.serverPasswordInput.setHint(R.string.server_password_hint);
        }

        binding.webdavUserInput.setText(profile.webDavUser);
        binding.webdavPassInput.setText(profile.webDavPass);

        binding.smbHostInput.setText(profile.smbHost);
        binding.smbFallbackHostInput.setText(profile.smbFallbackHost);
        binding.smbPortInput.setText(String.valueOf(profile.smbPort));
        binding.smbShareInput.setText(profile.smbShare);
        binding.smbPathInput.setText(profile.smbSubPath);
        binding.smbUserInput.setText(profile.smbUser);
        binding.smbPassInput.setText(profile.smbPass);
        binding.smbDomainInput.setText(profile.smbDomain);

        binding.organizeByDateSwitch.setChecked(profile.organizeByDate);
        binding.selfSignedSwitch.setChecked(profile.trustSelfSigned);
        binding.basicAuthSwitch.setChecked(profile.useBasicAuth);
        binding.basicAuthFieldsContainer.setVisibility(profile.useBasicAuth ? View.VISIBLE : View.GONE);
        binding.basicAuthLoginInput.setText(profile.basicAuthLogin);
        binding.basicAuthPassInput.setText(profile.basicAuthPass);

        updateBackendVisibility();
    }

    private void setupListeners() {
        binding.btnBackendPhotoBackup.setOnClickListener(v -> {
            selectedBackend = PBServerProfile.BackendType.PHOTOBACKUP;
            updateBackendVisibility();
        });
        binding.btnBackendWebDav.setOnClickListener(v -> {
            selectedBackend = PBServerProfile.BackendType.WEBDAV;
            updateBackendVisibility();
        });
        binding.btnBackendSmb.setOnClickListener(v -> {
            selectedBackend = PBServerProfile.BackendType.SMB;
            updateBackendVisibility();
        });

        binding.basicAuthSwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                binding.basicAuthFieldsContainer.setVisibility(isChecked ? View.VISIBLE : View.GONE));

        binding.btnScanQr.setOnClickListener(v -> showScanSourceDialog());
        binding.btnExportQr.setOnClickListener(v -> showExportQrDialog());
        binding.btnSetupGuide.setOnClickListener(v -> showSetupGuideDialog());

        binding.btnTestConnection.setOnClickListener(v -> runConnectionTest());
        binding.btnSaveServer.setOnClickListener(v -> saveAndFinish());

        attachPasswordToggle(binding.serverPasswordInput, binding.btnToggleServerPass);
        attachPasswordToggle(binding.webdavPassInput, binding.btnToggleWebdavPass);
        attachPasswordToggle(binding.smbPassInput, binding.btnToggleSmbPass);
        attachPasswordToggle(binding.basicAuthPassInput, binding.btnToggleBasicPass);
    }

    private void attachPasswordToggle(@NonNull final EditText input, @NonNull final ImageButton toggle) {
        toggle.setOnClickListener(v -> {
            final boolean showing = input.getTransformationMethod() instanceof HideReturnsTransformationMethod;
            final int sel = input.getSelectionEnd();
            if (showing) {
                input.setTransformationMethod(PasswordTransformationMethod.getInstance());
                toggle.setAlpha(0.72f);
            } else {
                input.setTransformationMethod(HideReturnsTransformationMethod.getInstance());
                toggle.setAlpha(1.0f);
            }
            if (sel >= 0) {
                input.setSelection(Math.min(sel, input.getText().length()));
            }
        });
        toggle.setAlpha(0.72f);
    }

    private void updateBackendVisibility() {
        final boolean isPhotoBackup = selectedBackend == PBServerProfile.BackendType.PHOTOBACKUP;
        final boolean isWebDav = selectedBackend == PBServerProfile.BackendType.WEBDAV;
        final boolean isSmb = selectedBackend == PBServerProfile.BackendType.SMB;

        styleSegmentButton(binding.btnBackendPhotoBackup, isPhotoBackup);
        styleSegmentButton(binding.btnBackendWebDav, isWebDav);
        styleSegmentButton(binding.btnBackendSmb, isSmb);

        binding.httpBackendCard.setVisibility(isSmb ? View.GONE : View.VISIBLE);
        binding.smbBackendCard.setVisibility(isSmb ? View.VISIBLE : View.GONE);
        binding.photoBackupPasswordContainer.setVisibility(isPhotoBackup ? View.VISIBLE : View.GONE);
        binding.webdavCredentialsContainer.setVisibility(isWebDav ? View.VISIBLE : View.GONE);
        binding.basicAuthCard.setVisibility(isPhotoBackup ? View.VISIBLE : View.GONE);
        binding.organizeByDateCard.setVisibility(isPhotoBackup ? View.GONE : View.VISIBLE);

        if (isWebDav) {
            binding.serverUrlInput.setHint(R.string.server_webdav_url_hint);
            binding.serverUrlHelperText.setText(R.string.server_webdav_url_summary);
        } else {
            binding.serverUrlInput.setHint(R.string.server_url_hint);
            binding.serverUrlHelperText.setText(R.string.server_url_summary);
        }
        binding.serverUrlInput.setError(null);
        binding.serverPasswordInput.setError(null);
        binding.smbHostInput.setError(null);
        binding.smbShareInput.setError(null);
    }

    private void styleSegmentButton(@NonNull final TextView tab, final boolean active) {
        if (active) {
            tab.setBackgroundResource(R.drawable.bg_tactile_btn_primary);
            tab.setTextColor(ContextCompat.getColor(this, R.color.pb_on_primary));
        } else {
            tab.setBackground(null);
            tab.setTextColor(ContextCompat.getColor(this, R.color.pb_text_secondary));
        }
    }

    @NonNull
    private PBServerProfile buildProfileFromUi() {
        final String typedPbPass = textOf(binding.serverPasswordInput);
        final String effectivePbHash = !typedPbPass.isEmpty()
                ? PBPreferenceMigrator.hashServerPasswordSha512(typedPbPass)
                : importedPhotoBackupPassHash;

        int smbPort = 445;
        try {
            final String p = textOf(binding.smbPortInput).trim();
            if (!p.isEmpty()) {
                smbPort = Integer.parseInt(p);
            }
        } catch (NumberFormatException ignored) {
            smbPort = 445;
        }

        return new PBServerProfile(
                selectedBackend,
                textOf(binding.serverUrlInput),
                textOf(binding.fallbackUrlInput),
                effectivePbHash,
                binding.basicAuthSwitch.isChecked(),
                textOf(binding.basicAuthLoginInput),
                textOf(binding.basicAuthPassInput),
                binding.selfSignedSwitch.isChecked(),
                textOf(binding.webdavUserInput),
                textOf(binding.webdavPassInput),
                textOf(binding.smbHostInput),
                textOf(binding.smbFallbackHostInput),
                smbPort,
                textOf(binding.smbShareInput),
                textOf(binding.smbPathInput),
                textOf(binding.smbUserInput),
                textOf(binding.smbPassInput),
                textOf(binding.smbDomainInput),
                binding.organizeByDateSwitch.isChecked()
        );
    }

    private boolean validateProfileUi(@NonNull final PBServerProfile profile) {
        binding.serverUrlInput.setError(null);
        binding.serverPasswordInput.setError(null);
        binding.smbHostInput.setError(null);
        binding.smbShareInput.setError(null);

        if (profile.backendType == PBServerProfile.BackendType.SMB) {
            boolean ok = true;
            if (profile.smbHost.isEmpty()) {
                binding.smbHostInput.setError(getString(R.string.toast_smb_required));
                ok = false;
            }
            if (profile.smbShare.isEmpty()) {
                binding.smbShareInput.setError(getString(R.string.toast_smb_required));
                ok = false;
            }
            return ok;
        }

        if (!PBPreferenceMigrator.isValidServerUrl(profile.primaryUrl)) {
            binding.serverUrlInput.setError(getString(R.string.toast_urisyntaxexception));
            return false;
        }
        if (profile.backendType == PBServerProfile.BackendType.PHOTOBACKUP && profile.photoBackupPassHash.isEmpty()) {
            binding.serverPasswordInput.setError(getString(R.string.toast_serverpassempty));
            return false;
        }
        return true;
    }

    private void runConnectionTest() {
        final PBServerProfile profile = buildProfileFromUi();
        if (!validateProfileUi(profile)) {
            return;
        }
        binding.btnTestConnection.setEnabled(false);
        binding.testResultText.setVisibility(View.VISIBLE);
        binding.testResultText.setBackgroundResource(R.drawable.bg_tactile_well);
        binding.testResultText.setText(R.string.server_testing);
        binding.testResultText.setTextColor(ContextCompat.getColor(this, R.color.pb_text_secondary));

        PBApplication.getMediaSender().testProfile(profile, (success, message, redirectedBaseUrl) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            binding.btnTestConnection.setEnabled(true);
            binding.testResultText.setVisibility(View.VISIBLE);
            binding.testResultText.setBackgroundResource(
                    success ? R.drawable.bg_tactile_success_banner : R.drawable.bg_tactile_error_banner);
            binding.testResultText.setText((success ? "✓ " : "✕ ") + message);
            binding.testResultText.setTextColor(ContextCompat.getColor(
                    this, success ? R.color.pb_status_saved : R.color.pb_status_error));
            if (success && redirectedBaseUrl != null && !redirectedBaseUrl.isEmpty()
                    && profile.backendType == PBServerProfile.BackendType.PHOTOBACKUP) {
                binding.serverUrlInput.setText(redirectedBaseUrl);
            }
        });
    }

    private void saveAndFinish() {
        final PBServerProfile profile = buildProfileFromUi();
        if (!validateProfileUi(profile)) {
            return;
        }
        profile.saveToPrefs(prefs);
        Toast.makeText(this, R.string.server_saved_toast, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void showScanSourceDialog() {
        final String[] options = new String[]{
                getString(R.string.action_scan_qr),
                getString(R.string.qr_scan_from_image)
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_scan_qr)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        launchCameraQrScanner();
                    } else {
                        qrImagePickerLauncher.launch("image/*");
                    }
                })
                .show();
    }

    private void launchCameraQrScanner() {
        if (!PBPermissionHelper.isGranted(this, Manifest.permission.CAMERA)) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_FOR_QR);
            return;
        }
        final ScanOptions opts = new ScanOptions();
        opts.setCaptureActivity(PBQrCaptureActivity.class);
        opts.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        opts.setPrompt(getString(R.string.qr_scan_prompt));
        opts.setBeepEnabled(false);
        opts.setOrientationLocked(true);
        qrScanLauncher.launch(opts);
    }

    private void decodeQrFromImageUri(@NonNull final Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                Toast.makeText(this, R.string.qr_import_invalid, Toast.LENGTH_LONG).show();
                return;
            }
            final Bitmap bitmap = BitmapFactory.decodeStream(is);
            if (bitmap == null) {
                Toast.makeText(this, R.string.qr_import_invalid, Toast.LENGTH_LONG).show();
                return;
            }
            final String decoded = PBQrCodeHelper.decodeQrFromBitmap(bitmap);
            bitmap.recycle();
            if (decoded == null) {
                Toast.makeText(this, R.string.qr_import_invalid, Toast.LENGTH_LONG).show();
            } else {
                applyQrImport(decoded);
            }
        } catch (Exception e) {
            Toast.makeText(this, R.string.qr_import_invalid, Toast.LENGTH_LONG).show();
        }
    }

    private void applyQrImport(@NonNull final String contents) {
        final PBServerProfile parsed = PBServerProfile.fromQrPayload(contents, buildProfileFromUi());
        if (parsed == null) {
            Toast.makeText(this, R.string.qr_import_invalid, Toast.LENGTH_LONG).show();
            return;
        }
        populateFromProfile(parsed);
        Toast.makeText(this, R.string.qr_import_success, Toast.LENGTH_LONG).show();
    }

    private void showExportQrDialog() {
        final PBServerProfile profile = buildProfileFromUi();
        final int pad = (int) (20 * getResources().getDisplayMetrics().density);
        final int qrSize = (int) (230 * getResources().getDisplayMetrics().density);

        final LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.setPadding(pad, pad / 2, pad, 0);

        final TextView desc = new TextView(this);
        desc.setText(R.string.qr_export_desc);
        desc.setTextSize(13f);
        desc.setTextColor(ContextCompat.getColor(this, R.color.pb_text_secondary));
        container.addView(desc);

        final ImageView qrImage = new ImageView(this);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(qrSize, qrSize);
        lp.topMargin = pad / 2;
        qrImage.setLayoutParams(lp);
        container.addView(qrImage);

        final MaterialCheckBox includeCreds = new MaterialCheckBox(this);
        includeCreds.setText(R.string.qr_export_include_creds);
        includeCreds.setChecked(false);
        container.addView(includeCreds);

        final Runnable refreshQr = () -> {
            try {
                final String payload = profile.toQrPayload(includeCreds.isChecked());
                final Bitmap bmp = PBQrCodeHelper.generateQrBitmap(payload, qrSize);
                if (bmp != null) {
                    qrImage.setImageBitmap(bmp);
                } else {
                    Toast.makeText(this, R.string.qr_generate_failed, Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, R.string.qr_generate_failed, Toast.LENGTH_SHORT).show();
            }
        };
        includeCreds.setOnCheckedChangeListener((buttonView, isChecked) -> refreshQr.run());
        refreshQr.run();

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.qr_export_title)
                .setView(container)
                .setPositiveButton(R.string.close, null)
                .show();
    }

    private void showSetupGuideDialog() {
        final int bodyRes;
        final String copyCommand;
        switch (selectedBackend) {
            case WEBDAV:
                bodyRes = R.string.guide_webdav_body;
                copyCommand = "rclone serve webdav /path/to/photos --addr :8080 --user admin --pass 123456";
                break;
            case SMB:
                bodyRes = R.string.guide_smb_body;
                copyCommand = null;
                break;
            case PHOTOBACKUP:
            default:
                bodyRes = R.string.guide_photobackup_body;
                copyCommand = "docker run -d -p 8420:8420 -v /path/to/photos:/photos -e PHOTOBACKUP_PASSWORD=yourpass photobackup/server";
                break;
        }

        final MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.guide_dialog_title)
                .setMessage(bodyRes)
                .setPositiveButton(R.string.close, null);

        if (copyCommand != null) {
            builder.setNeutralButton(R.string.guide_copy_command, (dialog, which) -> {
                final ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("PhotoBackup Server Command", copyCommand));
                    Toast.makeText(this, R.string.guide_copied_toast, Toast.LENGTH_SHORT).show();
                }
            });
        }
        builder.show();
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA_FOR_QR) {
            if (PBPermissionHelper.isGranted(this, Manifest.permission.CAMERA)) {
                launchCameraQrScanner();
            } else {
                Toast.makeText(this, R.string.toast_camera_permission_denied, Toast.LENGTH_LONG).show();
            }
        }
    }

    @NonNull
    private static String textOf(@NonNull final EditText editText) {
        return editText.getText() != null ? editText.getText().toString() : "";
    }
}

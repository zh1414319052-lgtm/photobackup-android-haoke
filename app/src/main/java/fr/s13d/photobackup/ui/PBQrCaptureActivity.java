package fr.s13d.photobackup.ui;

import android.content.Context;

import com.journeyapps.barcodescanner.CaptureActivity;

import fr.s13d.photobackup.util.PBLocaleManager;

/**
 * Portrait-oriented QR scanner Activity preserving system primary-language localization.
 */
public class PBQrCaptureActivity extends CaptureActivity {

    @Override
    protected void attachBaseContext(final Context newBase) {
        super.attachBaseContext(PBLocaleManager.wrapContext(newBase));
    }
}

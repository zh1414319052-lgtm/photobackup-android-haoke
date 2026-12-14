package fr.s13d.photobackup.ui;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import fr.s13d.photobackup.R;
import fr.s13d.photobackup.util.PBLocaleManager;

/**
 * Base Activity enforcing the system primary-language contract across launches,
 * resumptions and system configuration changes.
 */
public abstract class PBBaseActivity extends AppCompatActivity {

    private String appliedLocaleKey;

    @Override
    protected void attachBaseContext(final Context newBase) {
        final Context wrapped = PBLocaleManager.wrapContext(newBase);
        appliedLocaleKey = PBLocaleManager.getLocaleKey(PBLocaleManager.getEffectiveLocale());
        super.attachBaseContext(wrapped);
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (appliedLocaleKey == null) {
            appliedLocaleKey = PBLocaleManager.getLocaleKey(PBLocaleManager.getEffectiveLocale());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        final String currentKey = PBLocaleManager.getLocaleKey(PBLocaleManager.getEffectiveLocale());
        if (appliedLocaleKey != null && !appliedLocaleKey.equals(currentKey)) {
            appliedLocaleKey = currentKey;
            recreate();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        final String currentKey = PBLocaleManager.getLocaleKey(PBLocaleManager.getEffectiveLocale());
        if (appliedLocaleKey != null && !appliedLocaleKey.equals(currentKey)) {
            appliedLocaleKey = currentKey;
            recreate();
        }
    }

    protected void openExternalBrowser(@NonNull final String url) {
        try {
            final Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, getString(R.string.toast_open_browser_failed, url), Toast.LENGTH_LONG).show();
        }
    }
}

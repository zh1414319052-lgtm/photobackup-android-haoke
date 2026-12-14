/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */
package fr.s13d.photobackup.updates;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import fr.s13d.photobackup.R;
import fr.s13d.photobackup.updates.HaokeUpdateModels.Release;
import fr.s13d.photobackup.util.PBLocaleManager;

/**
 * Style C Soft Tactile 2.5D ceramic update notification dialog displaying plain-text release notes
 * (never rendered as HTML) with Download, Version Page, Later (24h) and Ignore actions.
 */
public final class UpdateAvailableDialog {

    private UpdateAvailableDialog() {
    }

    @NonNull
    public static AlertDialog show(@NonNull final Context context,
                                   @NonNull final Release release,
                                   @NonNull final HaokeUpdateRuntime runtime) {
        final boolean zh = "zh-CN".equals(PBLocaleManager.getLocaleKey(PBLocaleManager.getEffectiveLocale()));
        String notes = zh
                ? (release.notesZh != null && !release.notesZh.trim().isEmpty() ? release.notesZh : release.notesEn)
                : (release.notesEn != null && !release.notesEn.trim().isEmpty() ? release.notesEn : release.notesZh);
        if (notes == null || notes.trim().isEmpty()) {
            notes = context.getString(R.string.update_notes_empty);
        }

        final float density = context.getResources().getDisplayMetrics().density;
        final int padH = Math.round(20f * density);
        final int padV = Math.round(14f * density);
        final int primary = ContextCompat.getColor(context, R.color.pb_primary);
        final int inkPrimary = ContextCompat.getColor(context, R.color.pb_text_primary);

        final LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, Math.round(8f * density));

        final TextView versionView = new TextView(context);
        versionView.setText(context.getString(R.string.update_dialog_version, release.versionName));
        versionView.setTextColor(primary);
        versionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        versionView.setTypeface(Typeface.DEFAULT_BOLD);
        container.addView(versionView);

        final TextView notesView = new TextView(context);
        // Strictly plain text; never parse remote release notes as HTML.
        notesView.setText(notes);
        notesView.setTextColor(inkPrimary);
        notesView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        notesView.setLineSpacing(0f, 1.35f);
        notesView.setTextIsSelectable(true);
        final LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = Math.round(10f * density);
        notesView.setLayoutParams(nlp);
        container.addView(notesView);

        final TextView pageLink = new TextView(context);
        pageLink.setText(R.string.update_action_version_page);
        pageLink.setTextColor(primary);
        pageLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        pageLink.setTypeface(Typeface.DEFAULT_BOLD);
        pageLink.setPadding(0, Math.round(14f * density), 0, Math.round(4f * density));
        pageLink.setClickable(true);
        pageLink.setFocusable(true);
        pageLink.setOnClickListener(v -> runtime.onUserOpenVersionPage());
        container.addView(pageLink);

        final ScrollView scrollView = new ScrollView(context);
        scrollView.addView(container);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.update_dialog_title)
                .setView(scrollView)
                .setPositiveButton(R.string.update_action_download, (d, which) -> runtime.onUserOpenDownload())
                .setNeutralButton(R.string.update_action_later, (d, which) -> runtime.onUserLater())
                .setNegativeButton(R.string.update_action_ignore, (d, which) -> runtime.onUserIgnore())
                .create();

        dialog.setOnDismissListener(d -> runtime.onOfferDismissed());
        dialog.show();
        return dialog;
    }
}

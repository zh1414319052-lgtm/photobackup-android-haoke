package fr.s13d.photobackup.util;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.SwitchCompat;

/**
 * Tactile 2.5D micro-motion helper following android-motion.md:
 * - Physical press-down scale (0.972) with crisp spring release
 * - Smooth progress bar interpolation
 * - API 21+ safe Reduce Motion check (ValueAnimator.areAnimatorsEnabled on API 26+,
 *   ANIMATOR_DURATION_SCALE fallback on API 21-25).
 */
public final class PBTactileMotion {

    private static final float PRESS_SCALE = 0.972f;
    private static final long PRESS_DURATION_MS = 85L;
    private static final long RELEASE_DURATION_MS = 160L;

    private PBTactileMotion() {
    }

    private static boolean areAnimatorsEnabledCompat(@NonNull final Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return ValueAnimator.areAnimatorsEnabled();
        }
        try {
            return Settings.Global.getFloat(
                    context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1.0f
            ) > 0f;
        } catch (Exception ignored) {
            return true;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressFeedback(@NonNull final View... views) {
        for (final View view : views) {
            if (view == null) {
                continue;
            }
            view.setOnTouchListener((v, event) -> {
                if (!areAnimatorsEnabledCompat(v.getContext())) {
                    return false;
                }
                final int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    v.animate().cancel();
                    v.animate()
                            .scaleX(PRESS_SCALE)
                            .scaleY(PRESS_SCALE)
                            .setDuration(PRESS_DURATION_MS)
                            .setInterpolator(new AccelerateDecelerateInterpolator())
                            .start();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.animate().cancel();
                    v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(RELEASE_DURATION_MS)
                            .setInterpolator(new OvershootInterpolator(1.1f))
                            .start();
                }
                return false;
            });
        }
    }

    public static void setProgressSmooth(@NonNull final ProgressBar bar, final int targetPercent) {
        final int clamped = Math.max(0, Math.min(100, targetPercent));
        if (!areAnimatorsEnabledCompat(bar.getContext()) || bar.getProgress() == clamped) {
            bar.setProgress(clamped);
            return;
        }
        final ObjectAnimator anim = ObjectAnimator.ofInt(bar, "progress", bar.getProgress(), clamped);
        anim.setDuration(150L);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.start();
    }

    /**
     * Clears Material 3 / OEM default switch tint lists so the sculpted ceramic
     * 2.5D thumb and pine-teal recessed track render true to Style C.
     */
    public static void styleSwitches(@NonNull final SwitchCompat... switches) {
        for (final SwitchCompat sw : switches) {
            if (sw == null) {
                continue;
            }
            sw.setThumbTintList(null);
            sw.setTrackTintList(null);
            sw.setThumbResource(fr.s13d.photobackup.R.drawable.pb_switch_thumb);
            sw.setTrackResource(fr.s13d.photobackup.R.drawable.pb_switch_track);
        }
    }
}

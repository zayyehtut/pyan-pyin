package app.pyanpyin.extension.youtube.shadowing;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Lightweight, touch-pass-through overlay attached to YouTubePlayerOverlaysLayout.
 * Shows a subtle top-right SH chip (plus blind/peek button when active) and a minimal
 * bottom 3-button thumb bar (Prev / Repeat / Next-or-Resume) ONLY while Shadowing Mode is ON.
 */
final class ShadowingOverlayLayout extends FrameLayout {

    private final ShadowingController controller;
    private final LinearLayout topCluster;
    private final TextView chipButton;
    private final TextView blindButton;
    private final LinearLayout bottomBar;
    private final TextView prevButton;
    private final TextView repeatButton;
    private final TextView nextButton;

    ShadowingOverlayLayout(Context context, ShadowingController controller) {
        super(context);
        this.controller = controller;
        setClickable(false);
        setFocusable(false);
        setClipChildren(false);
        setClipToPadding(false);
        setTranslationZ(dp(64));

        // Top-right toggle cluster: [SH] [👁]
        topCluster = new LinearLayout(context);
        topCluster.setOrientation(LinearLayout.HORIZONTAL);
        topCluster.setGravity(Gravity.CENTER_VERTICAL);

        blindButton = createPillButton(context, "\ud83d\udc41", 15f);
        blindButton.setMinWidth(dp(40));
        blindButton.setMinimumWidth(dp(40));
        blindButton.setMinHeight(dp(36));
        blindButton.setMinimumHeight(dp(36));
        blindButton.setPadding(dp(10), 0, dp(10), 0);
        blindButton.setContentDescription("Blind listening / peek subtitle");
        blindButton.setVisibility(GONE);
        blindButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            controller.onBlindOrPeekClicked();
        });
        LinearLayout.LayoutParams blindLp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(36));
        blindLp.setMarginEnd(dp(6));
        topCluster.addView(blindButton, blindLp);

        chipButton = createPillButton(context, "SH", 12f);
        chipButton.setTypeface(Typeface.DEFAULT_BOLD);
        chipButton.setMinWidth(dp(48));
        chipButton.setMinimumWidth(dp(48));
        chipButton.setMinHeight(dp(36));
        chipButton.setMinimumHeight(dp(36));
        chipButton.setPadding(dp(12), 0, dp(12), 0);
        chipButton.setContentDescription("Toggle Shadowing Mode (long-press for settings)");
        chipButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            controller.toggleShadowing();
        });
        chipButton.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showSettingsDialog(v.getContext());
            return true;
        });
        topCluster.addView(chipButton, new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, dp(36)));

        LayoutParams topLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        topLp.topMargin = dp(52);
        topLp.setMarginEnd(dp(12));
        addView(topCluster, topLp);

        // Bottom slim 3-button thumb bar: [◀] [↻] [▶]
        bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setBackground(makeRoundedBg(Color.parseColor("#CC12141A"), dp(22),
                Color.parseColor("#33FFFFFF"), dp(1)));
        bottomBar.setPadding(dp(6), dp(3), dp(6), dp(3));
        bottomBar.setVisibility(GONE);

        prevButton = createBarButton(context, "\u25c0", "Previous sentence");
        prevButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            controller.onPrevSentence();
        });

        repeatButton = createBarButton(context, "\u21bb", "Repeat sentence");
        repeatButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            controller.onRepeatSentence();
        });

        nextButton = createBarButton(context, "\u25b6", "Next sentence or resume");
        nextButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            controller.onNextOrResume();
        });

        bottomBar.addView(prevButton, new LinearLayout.LayoutParams(dp(52), dp(44)));
        bottomBar.addView(repeatButton, new LinearLayout.LayoutParams(dp(52), dp(44)));
        bottomBar.addView(nextButton, new LinearLayout.LayoutParams(dp(52), dp(44)));

        LayoutParams bottomLp = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bottomLp.bottomMargin = dp(48);
        addView(bottomBar, bottomLp);

        renderState(false, ShadowingSettings.PauseMode.AUTO_13X, false, false, false, 0L, false);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        boolean landscape = w > h;
        LayoutParams topLp = (LayoutParams) topCluster.getLayoutParams();
        if (topLp != null) {
            int newTop = dp(landscape ? 16 : 52);
            if (topLp.topMargin != newTop) {
                topLp.topMargin = newTop;
                topCluster.setLayoutParams(topLp);
            }
        }
        LayoutParams bottomLp = (LayoutParams) bottomBar.getLayoutParams();
        if (bottomLp != null) {
            int newBottom = dp(landscape ? 68 : 48);
            if (bottomLp.bottomMargin != newBottom) {
                bottomLp.bottomMargin = newBottom;
                bottomBar.setLayoutParams(bottomLp);
            }
        }
    }

    void renderState(
            boolean active,
            ShadowingSettings.PauseMode pauseMode,
            boolean blindEnabled,
            boolean peeking,
            boolean hasChunks,
            long pauseRemainingMs,
            boolean inShadowPause
    ) {
        if (!active) {
            chipButton.setText("SH");
            chipButton.setAlpha(0.55f);
            chipButton.setTextColor(Color.WHITE);
            chipButton.setBackground(makeRoundedBg(Color.parseColor("#88101218"), dp(18),
                    Color.parseColor("#33FFFFFF"), dp(1)));
            blindButton.setVisibility(GONE);
            bottomBar.setVisibility(GONE);
            return;
        }

        chipButton.setAlpha(0.95f);
        chipButton.setTextColor(Color.WHITE);
        if (inShadowPause) {
            if (pauseMode == ShadowingSettings.PauseMode.WAIT_FOR_TAP) {
                chipButton.setText("\u23f8 Tap \u25b6");
            } else {
                long tenths = Math.max(0L, (pauseRemainingMs + 50L) / 100L);
                long secs = tenths / 10L;
                long frac = tenths % 10L;
                chipButton.setText("\u23f8 " + secs + "." + frac + "s");
            }
            chipButton.setBackground(makeRoundedBg(Color.parseColor("#E6B45309"), dp(18),
                    Color.parseColor("#66FCD34D"), dp(1)));
        } else if (!hasChunks) {
            chipButton.setText("SH \u00b7 CC?");
            chipButton.setBackground(makeRoundedBg(Color.parseColor("#CC374151"), dp(18),
                    Color.parseColor("#44FFFFFF"), dp(1)));
        } else {
            chipButton.setText("SH " + pauseMode.shortLabel);
            chipButton.setBackground(makeRoundedBg(Color.parseColor("#D90F766E"), dp(18),
                    Color.parseColor("#555EEAD4"), dp(1)));
        }

        blindButton.setVisibility(VISIBLE);
        if (!blindEnabled) {
            blindButton.setAlpha(0.65f);
            blindButton.setBackground(makeRoundedBg(Color.parseColor("#9912141A"), dp(18),
                    Color.parseColor("#44FFFFFF"), dp(1)));
        } else if (peeking) {
            blindButton.setAlpha(0.95f);
            blindButton.setBackground(makeRoundedBg(Color.parseColor("#D90F766E"), dp(18),
                    Color.parseColor("#885EEAD4"), dp(1)));
        } else {
            blindButton.setAlpha(0.95f);
            blindButton.setBackground(makeRoundedBg(Color.parseColor("#CC1E1B4B"), dp(18),
                    Color.parseColor("#88818CF8"), dp(1)));
        }

        bottomBar.setVisibility(VISIBLE);
        if (inShadowPause) {
            nextButton.setTextColor(Color.parseColor("#FCD34D"));
            nextButton.setBackground(makeRoundedBg(Color.parseColor("#55B45309"), dp(18), 0, 0));
        } else {
            nextButton.setTextColor(Color.WHITE);
            nextButton.setBackground(null);
        }
    }

    private void showSettingsDialog(Context context) {
        Context dialogContext = findActivity(context);
        if (dialogContext == null) dialogContext = context;
        ShadowingSettings.PauseMode[] modes = ShadowingSettings.PauseMode.values();
        String[] labels = new String[modes.length + 1];
        ShadowingSettings.PauseMode currentMode = controller.getPauseMode();
        boolean blind = controller.isBlindEnabled();
        for (int i = 0; i < modes.length; i++) {
            String prefix = (modes[i] == currentMode) ? "\u25cf " : "\u25cb ";
            labels[i] = prefix + modes[i].displayName;
        }
        labels[modes.length] = (blind ? "\u2611 " : "\u2610 ") + "Blind Mode (hide subtitles until \ud83d\udc41 Peek)";

        try {
            new AlertDialog.Builder(dialogContext)
                    .setTitle("Shadowing Mode")
                    .setItems(labels, (dialog, which) -> {
                        if (which < modes.length) {
                            controller.setPauseMode(modes[which]);
                        } else {
                            controller.setBlindEnabled(!blind);
                        }
                    })
                    .setNegativeButton("Close", null)
                    .show();
        } catch (Throwable ignored) {
            // Avoid crashing if window token is detached during player transition.
        }
    }

    private static Activity findActivity(Context context) {
        Context c = context;
        int depth = 0;
        while (c instanceof ContextWrapper && depth++ < 8) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    private TextView createPillButton(Context context, String text, float sp) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private TextView createBarButton(Context context, String icon, String desc) {
        TextView tv = new TextView(context);
        tv.setText(icon);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(dp(48));
        tv.setMinHeight(dp(44));
        tv.setIncludeFontPadding(false);
        tv.setContentDescription(desc);
        return tv;
    }

    private GradientDrawable makeRoundedBg(int fillColor, int radiusPx, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}

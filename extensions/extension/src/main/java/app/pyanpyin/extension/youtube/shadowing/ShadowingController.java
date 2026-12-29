package app.pyanpyin.extension.youtube.shadowing;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runtime controller for Pyan Pyin's Shadowing Mode patch.
 * Works standalone or stacked alongside Official Morphe YouTube patches (v2.9.0-dev.6+).
 */
@SuppressWarnings("unused")
public final class ShadowingController {

    public interface PlayerBridge {
        long pyanpyin_getVideoTime();
        boolean pyanpyin_seekTo(long timeMs);
        String pyanpyin_getVideoId();
        void pyanpyin_play();
    }

    public interface TimelineBridge {
        List<Long> pyanpyin_getEventTimes();
        List<?> pyanpyin_getCuesAt(long timeMs);
    }

    public interface CueBridge {
        CharSequence pyanpyin_getFullText();
        boolean pyanpyin_isVisible();
    }

    private static final String LOG_TAG = "PyanPyinShadow";
    private static final int MAX_EVENTS = 80000;
    private static final long MAX_CUE_SAMPLES = 500000L;
    private static final long POLL_INTERVAL_MS = 75L;
    private static final long PAUSE_LEAD_MS = 80L;
    private static final long MANUAL_SCRUB_JUMP_MS = 900L;
    private static final long USER_PAUSE_STALL_MS = 350L;
    private static final long OUR_SEEK_GRACE_MS = 700L;
    private static final long RESUME_FALLBACK_DELAY_MS = 300L;

    private static final ShadowingController INSTANCE = new ShadowingController();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pyanpyin-shadowing-parser");
        t.setDaemon(true);
        return t;
    });

    private volatile WeakReference<PlayerBridge> playerRef = new WeakReference<>(null);
    private volatile WeakReference<Object> lastTimelineRef = new WeakReference<>(null);
    private volatile List<ShadowingChunker.SentenceChunk> chunks = Collections.emptyList();

    private WeakReference<ShadowingOverlayLayout> overlayRef = new WeakReference<>(null);
    private WeakReference<Context> appContextRef = new WeakReference<>(null);
    private final Map<View, Boolean> subtitleViews = new WeakHashMap<>();

    private boolean settingsLoaded = false;
    private boolean shadowingActive = false;
    private boolean playerTypeVisible = true;
    private ShadowingSettings.PauseMode pauseMode = ShadowingSettings.PauseMode.AUTO_13X;
    private boolean blindEnabled = false;
    private boolean peekingCurrentChunk = false;

    private String activeVideoId = "";
    private boolean inShadowPause = false;
    private boolean userPaused = false;
    private int lastPausedChunkIdx = -1;
    private int lastObservedChunkIdx = -1;
    private long pauseTriggerTimeMs = -1L;
    private long pauseDeadlineUptimeMs = 0L;
    private long lastPolledTimeMs = -1L;
    private long lastProgressUptimeMs = 0L;
    private long ignoreSeekUntilUptimeMs = 0L;
    private long resumeCheckBaselineTimeMs = -1L;

    private boolean polling = false;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!shadowingActive || !playerTypeVisible) {
                polling = false;
                return;
            }
            try {
                tick();
            } catch (Throwable ignored) {
                // Never disrupt playback.
            }
            if (shadowingActive && playerTypeVisible) {
                mainHandler.postDelayed(this, POLL_INTERVAL_MS);
            } else {
                polling = false;
            }
        }
    };

    private final Runnable autoResumeRunnable = new Runnable() {
        @Override
        public void run() {
            if (!inShadowPause || !shadowingActive || !playerTypeVisible) return;
            resumeFromShadowPause();
        }
    };

    private final Runnable resumeFallbackRunnable = new Runnable() {
        @Override
        public void run() {
            if (!shadowingActive || !playerTypeVisible || inShadowPause || userPaused) return;
            PlayerBridge player = playerRef.get();
            if (player == null) return;
            long nowTime = safeGetVideoTime(player);
            if (resumeCheckBaselineTimeMs >= 0L && nowTime >= 0L
                    && Math.abs(nowTime - resumeCheckBaselineTimeMs) < 80L) {
                try {
                    player.pyanpyin_play();
                } catch (Throwable ignored) {
                }
            }
            resumeCheckBaselineTimeMs = -1L;
        }
    };

    private ShadowingController() {}

    // --- Public injection points (called from patched YouTube bytecode) ---

    public static void onPlayerCreated(Object player) {
        try {
            if (!(player instanceof PlayerBridge)) return;
            PlayerBridge bridge = (PlayerBridge) player;
            INSTANCE.playerRef = new WeakReference<>(bridge);
            Log.d(LOG_TAG, "onPlayerCreated: " + player.getClass().getSimpleName());
            INSTANCE.mainHandler.post(() -> {
                String vid = safeGetVideoId(bridge);
                if (!vid.isEmpty() && !vid.equals(INSTANCE.activeVideoId)) {
                    INSTANCE.resetForNewVideo(vid);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public static void onTimelineQueried(Object timeline) {
        try {
            if (!(timeline instanceof TimelineBridge)) return;
            if (timeline == INSTANCE.lastTimelineRef.get()) return;
            INSTANCE.lastTimelineRef = new WeakReference<>(timeline);
            final TimelineBridge bridge = (TimelineBridge) timeline;
            final WeakReference<Object> token = new WeakReference<>(timeline);
            INSTANCE.bgExecutor.execute(() -> INSTANCE.extractChunksInBackground(bridge, token));
        } catch (Throwable ignored) {
        }
    }

    public static void attachOverlayRoot(View overlayRoot) {
        try {
            if (!(overlayRoot instanceof ViewGroup)) return;
            ViewGroup root = (ViewGroup) overlayRoot;
            Context ctx = root.getContext();
            if (ctx != null) {
                INSTANCE.appContextRef = new WeakReference<>(ctx.getApplicationContext());
                INSTANCE.ensureSettingsLoaded(ctx);
            }
            ShadowingOverlayLayout previous = INSTANCE.overlayRef.get();
            if (previous != null && previous.getParent() instanceof ViewGroup) {
                ((ViewGroup) previous.getParent()).removeView(previous);
            }
            ShadowingOverlayLayout overlay = new ShadowingOverlayLayout(root.getContext(), INSTANCE);
            overlay.setVisibility(INSTANCE.playerTypeVisible ? View.VISIBLE : View.GONE);
            root.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            overlay.bringToFront();
            INSTANCE.overlayRef = new WeakReference<>(overlay);
            INSTANCE.refreshOverlay();
            Log.d(LOG_TAG, "attachOverlayRoot attached to " + root.getClass().getSimpleName());
        } catch (Throwable ignored) {
        }
    }

    public static void onPlayerTypeChanged(Enum<?> playerType) {
        try {
            if (playerType == null) return;
            String name = playerType.name();
            boolean show = "WATCH_WHILE_MAXIMIZED".equals(name)
                    || "WATCH_WHILE_FULLSCREEN".equals(name)
                    || "WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN".equals(name);
            Log.d(LOG_TAG, "playerType=" + name + " show=" + show);
            INSTANCE.mainHandler.post(() -> INSTANCE.handlePlayerTypeVisibility(show));
        } catch (Throwable ignored) {
        }
    }

    public static void registerSubtitleView(View view) {
        try {
            if (view == null) return;
            if (Looper.myLooper() == Looper.getMainLooper()) {
                INSTANCE.trackAndApplySubtitleView(view);
            } else {
                INSTANCE.mainHandler.post(() -> INSTANCE.trackAndApplySubtitleView(view));
            }
        } catch (Throwable ignored) {
        }
    }

    // --- Internal extraction ---

    private void extractChunksInBackground(TimelineBridge bridge, WeakReference<Object> token) {
        try {
            List<Long> times = bridge.pyanpyin_getEventTimes();
            if (times == null || times.size() < 2 || times.size() > MAX_EVENTS) {
                return;
            }
            List<ShadowingChunker.RawCue> raw = new ArrayList<>();
            long cueSamples = 0L;
            StringBuilder lineBuilder = new StringBuilder();
            for (int i = 0; i < times.size() - 1; i++) {
                if ((i & 63) == 0 && token.get() != lastTimelineRef.get()) {
                    return;
                }
                Long startObj = times.get(i);
                Long endObj = times.get(i + 1);
                if (startObj == null || endObj == null) continue;
                long start = startObj;
                long end = endObj;
                if (start < 0L || end <= start) continue;

                List<?> cues = bridge.pyanpyin_getCuesAt(start);
                if (cues == null || cues.isEmpty()) continue;
                cueSamples += cues.size();
                if (cueSamples > MAX_CUE_SAMPLES) return;

                lineBuilder.setLength(0);
                for (Object item : cues) {
                    if (!(item instanceof CueBridge)) continue;
                    CueBridge cb = (CueBridge) item;
                    if (!cb.pyanpyin_isVisible()) continue;
                    CharSequence full = cb.pyanpyin_getFullText();
                    if (full == null) continue;
                    String cleaned = ShadowingChunker.cleanText(full.toString());
                    if (cleaned.isEmpty()) continue;
                    if (lineBuilder.length() > 0) {
                        if (lineBuilder.indexOf(cleaned) >= 0) continue;
                        lineBuilder.append(' ');
                    }
                    lineBuilder.append(cleaned);
                }
                if (lineBuilder.length() > 0) {
                    raw.add(new ShadowingChunker.RawCue(start, end, lineBuilder.toString()));
                }
            }
            if (token.get() != lastTimelineRef.get()) return;
            final List<ShadowingChunker.SentenceChunk> built = ShadowingChunker.buildChunks(raw);
            Log.d(LOG_TAG, "chunks built=" + built.size() + " from raw=" + raw.size());
            mainHandler.post(() -> {
                if (token.get() != lastTimelineRef.get()) return;
                chunks = built;
                lastPausedChunkIdx = -1;
                lastObservedChunkIdx = -1;
                refreshOverlay();
            });
        } catch (Throwable ignored) {
        }
    }

    // --- UI callbacks ---

    void toggleShadowing() {
        ensureSettingsLoaded(appContextRef.get());
        if (shadowingActive) {
            Log.d(LOG_TAG, "toggleShadowing: OFF");
            deactivateShadowing();
        } else {
            shadowingActive = true;
            Log.d(LOG_TAG, "toggleShadowing: ON chunks=" + chunks.size() + " mode=" + pauseMode);
            inShadowPause = false;
            userPaused = false;
            lastPausedChunkIdx = -1;
            lastObservedChunkIdx = -1;
            peekingCurrentChunk = false;
            PlayerBridge player = playerRef.get();
            if (player != null) {
                activeVideoId = safeGetVideoId(player);
                lastPolledTimeMs = safeGetVideoTime(player);
                lastProgressUptimeMs = SystemClock.uptimeMillis();
            }
            applySubtitleAlphaAll();
            startPolling();
            refreshOverlay();
        }
    }

    void onBlindOrPeekClicked() {
        ensureSettingsLoaded(appContextRef.get());
        if (!blindEnabled) {
            blindEnabled = true;
            peekingCurrentChunk = false;
            ShadowingSettings.setBlindMode(appContextRef.get(), true);
        } else {
            peekingCurrentChunk = !peekingCurrentChunk;
        }
        applySubtitleAlphaAll();
        refreshOverlay();
    }

    ShadowingSettings.PauseMode getPauseMode() {
        ensureSettingsLoaded(appContextRef.get());
        return pauseMode;
    }

    void setPauseMode(ShadowingSettings.PauseMode mode) {
        if (mode == null) return;
        pauseMode = mode;
        ShadowingSettings.setPauseMode(appContextRef.get(), mode);
        if (mode == ShadowingSettings.PauseMode.OFF && inShadowPause) {
            cancelCountdown();
            resumeFromShadowPause();
        } else if (mode == ShadowingSettings.PauseMode.WAIT_FOR_TAP && inShadowPause) {
            mainHandler.removeCallbacks(autoResumeRunnable);
            pauseDeadlineUptimeMs = 0L;
        }
        refreshOverlay();
    }

    boolean isBlindEnabled() {
        ensureSettingsLoaded(appContextRef.get());
        return blindEnabled;
    }

    void setBlindEnabled(boolean enabled) {
        blindEnabled = enabled;
        peekingCurrentChunk = false;
        ShadowingSettings.setBlindMode(appContextRef.get(), enabled);
        applySubtitleAlphaAll();
        refreshOverlay();
    }

    void onPrevSentence() {
        List<ShadowingChunker.SentenceChunk> list = chunks;
        PlayerBridge player = playerRef.get();
        if (player == null || list.isEmpty()) return;

        cancelCountdown();
        inShadowPause = false;
        userPaused = false;
        peekingCurrentChunk = false;

        int refIdx = resolveCurrentIndex(list, safeGetVideoTime(player));
        int targetIdx = Math.max(0, refIdx - 1);
        seekAndPlay(player, list.get(targetIdx).startMs);
    }

    void onRepeatSentence() {
        List<ShadowingChunker.SentenceChunk> list = chunks;
        PlayerBridge player = playerRef.get();
        if (player == null || list.isEmpty()) return;

        cancelCountdown();
        inShadowPause = false;
        userPaused = false;

        int repeatIdx = resolveCurrentIndex(list, safeGetVideoTime(player));
        if (repeatIdx < 0) repeatIdx = 0;
        seekAndPlay(player, list.get(repeatIdx).startMs);
    }

    void onNextOrResume() {
        if (inShadowPause) {
            cancelCountdown();
            resumeFromShadowPause();
            return;
        }
        List<ShadowingChunker.SentenceChunk> list = chunks;
        PlayerBridge player = playerRef.get();
        if (player == null || list.isEmpty()) return;

        cancelCountdown();
        userPaused = false;
        peekingCurrentChunk = false;

        int refIdx = resolveCurrentIndex(list, safeGetVideoTime(player));
        int targetIdx = Math.min(list.size() - 1, refIdx + 1);
        seekAndPlay(player, list.get(targetIdx).startMs);
    }

    // --- State machine ---

    private void tick() {
        PlayerBridge player = playerRef.get();
        if (player == null) return;

        String vid = safeGetVideoId(player);
        if (!vid.isEmpty() && !activeVideoId.isEmpty() && !vid.equals(activeVideoId)) {
            resetForNewVideo(vid);
            return;
        }
        if (activeVideoId.isEmpty() && !vid.isEmpty()) {
            activeVideoId = vid;
        }

        long nowUptime = SystemClock.uptimeMillis();
        long timeMs = safeGetVideoTime(player);
        if (timeMs < 0L) return;

        if (inShadowPause) {
            // If user manually resumed early, honor their intent.
            if (nowUptime > ignoreSeekUntilUptimeMs && pauseTriggerTimeMs >= 0L
                    && timeMs > pauseTriggerTimeMs + 250L) {
                cancelCountdown();
                inShadowPause = false;
                userPaused = false;
                peekingCurrentChunk = false;
                applySubtitleAlphaAll();
            } else if (nowUptime > ignoreSeekUntilUptimeMs && lastPolledTimeMs >= 0L
                    && Math.abs(timeMs - lastPolledTimeMs) > MANUAL_SCRUB_JUMP_MS) {
                // User scrubbed elsewhere during pause.
                cancelCountdown();
                inShadowPause = false;
                lastPausedChunkIdx = -1;
            }
            lastPolledTimeMs = timeMs;
            refreshOverlay();
            return;
        }

        // Detect manual scrub.
        if (nowUptime > ignoreSeekUntilUptimeMs && lastPolledTimeMs >= 0L
                && Math.abs(timeMs - lastPolledTimeMs) > MANUAL_SCRUB_JUMP_MS) {
            lastPausedChunkIdx = -1;
            userPaused = false;
            lastProgressUptimeMs = nowUptime;
        }

        // Detect playback moving vs stalled/user-paused.
        if (timeMs != lastPolledTimeMs) {
            lastProgressUptimeMs = nowUptime;
            userPaused = false;
        } else if (nowUptime > ignoreSeekUntilUptimeMs
                && (nowUptime - lastProgressUptimeMs) >= USER_PAUSE_STALL_MS) {
            userPaused = true;
        }
        lastPolledTimeMs = timeMs;

        List<ShadowingChunker.SentenceChunk> list = chunks;
        if (list.isEmpty()) {
            refreshOverlay();
            return;
        }

        int idx = ShadowingChunker.findChunkIndexAt(list, timeMs);
        if (idx >= 0 && idx != lastObservedChunkIdx) {
            lastObservedChunkIdx = idx;
            if (peekingCurrentChunk) {
                peekingCurrentChunk = false;
                applySubtitleAlphaAll();
            }
        }

        if (!userPaused && pauseMode != ShadowingSettings.PauseMode.OFF
                && idx >= 0 && idx != lastPausedChunkIdx) {
            ShadowingChunker.SentenceChunk chunk = list.get(idx);
            if (timeMs >= chunk.endMs - PAUSE_LEAD_MS) {
                triggerShadowPause(idx, chunk, timeMs, nowUptime);
            }
        }
        refreshOverlay();
    }

    private void triggerShadowPause(
            int idx,
            ShadowingChunker.SentenceChunk chunk,
            long timeMs,
            long nowUptime
    ) {
        lastPausedChunkIdx = idx;
        inShadowPause = true;
        pauseTriggerTimeMs = timeMs;
        ignoreSeekUntilUptimeMs = nowUptime + 250L;
        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE);

        if (pauseMode == ShadowingSettings.PauseMode.WAIT_FOR_TAP) {
            pauseDeadlineUptimeMs = 0L;
            mainHandler.removeCallbacks(autoResumeRunnable);
        } else {
            long pauseMs = ShadowingChunker.computePauseMs(chunk, pauseMode);
            pauseDeadlineUptimeMs = nowUptime + pauseMs;
            mainHandler.removeCallbacks(autoResumeRunnable);
            mainHandler.postDelayed(autoResumeRunnable, pauseMs);
        }
        refreshOverlay();
    }

    private void resumeFromShadowPause() {
        inShadowPause = false;
        userPaused = false;
        pauseDeadlineUptimeMs = 0L;
        peekingCurrentChunk = false;
        applySubtitleAlphaAll();

        PlayerBridge player = playerRef.get();
        long baseline = safeGetVideoTime(player);
        resumeCheckBaselineTimeMs = baseline;
        long nowUptime = SystemClock.uptimeMillis();
        lastProgressUptimeMs = nowUptime;
        ignoreSeekUntilUptimeMs = nowUptime + OUR_SEEK_GRACE_MS;

        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY);
        mainHandler.removeCallbacks(resumeFallbackRunnable);
        mainHandler.postDelayed(resumeFallbackRunnable, RESUME_FALLBACK_DELAY_MS);
        refreshOverlay();
    }

    private void seekAndPlay(PlayerBridge player, long targetMs) {
        long safeTarget = Math.max(0L, targetMs);
        lastPausedChunkIdx = -1;
        lastObservedChunkIdx = -1;
        long nowUptime = SystemClock.uptimeMillis();
        ignoreSeekUntilUptimeMs = nowUptime + OUR_SEEK_GRACE_MS;
        lastProgressUptimeMs = nowUptime;
        lastPolledTimeMs = safeTarget;

        applySubtitleAlphaAll();
        try {
            player.pyanpyin_seekTo(safeTarget);
        } catch (Throwable ignored) {
        }
        try {
            player.pyanpyin_play();
        } catch (Throwable ignored) {
        }
        refreshOverlay();
    }

    private int resolveCurrentIndex(List<ShadowingChunker.SentenceChunk> list, long timeMs) {
        if (inShadowPause && lastPausedChunkIdx >= 0 && lastPausedChunkIdx < list.size()) {
            return lastPausedChunkIdx;
        }
        int idx = ShadowingChunker.findChunkIndexAt(list, timeMs);
        if (idx >= 0) return idx;
        int prev = ShadowingChunker.findNearestPrecedingIndex(list, timeMs);
        return Math.max(0, prev);
    }

    private void handlePlayerTypeVisibility(boolean show) {
        playerTypeVisible = show;
        ShadowingOverlayLayout overlay = overlayRef.get();
        if (overlay != null) {
            overlay.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                overlay.bringToFront();
                overlay.requestLayout();
            }
        }
        if (!show) {
            cancelCountdown();
            inShadowPause = false;
            stopPolling();
        } else if (shadowingActive) {
            startPolling();
        }
        refreshOverlay();
    }

    private void resetForNewVideo(String newVideoId) {
        activeVideoId = newVideoId != null ? newVideoId : "";
        chunks = Collections.emptyList();
        lastTimelineRef = new WeakReference<>(null);
        deactivateShadowing();
    }

    private void deactivateShadowing() {
        shadowingActive = false;
        inShadowPause = false;
        userPaused = false;
        lastPausedChunkIdx = -1;
        lastObservedChunkIdx = -1;
        peekingCurrentChunk = false;
        pauseTriggerTimeMs = -1L;
        pauseDeadlineUptimeMs = 0L;
        cancelCountdown();
        stopPolling();
        applySubtitleAlphaAll();
        refreshOverlay();
    }

    private void cancelCountdown() {
        mainHandler.removeCallbacks(autoResumeRunnable);
        mainHandler.removeCallbacks(resumeFallbackRunnable);
        pauseDeadlineUptimeMs = 0L;
    }

    private void startPolling() {
        if (polling || !shadowingActive || !playerTypeVisible) return;
        polling = true;
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.post(pollRunnable);
    }

    private void stopPolling() {
        polling = false;
        mainHandler.removeCallbacks(pollRunnable);
    }

    private void trackAndApplySubtitleView(View view) {
        subtitleViews.put(view, Boolean.TRUE);
        view.setAlpha(desiredSubtitleAlpha());
    }

    private void applySubtitleAlphaAll() {
        float alpha = desiredSubtitleAlpha();
        for (View view : subtitleViews.keySet()) {
            if (view != null) {
                view.setAlpha(alpha);
            }
        }
    }

    private float desiredSubtitleAlpha() {
        return (shadowingActive && blindEnabled && !peekingCurrentChunk) ? 0f : 1f;
    }

    private void refreshOverlay() {
        ShadowingOverlayLayout overlay = overlayRef.get();
        if (overlay == null) return;
        long remainingMs = 0L;
        if (inShadowPause && pauseDeadlineUptimeMs > 0L) {
            remainingMs = Math.max(0L, pauseDeadlineUptimeMs - SystemClock.uptimeMillis());
        }
        overlay.renderState(
                shadowingActive,
                pauseMode,
                blindEnabled,
                peekingCurrentChunk,
                !chunks.isEmpty(),
                remainingMs,
                inShadowPause
        );
    }

    private void ensureSettingsLoaded(Context context) {
        if (settingsLoaded || context == null) return;
        settingsLoaded = true;
        pauseMode = ShadowingSettings.getPauseMode(context);
        blindEnabled = ShadowingSettings.isBlindMode(context);
    }

    private void dispatchMediaKey(int keyCode) {
        Context ctx = appContextRef.get();
        if (ctx == null) {
            ShadowingOverlayLayout overlay = overlayRef.get();
            if (overlay != null) ctx = overlay.getContext();
        }
        if (ctx == null) return;
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        } catch (Throwable ignored) {
        }
    }

    private static long safeGetVideoTime(PlayerBridge player) {
        if (player == null) return -1L;
        try {
            return player.pyanpyin_getVideoTime();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static String safeGetVideoId(PlayerBridge player) {
        if (player == null) return "";
        try {
            String id = player.pyanpyin_getVideoId();
            return id != null ? id : "";
        } catch (Throwable ignored) {
            return "";
        }
    }
}

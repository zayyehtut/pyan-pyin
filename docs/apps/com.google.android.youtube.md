# YouTube (`com.google.android.youtube`)

## App Metadata
- **Package name:** `com.google.android.youtube`
- **APK file type:** `APK` (universal nodpi)
- **Feasibility triage verdict:** `YELLOW` — Aggressive R8 obfuscation, 8 DEX files (~50.6 MB DEX), ~198 MB APK; standard Java/Kotlin player & subtitle classes remain cleanly hookable.
- **Primary framework:** Java/Kotlin DEX (plus Litho/Elements for feed UI; player overlay & subtitle window are native Android Views)
- **Anti-tamper / integrity notes:** Stock YouTube signature/auth handled via Official Morphe `MicroG support` + `Spoof video streams` when stacked.

## Obfuscation & Structure Notes
- Un-obfuscated anchor classes: `SubtitleWindowView`, `SizeAdjustableOverlayWrapperLayout`, `YouTubePlayerViewNotForReflection`.
- Obfuscation level: Aggressive R8 (player director, timeline, cue, seek-source enum, and `PlayerType` enum are all renamed across releases).
- Notable quirks:
  - Avoid full `jadx` decompilation on the 198 MB APK; use `apktool d -r` + `rg` + targeted single-class reads.
  - Official `MorpheApp/morphe-patches` `v2.8.0` does **not** support `21.40.166`; use Official `v2.9.0-dev.6+` (pre-release) for stacked patching until `v2.9.0` promotes to `main`.
  - When stacked with Official Morphe `v2.9.0-dev.6+`, Official injects `Lapp/morphe/extension/youtube/shared/PlayerType;` (with the same enum constant strings) and clones `Timeline.c(J)` into `patch_getOriginalCaptions(J)` — all Pyan Pyin discovery filters must exclude `Lapp/morphe/`, `Lapp/pyanpyin/`, `patch_*`, and `pyanpyin_*`.

## Stable Anchors (Mapped on `21.40.166` / `1561301458`)
- `"playVideo called on player response with no videoStreamingData."` → `LocalDirector` (`Lasjj;`)
- `LocalDirector` method calling `()J` before literal `69` → live time `g()J`
- `"currentPositionMs."` in `LocalDirector` → seek `aq(JLblgy;)Z`; `"SEEK_SOURCE_UNKNOWN"` in `Lblgy;<clinit>` → `Lblgy;->a`
- `"play() called when the player wasn't loaded."` → `play` `L()V`
- `LocalDirector` `()Ljava/lang/String;` virtual→interface→if_eqz→interface pattern → `videoId` `q()Ljava/lang/String;`
- `Lcom/google/android/libraries/youtube/player/subtitles/ui/SubtitleWindowView;` (`clear()` + two `CharSequence` `iget-object`) → cue setter `h(Lasgs;)V` (parameter `Lasgs;` = `Cue`, full text field `e`)
- Final `Object` class with `(Ljava/util/List;)V` ctor, 1 `transient List` field, and 1 non-`patch_*` `public final (J)Ljava/util/List;` referencing `Cue` → `Timeline` (`Lasfx;`, event times `b`, query `c(J)Ljava/util/List;`)
- `PlayerType` enum `<clinit>` strings (`NONE`, `HIDDEN`, `WATCH_WHILE_MINIMIZED`, `WATCH_WHILE_MAXIMIZED`, `WATCH_WHILE_FULLSCREEN`, excluding `Lapp/morphe/` & `Lapp/pyanpyin/`) → `Ljkw;`
- `SizeAdjustableOverlayWrapperLayout` → `i()V`, `setClipChildren(Z)`, `const 0x7f0b0a1e`, `findViewById(I)`, `check-cast FrameLayout` (`id/inset_overlay_view_layout`) in `Lojr;->F()V`
- `Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;`: `j(Ljkw;)V` (canonical `PlayerType` callback used by Official Morphe `PlayerTypeHookPatch`)

## Patches & Fingerprint Rationale
### `Shadowing Mode`
- **Source file:** `patches/src/main/kotlin/app/pyanpyin/patches/youtube/shadowing/ShadowingModePatch.kt`
- **Fingerprints:** `patches/src/main/kotlin/app/pyanpyin/patches/youtube/shadowing/Fingerprints.kt`
- **Hook targets:**
  - `LocalDirector.<init>` (calls `ShadowingController.onPlayerCreated`) + `PlayerBridge` (`pyanpyin_getVideoTime`, `pyanpyin_seekTo`, `pyanpyin_getVideoId`, `pyanpyin_play`)
  - `Lojr;->F()V` right after `check-cast FrameLayout` for `id/inset_overlay_view_layout` (calls `attachOverlayRoot`, matching Official Morphe SponsorBlock / NiconicoComments / HoldGesture / TranscriptSearch / AmbientLight)
  - `YouTubePlayerViewNotForReflection.j(PlayerType)` (calls `onPlayerTypeChanged`)
  - `SubtitleWindowView.h(Cue)` (calls `registerSubtitleView` for Blind Mode `alpha=0f` toggle)
  - `Timeline.c(J)` (in `finalize {}`, calls `onTimelineQueried` at index `0` before Official Morphe's `StableCaptionBlocks.present` early return) + `TimelineBridge` (`pyanpyin_getEventTimes`, `pyanpyin_getCuesAt` delegating to `patch_getOriginalCaptions(J)` when stacked)
  - `Cue` + `CueBridge` (`pyanpyin_getFullText`, `pyanpyin_isVisible` delegating to `patch_isCaptionVisible()` when stacked)
- **Why this fingerprint survives updates:** Uses string literals, instruction sequences, method shapes, and un-obfuscated View class names instead of R8-renamed class/method names.
- **Stacking with Official Morphe `v2.9.0-dev.6+`:**
  - `finalize {}` runs after `StableCaptionBlocksPatch`, so bridge delegation automatically picks up `patch_getOriginalCaptions(J)` and `patch_isCaptionVisible()` when present, and falls back to stock methods standalone.
  - `ShadowingOverlayLayout` attaches to `id/inset_overlay_view_layout` (`FrameLayout.LayoutParams.MATCH_PARENT`), calls `bringToFront()`, and sets `setTranslationZ(dp(64))` while keeping `setClickable(false)` pass-through outside buttons.
  - Blind Mode toggles `SubtitleWindowView.setAlpha(0f/1f)` rather than blocking cue updates, hiding both native rows and Official Morphe's `DualCaptionOverlay` cleanly.
  - Logcat debug tag: `PyanPyinShadow` (lifecycle events only).
- **Extension classes:** `app.pyanpyin.extension.youtube.shadowing.{ShadowingController, ShadowingChunker, ShadowingOverlayLayout, ShadowingSettings}`

## Tested Versions
| Version Name | Version Code | ABI | Result | Notes |
| --- | --- | --- | --- | --- |
| `21.40.166` | `1561301458` | universal nodpi (`minSdk 29`) | Dry-run OK (v1.0.0-dev.2) | Standalone `1/1`, Stacked with Official Morphe `v2.9.0-dev.6` `150/150` (`0` failed), SDK + `apksigner` verify OK, Smali bytecode audit OK. |

## Known Pitfalls & Dead Ends
- **`YouTubePlayerOverlaysLayout.<init>` produces `0 × 0` invisible children:** When flags `C && G` are enabled on `21.40.166`, `YouTubePlayerOverlaysLayout.onMeasure()` and `onLayout()` return early after updating only registered `Lqoa;` overlays and never call `super.onMeasure()`/`super.onLayout()`. Attach custom overlays to `id/inset_overlay_view_layout` (`FrameLayout`) in `Lojr;->F()V` instead.
- **`asjj.H()` is STOP/TEARDOWN, NOT pause:** It nulls player fields (`n`/`l`). Always pause/resume via `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PAUSE / PLAY)` with `pyanpyin_play()` (`L()V`) resume fallback.
- **`Lasgs.<init>` parameter count:** `<init>(IJLjava/lang/CharSequence;Ljava/lang/CharSequence;Lasgp;)V` has **5** `parameterTypes` entries (not 6), because `J` occupies 2 registers (`p2..p3`) but 1 `parameterTypes` entry; `fullTextField` (`e`) is assigned from `p5` = `impl.registerCount - 2`.
- **`asfx.c(J)` register count:** Method has `.locals 23`, so injected static calls **must** use `invoke-static/range { p0 .. p0 }`.
- **Official Morphe `PlayerType` mirror collision:** When stacked, `Lapp/morphe/extension/youtube/shared/PlayerType;` matches the same enum string list as YouTube's `Ljkw;`. `PlayerTypeEnumFingerprint` and `findTimelineClassInfo` must exclude `Lapp/morphe/` and `Lapp/pyanpyin/`.
- **Official Morphe cloned timeline method collision:** `StableCaptionBlocksPatch` clones `asfx.c(J)` to `patch_getOriginalCaptions(J)` before `finalize {}`. `findTimelineClassInfo` must exclude `patch_*` and `pyanpyin_*` methods.
- **Official Morphe version mismatch:** `v2.8.0` skips all patches on `21.40.166`; enable Pre-releases for both Official `Morphe Patches` (`v2.9.0-dev.6+`) and `Pyan Pyin` in Morphe Manager.

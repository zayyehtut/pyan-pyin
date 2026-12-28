# Phone Testing, Crash Logs & Signing Guide

## 1. Test Keystore vs. Morphe Manager Signing (Option 1 Tradeoff)

- **Same-session cloud testing (`work/test.keystore`):**
  `scripts/verify-patch.sh <apk>` signs dry-run APKs with `work/test.keystore` so repeated builds inside the **same** cloud chat install cleanly over each other without wiping app data.
- **Why it is NOT persisted across chats:**
  `work/` is gitignored and wiped when a new cloud container starts. Storing a dev keystore secret would add secret-management overhead and leak risk for zero real benefit.
- **Recommended cross-session flow (keeps app data intact):**
  1. Push tested commits to `dev` (pre-release) or copy the built `patches/build/libs/patches-*.mpp` to your phone.
  2. Patch the APK **on your phone using Morphe Manager** (add `https://github.com/zayyehtut/pyan-pyin` and enable **Pre-release patches** while testing `dev`).
  3. Morphe Manager uses its own persistent on-device keystore, so every update installs right over the previous build without losing app data.
  4. Only merge `dev` → `main` once you confirm the patch works on your device.

> **Tip:** If you do install a cloud dry-run APK signed with `work/test.keystore` directly, you will need to uninstall it once before switching to a Morphe Manager-signed build (or vice versa), because Android rejects updates when APK signing certificates differ.

---

## 2. Capturing Filtered Android Crash Logs (1-Round Fix)

### Option A: With a PC (`adb`)
Replace `<pkg>` with the app's package name (e.g., `com.example.app`), reproduce the crash, and paste the output back into chat:

```bash
adb logcat -c
# Reproduce the crash on your phone now, then run:
adb logcat -d --pid="$(adb shell pidof -s <pkg>)" '*:E' AndroidRuntime:E PyanPyin:V
```

If the app dies immediately on startup (`pidof` returns empty), capture the global crash buffer instead:

```bash
adb logcat -d -b crash AndroidRuntime:E '*:S' | tail -n 120
```

### Option B: Phone-Only (No PC)
- **Patch-time error (failed to apply `.mpp`):** Open the failed run in **Morphe Manager → Patching report / View log**, copy, and paste it into chat.
- **Runtime crash after launch:** Use **Shizuku + LogFox** filtered to `AndroidRuntime` and `<pkg>` (or `crash` buffer), reproduce once, and share the relevant stack trace.

---

## 3. Tier-2 Release Signing (`MORPHE_SIGNING_KEY` — Do Offline Later)

Leave this for Tier 2 (after your first 1–2 patches work). Generate the Ed25519 key **on your own machine** so the private key never appears in cloud chat logs:

```bash
# 1. Run locally inside your clone of zayyehtut/pyan-pyin:
./gradlew generateSigningKey
# Creates: morphe-signing.pub (public) and morphe-signing.key (PRIVATE — gitignored)

# 2. Commit and push ONLY the public key:
git add morphe-signing.pub
git commit -m "chore: add Morphe bundle signing public key"
git push origin dev

# 3. Store morphe-signing.key contents in GitHub Actions Secret MORPHE_SIGNING_KEY
#    (Settings -> Secrets and variables -> Actions -> New repository secret)
#    OR pipe directly without printing:
gh secret set MORPHE_SIGNING_KEY < morphe-signing.key

# 4. Back up morphe-signing.key in your password manager, then delete the local file:
rm -f morphe-signing.key
```

> **Important (public-key pinning):** Once `morphe-signing.pub` is published, Morphe Manager pins that key for `zayyehtut/pyan-pyin`. Do **not** rotate `MORPHE_SIGNING_KEY` unless it is lost or compromised — changing it causes Morphe Manager to warn about a modified source until you confirm the new key or re-add the source.

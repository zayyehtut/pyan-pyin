---
name: morphe-create-patch
description: >-
  End-to-end workflow for creating, verifying, and documenting a custom Pyan Pyin
  Morphe (.mpp) Android patch from an uploaded APK or split bundle (.apkm, .xapk, .apks).
  Use this skill whenever the user provides an APK/bundle and asks to analyze or build a patch.
---

# Create a Pyan Pyin Morphe Patch

Follow these 8 steps in order. Keep all temporary files strictly under gitignored `work/`.

## Steps

1. **Ensure the toolchain & target APK are ready**
   ```bash
   command -v jadx apktool morphe-cli aapt2 apksigner >/dev/null 2>&1 || bash scripts/setup-env.sh
   ```
   - Chat attachments cap at **8.4 MB**. If the user shares a Google Drive URL/file ID (e.g., `drive.google.com/file/d/<FILE_ID>/view`), download it straight into `work/inbox/`:
     ```bash
     mkdir -p work/inbox
     gdrive readonly download <FILE_ID> --out work/inbox/<filename>.xapk
     ```

2. **Run early feasibility triage (< 5 seconds)**
   ```bash
   bash scripts/triage-apk.sh <path-to-apk-or-bundle>
   ```
   - Note the reported `packageName`, `versionName`, `versionCode`, `ABIs`, and `ApkFileType` (`APK` vs `APKM`/`XAPK`/`APKS`).
   - If the verdict is **RED** (Flutter `libflutter.so`, Unity `libil2cpp.so`, DEX packer) or the requested feature is strictly server-side, **stop early** and explain the limitation honestly instead of decompiling.

3. **Check existing app memory**
   - If `docs/apps/<packageName>.md` exists, read it first for prior obfuscation notes, stable anchors, broken fingerprints, and tested versions.

4. **Decompile into `work/` and locate target logic**
   ```bash
   bash scripts/decompile-apk.sh <path-to-apk-or-bundle>            # default: fast mode
   # or --mode full when XML resources/layouts are needed
   # or --class <fqcn> to inspect one class quickly
   ```
   - Inspect `work/decompiled/<pkg>-<ver>/apktool/AndroidManifest.xml` first to identify the app's own package prefix(es).
   - Search with `rg` on targeted subpackages (avoid scanning `androidx/`, Google/Firebase, or ad SDK boilerplate).
   - Cross-check exact opcodes, types, and register layouts in Smali (`apktool/` output) when jadx output is ambiguous or fails to decompile a method.

5. **Author the Kotlin patch (+ optional extension)**
   - Consult [references/morphe-api-cheatsheet.md](./references/morphe-api-cheatsheet.md) for verified `morphe-patcher 2.9.2` APIs.
   - Prefer the smallest reliable hook:
     1. `returnEarly(...)` / `returnLate(...)` for constant overrides
     2. Inline Smali (`addInstructions` / `replaceInstructions` with temp registers `t0..tn`)
     3. XML/resource edits
     4. Java extension under `extensions/extension/src/main/java/app/pyanpyin/extension/` via `extendWith("extensions/extension.mpe")` only for non-trivial logic
   - Place patches under `patches/src/main/kotlin/app/pyanpyin/patches/<app>/` (`*Patch.kt`, `Fingerprints.kt`).
   - Register `Compatibility` + exact tested `AppTarget(version = "<versionName>")` in `patches/src/main/kotlin/app/pyanpyin/patches/shared/Constants.kt`. Match `apkFileType` to the uploaded archive/APKMirror type.
   - Avoid brittle obfuscated class/method names in `Fingerprint` — use `"L"`, strings, literals, opcodes, field accesses, and method calls.

6. **Run 4-stage verification + caller reachability check**
   ```bash
   bash scripts/verify-patch.sh <path-to-apk-or-bundle> --patch "<Exact Patch Name>" --inspect-class <target.fqcn>
   ```
   - Confirms:
     1. `./gradlew buildAndroid` passes (including AnimalSniffer API-26 check).
     2. `morphe-cli patch --validate --verify-with-sdk` matches every `match()` uniquely and finishes with zero `PatchException`s.
     3. `apksigner verify --print-certs` succeeds on `work/out/<stem>-patched.apk`.
     4. Patched class bytecode in `work/out/audit/<stem>/` matches intent.
   - **Reachability check:** Use `rg` on the decompiled source to confirm at least one live caller invokes the hooked method (not dead SDK code or an unused overload).
   - If using `work/test.keystore`, remind the user it is same-session only; cross-session phone updates should go through Morphe Manager.

7. **Update app memory & patch list**
   - Copy `docs/apps/_TEMPLATE.md` to `docs/apps/<packageName>.md` (or update the existing card) with obfuscation notes, fingerprint rationale, tested `versionName`/`versionCode`, and dead ends.
   - Update the summary row in `docs/INDEX.md`.
   - Run `./gradlew generatePatchesList`.
   - If this is the first real patch in the repo and it builds cleanly, remove the template `example/` patch and `ExamplePatch.java` (or confirm with the user first).

8. **Commit cleanly on a working branch and hand off**
   - Create/switch to `patch/<app>-<slug>` (do **not** commit directly to `main`).
   - Verify `git status` excludes `work/`, APKs, `.mpp`, `.mpe`, keystores, and `morphe-signing.key`.
   - Commit with a semantic message (`feat:` for new patch, `fix:` for bug fix, `bump:` for updated version support).
   - Report: patch summary, verification results, `.mpp` path (`patches/build/libs/patches-*.mpp`), dry-run APK path (`work/out/`), what the user should verify on their phone, and how to debug via `docs/PHONE_DEBUG.md` if anything crashes.

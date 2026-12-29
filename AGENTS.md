# Pyan Pyin — Workspace Instructions

**Pyan Pyin** (`zayyehtut/pyan-pyin`) is a custom Android patch bundle for Morphe (`group = "app.pyanpyin"`, extension namespace `app.pyanpyin.extension`, `morphe-patcher 2.9.2`, `software.morphe.patches 2.3.1`).

## Core Principles

- **Skill first:** Whenever the user uploads or mentions an APK/bundle (`.apk`, `.apkm`, `.xapk`, `.apks`) to patch, activate [`.agents/skills/morphe-create-patch/SKILL.md`](.agents/skills/morphe-create-patch/SKILL.md).
- **Android API 26 rule:** Patches execute on Android inside Morphe Manager. `./gradlew buildAndroid` runs D8 desugaring + AnimalSniffer (`checkAndroidApi`) against API 26 — fix any flagged JDK API usage instead of bypassing the check.
- **Keep `ExamplePatch` until the first real patch:** Remove `patches/src/main/kotlin/app/pyanpyin/patches/example/` and `extensions/extension/src/main/java/app/pyanpyin/extension/ExamplePatch.java` once the first real app patch compiles cleanly.
- **GPLv3 §7 branding:** Never rebrand the project to imply official Morphe authorship. Keep `LICENSE` and `NOTICE` untouched.

## Toolchain & Commands

Fresh cloud sessions auto-run `.agents/environment.json` → `bash scripts/setup-env.sh` (installs `jadx 1.5.7`, `apktool 3.0.3`, `morphe-cli 2.9.0`, and Android SDK `build-tools` into `PATH`).

```bash
bash scripts/setup-env.sh                       # Ensure/verify toolchain (idempotent, no sudo)
bash scripts/triage-apk.sh <apk-or-bundle>      # 5-sec feasibility & split-bundle check
bash scripts/decompile-apk.sh <apk-or-bundle>   # Split-aware apktool + jadx → work/decompiled/
bash scripts/verify-patch.sh                    # buildAndroid + API-26 + generatePatchesList + hygiene
bash scripts/verify-patch.sh <apk> --patch "Name" --inspect-class <fqcn>
```

`scripts/verify-patch.sh <apk>` runs `morphe-cli patch` with `--validate` (ensures `match()` resolves uniquely), `--verify-with-sdk`, and `apksigner verify`.

### Large APK Intake (`> 8.4 MB` Chat Attachment Limit)

Antigravity chat attachments cap at **8.4 MB**. When the user shares a Google Drive link or filename for an APK/bundle, download it into `work/inbox/` with `gdrive` before triaging:

```bash
mkdir -p work/inbox
gdrive readonly download <FILE_ID> --out work/inbox/<filename>.apk
```

## 3-Lane Git & Release Flow

- **`patch/<app>-<slug>`** (WIP / smoke tests): Push here during development. CI runs compile-only checks — zero GitHub Releases.
- **`dev`** (pre-release channel): Commits with `feat:`, `fix:`, `perf:`, or `bump:` publish `vX.Y.Z-dev.N` pre-releases and auto-open a PR to `main`.
- **`main`** (stable channel): Merge the `dev` → `main` PR **only after the user confirms the patch works on their phone**. Never squash merge release branches; never force-push semantic-release commits.
- **Semantic commits:** Use `feat:`, `fix:`, `perf:`, `bump:` for user-visible releases, and `chore:` for repo/docs/tooling changes (compiles in CI without cutting a release).
- **CI-owned files:** Never manually edit `patches-bundle.json`, `PATCHES.md`, or `CHANGELOG.md`.

## `work/test.keystore` Policy (Option 1)

- `work/` is gitignored and wiped whenever a fresh cloud container starts.
- Use `work/test.keystore` **strictly for same-session** `morphe-cli` dry-runs and rapid same-session installs.
- **Never** commit any `.keystore`, `.jks`, `.p12`, `.pfx`, or `morphe-signing.key`. Do **not** generate `MORPHE_SIGNING_KEY` inside cloud chat logs (Tier 2 offline setup is documented in [`docs/PHONE_DEBUG.md`](docs/PHONE_DEBUG.md)).
- For **cross-session, data-preserving phone updates**, tell the user to patch on-device via **Morphe Manager** (using the `dev` pre-release channel or importing the built `.mpp`), because Morphe Manager keeps its own persistent signing keystore.

## Context Discipline & Large APKs

- Always run `scripts/triage-apk.sh` before decompiling. Stop and report honestly on **RED** verdicts (Flutter `libflutter.so`, Unity `libil2cpp.so`, packers, or server-only logic).
- Read **only** the relevant app card `docs/apps/<package>.md` (listed in `docs/INDEX.md`) — never bulk-read all app cards.
- Extract the app's real package prefix from `AndroidManifest.xml` first. Search decompiled code with `rg` on targeted subpackages and read bounded line ranges; never dump whole `jadx/` trees into context.

## Workspace Hygiene

- Keep **all** APKs, split bundles, decompiles, dry-run outputs, reports, and scratch files inside gitignored `work/` (`work/inbox/`, `work/decompiled/`, `work/out/`, `work/tmp/`).
- Confirm `git status` is clean of `work/`, `*.apk*`, `*.mpp`, `*.mpe`, `*.dex`, `*.keystore`, and `morphe-signing.key` before committing.

## Communication Style (2A + 2B + 3B + 4A)

- **Tone (`4A`):** Casual, practical spoken Burmese teammate style (လုပ်ငန်းဖော်စတိုင်) — clear, direct, and easy to scan. Keep code, commands, paths, and identifiers in English backticks.
- **GPS structure first:** Start every substantive reply with where we are, what just happened / what works, and what the next step is (keep prose concise and skip raw file/Smali dumps in the main body).
- **Bilingual tech gloss (`2B`):** When introducing a technical term, add a short 1-line Burmese meaning the first time, e.g., **allowlist** *(ခွင့်ပြုထားတဲ့ စာရင်း)*.
- **Compact `Tech notes` (`3B`):** Put class names, flags, paths, or exact technical pointers in a single 2–3 line `> **Tech notes:** ...` block near the end (only expand when the user asks to dive deeper).
- **`English takeaway` (`2A`):** End substantive explanations with a natural 2–3 sentence `> **English takeaway:** ...` summary so English technical reading stays sharp.

# Pyan Pyin

Custom Android patches for use with [Morphe](https://github.com/MorpheApp).

## About

Pyan Pyin is a personal Android patch bundle built for use with Morphe Manager and Morphe Desktop. This repository also doubles as a self-bootstrapping **Google Antigravity Remote Agents** workspace (`AGENTS.md`, `.agents/environment.json`, and `.agents/skills/`).

> **Note:** Pyan Pyin is an independent patch project and is not affiliated with or authored by the Morphe project. See [NOTICE](NOTICE).

### Add to Morphe Manager

Click the button below, or manually add `https://github.com/zayyehtut/pyan-pyin` as a remote source in Morphe Manager:

<a href="https://morphe.software/add-source?github=zayyehtut/pyan-pyin">
  <img src=".github/assets/add-to-morphe.svg" alt="Add to Morphe" height="48">
</a>

## Patches list

<!-- PATCHES_START -->
> **[v1.0.0-dev.1](https://github.com/zayyehtut/pyan-pyin/releases/tag/v1.0.0-dev.1)**&nbsp;&nbsp;&middot;&nbsp;&nbsp;`dev`&nbsp;&nbsp;&middot;&nbsp;&nbsp;**1 patch** across **1 app**&nbsp;&nbsp;&middot;&nbsp;&nbsp;[Full details](PATCHES.md)

| # | App | Patches | Version | Package |
|---|---|---|---|---|
| 1 | [**YouTube**](PATCHES.md#youtube-comgoogleandroidyoutube) | 1 | `21.40.166` | [`com.google.android.youtube`](https://play.google.com/store/apps/details?id=com.google.android.youtube) |
<!-- PATCHES_END -->

## How to Trigger in Antigravity

Open a new Antigravity session connected to `zayyehtut/pyan-pyin`, upload an `.apk` (or `.apkm` / `.xapk` / `.apks` split bundle), and describe the behavior you want changed. Every fresh cloud session auto-runs `.agents/environment.json` (`scripts/setup-env.sh`) and loads `AGENTS.md`.

Example prompt:

```text
I uploaded app.apk. Please triage it, create a Pyan Pyin patch to <goal>,
verify it with scripts/verify-patch.sh, update docs/apps/, and commit on a patch/* branch.
```

See [AGENTS.md](AGENTS.md) for the 3-lane branch flow (`patch/*` → `dev` → `main`), [docs/INDEX.md](docs/INDEX.md) for tracked apps, and [docs/PHONE_DEBUG.md](docs/PHONE_DEBUG.md) for phone testing, filtered `logcat` capture, and release signing.

## Building & Testing Locally

Clone the repo on Linux or macOS (JDK 21 and Android SDK `build-tools` recommended) and run:

```bash
bash scripts/setup-env.sh                  # Installs jadx, apktool, and morphe-cli under ~/.local/
bash scripts/triage-apk.sh path/to/app.apk # 5-second feasibility & split-bundle check
bash scripts/decompile-apk.sh path/to/app.apk
bash scripts/verify-patch.sh               # Builds .mpp, runs API-26 check & updates patches-list.json
bash scripts/verify-patch.sh path/to/app.apk --patch "Patch Name"
```

- Built patch bundle: `patches/build/libs/patches-*.mpp`
- All temporary APKs, decompiles, dry-run outputs, and test keystores stay inside gitignored `work/`.
- Do not manually commit generated release files (`patches-bundle.json`, `PATCHES.md`, `CHANGELOG.md`) or force-push semantic-release commits; `release.yml` manages them automatically.

## License

Pyan Pyin is licensed under the [GNU General Public License v3.0](LICENSE), with additional Section 7 terms preserved in [NOTICE](NOTICE).

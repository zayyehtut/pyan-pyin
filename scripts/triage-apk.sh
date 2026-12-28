#!/usr/bin/env bash
set -euo pipefail

# Fast feasibility triage for an APK or split bundle (.apkm / .xapk / .apks).
# Inspects metadata, DEX layout, frameworks, and anti-tamper markers BEFORE decompiling.

usage() {
  cat <<'EOF'
Usage: bash scripts/triage-apk.sh <path-to-apk-or-bundle>

Accepts: .apk, .apkm, .xapk, .apks
Unpacks split bundles into work/inbox/<stem>/ and prints a GREEN / YELLOW / RED verdict.
EOF
}

if [ $# -lt 1 ] || [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  usage
  exit $([ $# -lt 1 ] && echo 1 || echo 0)
fi

INPUT="$1"
if [ ! -f "${INPUT}" ]; then
  echo "ERROR: File not found: ${INPUT}" >&2
  exit 1
fi

REPO_ROOT="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
if [ -d "${SDK_ROOT}/build-tools" ]; then
  BT_DIR="$(find "${SDK_ROOT}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1 || true)"
  [ -n "${BT_DIR}" ] && export PATH="${BT_DIR}:${PATH}"
fi
export PATH="${HOME}/.local/bin:${PATH}"

for tool in unzip aapt2; do
  if ! command -v "${tool}" >/dev/null 2>&1; then
    echo "ERROR: Missing '${tool}'. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
done

EXT="$(echo "${INPUT##*.}" | tr '[:upper:]' '[:lower:]')"
BASENAME="$(basename "${INPUT}")"
STEM="${BASENAME%.*}"
BASE_APK="${INPUT}"
APK_FILE_TYPE="APK"
IS_SPLIT=false

case "${EXT}" in
  apk)
    APK_FILE_TYPE="APK"
    ;;
  apkm|xapk|apks)
    IS_SPLIT=true
    APK_FILE_TYPE="$(echo "${EXT}" | tr '[:lower:]' '[:upper:]')"
    INBOX_DIR="${REPO_ROOT}/work/inbox/${STEM}"
    if [ ! -d "${INBOX_DIR}" ] || [ -z "$(find "${INBOX_DIR}" -maxdepth 2 -name '*.apk' -print -quit 2>/dev/null)" ]; then
      mkdir -p "${INBOX_DIR}"
      echo "Unpacking split bundle into ${INBOX_DIR}..."
      unzip -qo "${INPUT}" -d "${INBOX_DIR}"
    fi
    if [ -f "${INBOX_DIR}/base.apk" ]; then
      BASE_APK="${INBOX_DIR}/base.apk"
    else
      # Pick largest non-split_config APK as base.
      BASE_APK="$(find "${INBOX_DIR}" -maxdepth 3 -type f -name '*.apk' ! -name 'split_config*' -printf '%s %p\n' \
        | sort -rn | head -n 1 | cut -d' ' -f2- || true)"
      if [ -z "${BASE_APK}" ]; then
        BASE_APK="$(find "${INBOX_DIR}" -maxdepth 3 -type f -name '*.apk' -printf '%s %p\n' \
          | sort -rn | head -n 1 | cut -d' ' -f2- || true)"
      fi
    fi
    if [ -z "${BASE_APK}" ] || [ ! -f "${BASE_APK}" ]; then
      echo "ERROR: Could not locate a base .apk inside ${INBOX_DIR}" >&2
      exit 1
    fi
    ;;
  *)
    echo "ERROR: Unsupported extension '.${EXT}'. Expected .apk, .apkm, .xapk, or .apks." >&2
    exit 1
    ;;
esac

BADGING="$(aapt2 dump badging "${BASE_APK}" 2>/dev/null || true)"
PKG_NAME="$(echo "${BADGING}" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
VER_NAME="$(echo "${BADGING}" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
VER_CODE="$(echo "${BADGING}" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
MIN_SDK="$(echo "${BADGING}" | sed -n "s/^sdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
TARGET_SDK="$(echo "${BADGING}" | sed -n "s/^targetSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
ABIS="$(echo "${BADGING}" | sed -n "s/^native-code: //p" | head -n 1)"
LAUNCHABLE="$(echo "${BADGING}" | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" | head -n 1)"

echo "=== Pyan Pyin APK Triage ==="
echo "Input       : ${INPUT} ($(du -h "${INPUT}" | cut -f1))"
echo "File type   : ${APK_FILE_TYPE} (use ApkFileType.${APK_FILE_TYPE} in Compatibility)"
echo "Base APK    : ${BASE_APK}"
echo "Package     : ${PKG_NAME:-unknown}"
echo "Version     : ${VER_NAME:-unknown} (versionCode=${VER_CODE:-unknown})"
echo "SDK         : min=${MIN_SDK:-?} target=${TARGET_SDK:-?}"
echo "ABIs        : ${ABIS:-none / pure DEX}"
echo "Launcher    : ${LAUNCHABLE:-not declared}"

if [ "${IS_SPLIT}" = true ]; then
  echo "--- Bundle APKs ---"
  find "${REPO_ROOT}/work/inbox/${STEM}" -maxdepth 3 -type f -name '*.apk' | sort | sed 's/^/  /'
fi

# Collect archive entry listings from base APK (plus split APKs if present)
LISTING="$(unzip -l "${BASE_APK}")"
if [ "${IS_SPLIT}" = true ]; then
  while IFS= read -r split_apk; do
    [ "${split_apk}" = "${BASE_APK}" ] && continue
    LISTING="${LISTING}"$'\n'"$(unzip -l "${split_apk}")"
  done < <(find "${REPO_ROOT}/work/inbox/${STEM}" -maxdepth 3 -type f -name '*.apk')
fi

DEX_LINES="$(unzip -l "${BASE_APK}" | awk '$4 ~ /^classes[0-9]*\.dex$/ { count++; sum+=$1 } END { printf "%d %d", count+0, sum+0 }')"
DEX_COUNT="$(echo "${DEX_LINES}" | awk '{print $1}')"
DEX_BYTES="$(echo "${DEX_LINES}" | awk '{print $2}')"
DEX_MB="$(awk -v b="${DEX_BYTES}" 'BEGIN { printf "%.1f", b / 1048576 }')"

echo "DEX files   : ${DEX_COUNT} (${DEX_MB} MB uncompressed in base APK)"

RED_FLAGS=()
YELLOW_FLAGS=()
NOTES=()

if echo "${LISTING}" | grep -q 'libflutter\.so'; then
  RED_FLAGS+=("Flutter / Dart AOT detected (libflutter.so) — core app logic is compiled native code, not DEX")
fi
if echo "${LISTING}" | grep -qE 'libil2cpp\.so|libunity\.so'; then
  RED_FLAGS+=("Unity / IL2CPP detected (libil2cpp.so / libunity.so) — game/UI logic is compiled native code")
fi
if echo "${LISTING}" | grep -qE 'libhermes\.so|index\.android\.bundle'; then
  YELLOW_FLAGS+=("React Native / Hermes JS bundle detected — business logic may live in JS/Hermes bytecode")
fi
if echo "${LISTING}" | grep -q 'libpairipcore\.so'; then
  YELLOW_FLAGS+=("Google Pairip anti-tamper detected (libpairipcore.so) — re-signing may trigger integrity checks")
fi
if echo "${LISTING}" | grep -qE 'libjiagu|libshell|libDexHelper|libexec\.so|libsecexe'; then
  RED_FLAGS+=("Commercial DEX packer/protector signature detected — static DEX patching likely blocked")
fi
if [ "${IS_SPLIT}" = true ]; then
  YELLOW_FLAGS+=("Split bundle (${APK_FILE_TYPE}) — analyze base.apk, pass original bundle to morphe-cli")
fi
if [ "${DEX_COUNT}" -ge 8 ]; then
  YELLOW_FLAGS+=("Large multi-DEX app (${DEX_COUNT} DEX files) — use scoped jadx / rg searches to stay fast")
fi

# Check Compose / Kotlin metadata hints inside base APK
if echo "${LISTING}" | grep -qE 'META-INF/androidx\.compose'; then
  NOTES+=("Jetpack Compose detected — UI elements may lack XML layout IDs (prefer bytecode hooks)")
fi
if echo "${LISTING}" | grep -qE 'kotlin/'; then
  NOTES+=("Kotlin app/runtime present")
fi
if echo "${LISTING}" | grep -qiE 'integrity|safetynet|playcore'; then
  NOTES+=("Play Core / Integrity strings/artifacts present — verify anti-tamper behavior if app exits on launch")
fi

echo "--- Signals ---"
if [ ${#RED_FLAGS[@]} -eq 0 ] && [ ${#YELLOW_FLAGS[@]} -eq 0 ]; then
  echo "  None — looks like a standard Java/Kotlin DEX app."
fi
for f in "${RED_FLAGS[@]}"; do echo "  [RED]    ${f}"; done
for f in "${YELLOW_FLAGS[@]}"; do echo "  [YELLOW] ${f}"; done
for n in "${NOTES[@]}"; do echo "  [INFO]   ${n}"; done

VERDICT="GREEN"
if [ ${#RED_FLAGS[@]} -gt 0 ]; then
  VERDICT="RED"
elif [ ${#YELLOW_FLAGS[@]} -gt 0 ]; then
  VERDICT="YELLOW"
fi

echo "=== Verdict: ${VERDICT} ==="
if [ -n "${PKG_NAME}" ] && [ -f "${REPO_ROOT}/docs/apps/${PKG_NAME}.md" ]; then
  echo "App memory found: docs/apps/${PKG_NAME}.md (read it before analyzing!)"
fi
echo "Next step: bash scripts/decompile-apk.sh \"${INPUT}\""

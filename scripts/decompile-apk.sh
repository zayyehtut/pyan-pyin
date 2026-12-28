#!/usr/bin/env bash
set -euo pipefail

# Split-aware decompiler wrapper placing outputs strictly under gitignored work/decompiled/.

usage() {
  cat <<'EOF'
Usage: bash scripts/decompile-apk.sh <path-to-apk-or-bundle> [options]

Options:
  --mode <fast|full|jadx-only|apktool-only>  Default: fast
      fast         : apktool (--only-manifest + smali) + jadx (--no-res)
      full         : apktool (full resources + smali) + jadx (full)
      jadx-only    : jadx only
      apktool-only : apktool only
  --class <fqcn>   : Decompile only a single Java/Kotlin class via jadx (--single-class)
  --no-res         : Skip resource decoding in jadx (and apktool in non-full mode)
  -h, --help       : Show this help
EOF
}

if [ $# -lt 1 ] || [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  usage
  exit $([ $# -lt 1 ] && echo 1 || echo 0)
fi

INPUT="$1"
shift

MODE="fast"
SINGLE_CLASS=""
NO_RES=false

while [ $# -gt 0 ]; do
  case "$1" in
    --mode)
      MODE="${2:-}"
      shift 2
      ;;
    --class)
      SINGLE_CLASS="${2:-}"
      shift 2
      ;;
    --no-res)
      NO_RES=true
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "ERROR: Unknown option: $1" >&2
      usage
      exit 1
      ;;
  esac
done

case "${MODE}" in
  fast|full|jadx-only|apktool-only) ;;
  *)
    echo "ERROR: Invalid --mode '${MODE}'. Expected fast, full, jadx-only, or apktool-only." >&2
    exit 1
    ;;
esac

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

if [[ "${EXT}" =~ ^(apkm|xapk|apks)$ ]]; then
  INBOX_DIR="${REPO_ROOT}/work/inbox/${STEM}"
  if [ ! -d "${INBOX_DIR}" ] || [ -z "$(find "${INBOX_DIR}" -maxdepth 2 -name '*.apk' -print -quit 2>/dev/null)" ]; then
    mkdir -p "${INBOX_DIR}"
    echo "Unpacking split bundle into ${INBOX_DIR}..."
    unzip -qo "${INPUT}" -d "${INBOX_DIR}"
  fi
  if [ -f "${INBOX_DIR}/base.apk" ]; then
    BASE_APK="${INBOX_DIR}/base.apk"
  else
    BASE_APK="$(find "${INBOX_DIR}" -maxdepth 3 -type f -name '*.apk' ! -name 'split_config*' -printf '%s %p\n' \
      | sort -rn | head -n 1 | cut -d' ' -f2- || true)"
    [ -n "${BASE_APK}" ] || BASE_APK="$(find "${INBOX_DIR}" -maxdepth 3 -type f -name '*.apk' -printf '%s %p\n' | sort -rn | head -n 1 | cut -d' ' -f2- || true)"
  fi
fi

BADGING="$(aapt2 dump badging "${BASE_APK}" 2>/dev/null || true)"
PKG_NAME="$(echo "${BADGING}" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
VER_NAME="$(echo "${BADGING}" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
SAFE_PKG="${PKG_NAME:-${STEM}}"
SAFE_VER="${VER_NAME:-unknown}"

OUT_ROOT="${REPO_ROOT}/work/decompiled/${SAFE_PKG}-${SAFE_VER}"
APKTOOL_OUT="${OUT_ROOT}/apktool"
JADX_OUT="${OUT_ROOT}/jadx"
JOBS="$(nproc 2>/dev/null || echo 4)"

mkdir -p "${OUT_ROOT}"

echo "=== Pyan Pyin Decompile ==="
echo "Base APK : ${BASE_APK}"
echo "Mode     : ${MODE} (jobs=${JOBS})"
echo "Output   : ${OUT_ROOT}"

if [ -n "${SINGLE_CLASS}" ]; then
  if ! command -v jadx >/dev/null 2>&1; then
    echo "ERROR: Missing 'jadx'. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
  SINGLE_OUT="${OUT_ROOT}/single"
  mkdir -p "${SINGLE_OUT}"
  echo "Decompiling single class: ${SINGLE_CLASS}"
  jadx -j "${JOBS}" --single-class "${SINGLE_CLASS}" --single-class-output "${SINGLE_OUT}" "${BASE_APK}"
  echo "Done. Inspect output under: ${SINGLE_OUT}"
  exit 0
fi

if [ "${MODE}" != "jadx-only" ]; then
  if ! command -v apktool >/dev/null 2>&1; then
    echo "ERROR: Missing 'apktool'. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
  APKTOOL_ARGS=(d -f -j "${JOBS}" -o "${APKTOOL_OUT}")
  if [ "${MODE}" = "fast" ]; then
    APKTOOL_ARGS+=(--only-manifest)
  elif [ "${NO_RES}" = true ]; then
    APKTOOL_ARGS+=(-r)
  fi
  echo "Running: apktool ${APKTOOL_ARGS[*]} ${BASE_APK}"
  apktool "${APKTOOL_ARGS[@]}" "${BASE_APK}"
fi

if [ "${MODE}" != "apktool-only" ]; then
  if ! command -v jadx >/dev/null 2>&1; then
    echo "ERROR: Missing 'jadx'. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
  JADX_ARGS=(-j "${JOBS}" -d "${JADX_OUT}")
  if [ "${MODE}" = "fast" ] || [ "${NO_RES}" = true ]; then
    JADX_ARGS+=(--no-res)
  fi
  echo "Running: jadx ${JADX_ARGS[*]} ${BASE_APK}"
  # jadx exits non-zero when a few methods fail to decompile; report it without hiding outputs.
  if ! jadx "${JADX_ARGS[@]}" "${BASE_APK}"; then
    echo "WARNING: jadx finished with partial decompilation errors (common on obfuscated APKs); check Smali in ${APKTOOL_OUT} for any failed methods." >&2
  fi
fi

echo "=== Decompile Complete ==="
[ -d "${APKTOOL_OUT}" ] && echo "apktool : ${APKTOOL_OUT}"
[ -d "${JADX_OUT}" ]    && echo "jadx    : ${JADX_OUT}"
echo "TIP: Inspect AndroidManifest.xml first, then use 'rg' on targeted subpackages instead of reading whole trees."

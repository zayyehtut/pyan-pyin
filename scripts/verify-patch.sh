#!/usr/bin/env bash
set -euo pipefail

# Build, dry-run verify, bytecode-audit, and git-hygiene check for Pyan Pyin patches.
# NOTE: work/test.keystore is strictly for same-session rapid testing and is wiped in
# fresh cloud containers. Use Morphe Manager on device for cross-session updates.

usage() {
  cat <<'EOF'
Usage: bash scripts/verify-patch.sh [path-to-apk-or-bundle] [options]

Build-only mode (no APK argument):
  Runs ./gradlew buildAndroid generatePatchesList, validates patches-*.mpp output,
  prints patches-list.json summary, and checks git hygiene.

Full dry-run mode (with APK / .apkm / .xapk / .apks argument):
  1. Builds patches-*.mpp via ./gradlew buildAndroid (unless --skip-build)
  2. Runs morphe-cli patch (--validate, --verify-with-sdk, --keystore work/test.keystore)
  3. Verifies signature with apksigner verify --print-certs
  4. Optionally decompiles one patched class for bytecode review (--inspect-class)
  5. Runs git hygiene check

Options:
  --patch "<name>"        Enable only the named patch (--exclusive); repeatable
  --mpp <path>            Override auto-detected patches/build/libs/patches-*.mpp
  --extra-mpp <path>      Add extra -p <path> bundle before main bundle (repeatable)
  --inspect-class <fqcn>  Decompile a single class from the patched APK into work/out/audit/
  --skip-build            Reuse existing patches/build/libs/patches-*.mpp
  -h, --help              Show this help
EOF
}

APK_INPUT=""
PATCH_NAMES=()
MPP_OVERRIDE=""
EXTRA_MPPS=()
INSPECT_CLASS=""
SKIP_BUILD=false

while [ $# -gt 0 ]; do
  case "$1" in
    --patch)
      PATCH_NAMES+=("${2:-}")
      shift 2
      ;;
    --mpp)
      MPP_OVERRIDE="${2:-}"
      shift 2
      ;;
    --extra-mpp)
      EXTRA_MPPS+=("${2:-}")
      shift 2
      ;;
    --inspect-class)
      INSPECT_CLASS="${2:-}"
      shift 2
      ;;
    --skip-build)
      SKIP_BUILD=true
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    -*)
      echo "ERROR: Unknown option: $1" >&2
      usage
      exit 1
      ;;
    *)
      if [ -n "${APK_INPUT}" ]; then
        echo "ERROR: Unexpected extra argument: $1" >&2
        usage
        exit 1
      fi
      APK_INPUT="$1"
      shift
      ;;
  esac
done

REPO_ROOT="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
cd "${REPO_ROOT}"

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
if [ -d "${SDK_ROOT}/build-tools" ]; then
  BT_DIR="$(find "${SDK_ROOT}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1 || true)"
  [ -n "${BT_DIR}" ] && export PATH="${BT_DIR}:${PATH}"
fi
export PATH="${HOME}/.local/bin:${PATH}"

check_git_hygiene() {
  echo "=== Git Hygiene Check ==="
  local failed=0
  local tracked_and_staged
  tracked_and_staged="$( (git ls-files; git diff --cached --name-only) | sort -u )"

  local bad_files
  bad_files="$(echo "${tracked_and_staged}" | grep -E '^(work/|decompiled/|apks/|morphe-data/)|(\.(apk|apkm|xapk|apks|dex|odex|vdex|mpp|mpe|keystore|jks|p12|pfx)$)|(^|/)morphe-signing\.key$' || true)"
  if [ -n "${bad_files}" ]; then
    echo "ERROR: Forbidden artifacts are tracked or staged in git:" >&2
    echo "${bad_files}" | sed 's/^/  /' >&2
    failed=1
  fi

  local large_files=""
  while IFS= read -r f; do
    [ -f "${f}" ] || continue
    local size
    size="$(wc -c < "${f}" | tr -d ' ')"
    if [ "${size}" -gt 5242880 ]; then
      large_files="${large_files}  ${f} (${size} bytes)"$'\n'
    fi
  done <<< "${tracked_and_staged}"

  if [ -n "${large_files}" ]; then
    echo "ERROR: Tracked/staged file(s) exceed 5 MB:" >&2
    printf '%s' "${large_files}" >&2
    failed=1
  fi

  if [ "${failed}" -ne 0 ]; then
    exit 1
  fi
  echo "Git hygiene OK (no work/, APKs, bundles, keystores, signing keys, or >5 MB files tracked/staged)."
}

find_mpp() {
  find "${REPO_ROOT}/patches/build/libs" -maxdepth 1 -type f -name 'patches-*.mpp' \
    ! -name '*-sources.mpp' ! -name '*-javadoc.mpp' | sort | tail -n 1 || true
}

# Build-only mode
if [ -z "${APK_INPUT}" ]; then
  if [ "${SKIP_BUILD}" = false ]; then
    echo "=== Building .mpp + Running API-26 Check + Generating patches-list.json ==="
    ./gradlew buildAndroid generatePatchesList
  fi

  MPP_FILE="$(find_mpp)"
  if [ -z "${MPP_FILE}" ] || [ ! -s "${MPP_FILE}" ]; then
    echo "ERROR: No patches-*.mpp bundle found under patches/build/libs/" >&2
    exit 1
  fi

  echo "=== Build Verification Passed ==="
  echo "Bundle : ${MPP_FILE} ($(du -h "${MPP_FILE}" | cut -f1))"
  if [ -f "${REPO_ROOT}/patches-list.json" ] && command -v jq >/dev/null 2>&1; then
    echo "Patches in patches-list.json:"
    jq -r '.patches[] | "  - \(.name) (default=\(.default))"' "${REPO_ROOT}/patches-list.json"
  fi
  check_git_hygiene
  exit 0
fi

# Full APK dry-run verification mode
if [ ! -f "${APK_INPUT}" ]; then
  echo "ERROR: APK/bundle file not found: ${APK_INPUT}" >&2
  exit 1
fi

for tool in morphe-cli apksigner; do
  if ! command -v "${tool}" >/dev/null 2>&1; then
    echo "ERROR: Missing '${tool}'. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
done

if [ "${SKIP_BUILD}" = false ]; then
  echo "=== Building .mpp + Running API-26 Check ==="
  ./gradlew buildAndroid
fi

if [ -n "${MPP_OVERRIDE}" ]; then
  MPP_FILE="${MPP_OVERRIDE}"
else
  MPP_FILE="$(find_mpp)"
fi
if [ -z "${MPP_FILE}" ] || [ ! -s "${MPP_FILE}" ]; then
  echo "ERROR: No patches-*.mpp bundle found (use --mpp <path> or check patches/build/libs/)" >&2
  exit 1
fi

for extra in "${EXTRA_MPPS[@]}"; do
  if [ ! -s "${extra}" ]; then
    echo "ERROR: Extra bundle not found or empty: ${extra}" >&2
    exit 1
  fi
done

BASENAME="$(basename "${APK_INPUT}")"
STEM="${BASENAME%.*}"
OUT_DIR="${REPO_ROOT}/work/out"
TMP_DIR="${REPO_ROOT}/work/tmp"
OUT_APK="${OUT_DIR}/${STEM}-patched.apk"
PATCH_LOG="${OUT_DIR}/${STEM}-patch.log"
REPORT_JSON="${OUT_DIR}/${STEM}-report.json"
TEST_KEYSTORE="${REPO_ROOT}/work/test.keystore"

mkdir -p "${OUT_DIR}" "${TMP_DIR}"
rm -f "${OUT_APK}" "${PATCH_LOG}" "${REPORT_JSON}"

if [ ! -f "${TEST_KEYSTORE}" ]; then
  if ! command -v keytool >/dev/null 2>&1; then
    echo "ERROR: Missing 'keytool' to generate ${TEST_KEYSTORE}" >&2
    exit 1
  fi
  echo "Generating throwaway test keystore at ${TEST_KEYSTORE}..."
  keytool -genkeypair -noprompt \
    -keystore "${TEST_KEYSTORE}" \
    -storetype PKCS12 \
    -alias Morphe \
    -keyalg RSA \
    -keysize 2048 \
    -validity 3650 \
    -storepass morphe-test \
    -keypass morphe-test \
    -dname "CN=Pyan Pyin Test" >/dev/null 2>&1
fi

MORPHE_ARGS=(patch)
for extra in "${EXTRA_MPPS[@]}"; do
  MORPHE_ARGS+=(-p "${extra}")
done
MORPHE_ARGS+=(
  -p "${MPP_FILE}"
  -o "${OUT_APK}"
  -r "${REPORT_JSON}"
  -t "${TMP_DIR}"
  --keystore "${TEST_KEYSTORE}"
  --keystore-password=morphe-test
  --keystore-entry-password=morphe-test
  --save-original=OFF
  --validate
)

if [ -d "${SDK_ROOT}/build-tools" ]; then
  MORPHE_ARGS+=("--verify-with-sdk=${SDK_ROOT}")
fi

if [ ${#PATCH_NAMES[@]} -gt 0 ]; then
  MORPHE_ARGS+=(--exclusive)
  for p in "${PATCH_NAMES[@]}"; do
    MORPHE_ARGS+=(-e "${p}")
  done
fi

MORPHE_ARGS+=("${APK_INPUT}")

echo "=== Running morphe-cli Dry-Run Verification ==="
if [ ${#EXTRA_MPPS[@]} -gt 0 ]; then
  echo "Extra    : ${EXTRA_MPPS[*]}"
fi
echo "Bundle   : ${MPP_FILE}"
echo "Input    : ${APK_INPUT}"
echo "Keystore : ${TEST_KEYSTORE} (same-session test only; wiped in fresh containers)"
echo "Log      : ${PATCH_LOG}"

set +e
morphe-cli "${MORPHE_ARGS[@]}" 2>&1 | tee "${PATCH_LOG}"
CLI_EXIT=${PIPESTATUS[0]}
set -e

if [ "${CLI_EXIT}" -ne 0 ]; then
  echo "ERROR: morphe-cli exited with status ${CLI_EXIT}. Check ${PATCH_LOG}" >&2
  exit "${CLI_EXIT}"
fi

if grep -qE 'PatchException|SEVERE:|Failed to apply|FAILED' "${PATCH_LOG}"; then
  echo "ERROR: Patching log contains failure markers. Check ${PATCH_LOG}" >&2
  exit 1
fi

if [ ! -s "${OUT_APK}" ]; then
  echo "ERROR: Expected patched APK was not created: ${OUT_APK}" >&2
  exit 1
fi

echo "=== Verifying APK Signature ==="
apksigner verify --print-certs "${OUT_APK}"

if [ -n "${INSPECT_CLASS}" ]; then
  if ! command -v jadx >/dev/null 2>&1; then
    echo "ERROR: Missing 'jadx' for --inspect-class. Run: bash scripts/setup-env.sh" >&2
    exit 1
  fi
  AUDIT_DIR="${OUT_DIR}/audit/${STEM}"
  rm -rf "${AUDIT_DIR}"
  mkdir -p "${AUDIT_DIR}"
  echo "=== Post-Patch Bytecode Audit: ${INSPECT_CLASS} ==="
  jadx -j "$(nproc 2>/dev/null || echo 4)" --single-class "${INSPECT_CLASS}" --single-class-output "${AUDIT_DIR}" "${OUT_APK}" || true
  echo "Audited class output under: ${AUDIT_DIR}"
  find "${AUDIT_DIR}" -type f | sort | sed 's/^/  /'
fi

check_git_hygiene

echo "=== Verification Complete ==="
echo "Patched APK : ${OUT_APK} ($(du -h "${OUT_APK}" | cut -f1))"
echo "Report JSON : ${REPORT_JSON}"
echo "Note        : Signed with work/test.keystore (same-session testing only)."
echo "              Use Morphe Manager (dev channel or local .mpp) for cross-session updates."

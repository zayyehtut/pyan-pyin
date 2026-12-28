#!/usr/bin/env bash
set -euo pipefail

# Portable, idempotent toolchain bootstrap for Pyan Pyin.
# Installs pinned jadx, apktool, and morphe-desktop CLI under $HOME/.local (no sudo)
# and exposes the newest Android SDK build-tools directory on PATH.

JADX_VERSION="${JADX_VERSION:-1.5.7}"
APKTOOL_VERSION="${APKTOOL_VERSION:-3.0.3}"
MORPHE_DESKTOP_VERSION="${MORPHE_DESKTOP_VERSION:-2.9.0}"

LOCAL_OPT="${HOME}/.local/opt"
LOCAL_BIN="${HOME}/.local/bin"
MARKER="# pyan-pyin-toolchain-path"

mkdir -p "${LOCAL_OPT}" "${LOCAL_BIN}"

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "ERROR: Required command '$1' not found on PATH." >&2
    exit 1
  fi
}

require_cmd curl
require_cmd unzip
require_cmd java

download_file() {
  local url="$1"
  local dest="$2"
  local tmp="${dest}.tmp.$$"
  rm -f "${tmp}"
  echo "Downloading ${url}..."
  curl -fSL --retry 3 --retry-delay 2 -o "${tmp}" "${url}"
  mv -f "${tmp}" "${dest}"
}

# 1. jadx
JADX_DIR="${LOCAL_OPT}/jadx-${JADX_VERSION}"
if [ ! -x "${JADX_DIR}/bin/jadx" ]; then
  JADX_ZIP="${LOCAL_OPT}/jadx-${JADX_VERSION}.zip"
  download_file "https://github.com/skylot/jadx/releases/download/v${JADX_VERSION}/jadx-${JADX_VERSION}.zip" "${JADX_ZIP}"
  rm -rf "${JADX_DIR}"
  mkdir -p "${JADX_DIR}"
  unzip -q "${JADX_ZIP}" -d "${JADX_DIR}"
  chmod +x "${JADX_DIR}/bin/jadx"
  rm -f "${JADX_ZIP}"
else
  echo "jadx ${JADX_VERSION} already installed at ${JADX_DIR}"
fi
ln -sfn "${JADX_DIR}" "${LOCAL_OPT}/jadx"

cat > "${LOCAL_BIN}/jadx" <<'EOF'
#!/usr/bin/env bash
export JAVA_OPTS="${JAVA_OPTS:--Xmx10g}"
exec "${HOME}/.local/opt/jadx/bin/jadx" "$@"
EOF
chmod +x "${LOCAL_BIN}/jadx"

# 2. apktool
APKTOOL_DIR="${LOCAL_OPT}/apktool"
APKTOOL_JAR="${APKTOOL_DIR}/apktool_${APKTOOL_VERSION}.jar"
mkdir -p "${APKTOOL_DIR}"
if [ ! -s "${APKTOOL_JAR}" ]; then
  download_file "https://github.com/iBotPeaches/Apktool/releases/download/v${APKTOOL_VERSION}/apktool_${APKTOOL_VERSION}.jar" "${APKTOOL_JAR}"
else
  echo "apktool ${APKTOOL_VERSION} already installed at ${APKTOOL_JAR}"
fi

cat > "${LOCAL_BIN}/apktool" <<EOF
#!/usr/bin/env bash
exec java -Xmx4g -jar "\${HOME}/.local/opt/apktool/apktool_${APKTOOL_VERSION}.jar" "\$@"
EOF
chmod +x "${LOCAL_BIN}/apktool"

# 3. morphe-desktop CLI
MORPHE_DIR="${LOCAL_OPT}/morphe"
MORPHE_JAR="${MORPHE_DIR}/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar"
mkdir -p "${MORPHE_DIR}"
if [ ! -s "${MORPHE_JAR}" ]; then
  download_file "https://github.com/MorpheApp/morphe-desktop/releases/download/v${MORPHE_DESKTOP_VERSION}/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" "${MORPHE_JAR}"
else
  echo "morphe-desktop ${MORPHE_DESKTOP_VERSION} already installed at ${MORPHE_JAR}"
fi

cat > "${LOCAL_BIN}/morphe-cli" <<EOF
#!/usr/bin/env bash
exec java -Xmx4g -jar "\${HOME}/.local/opt/morphe/morphe-desktop-${MORPHE_DESKTOP_VERSION}-all.jar" "\$@"
EOF
chmod +x "${LOCAL_BIN}/morphe-cli"

# 4. Detect newest Android SDK build-tools directory (if available)
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BUILD_TOOLS_DIR=""
if [ -d "${SDK_ROOT}/build-tools" ]; then
  BUILD_TOOLS_DIR="$(find "${SDK_ROOT}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1 || true)"
fi

if [ -n "${BUILD_TOOLS_DIR}" ]; then
  PATH_ENTRY="${LOCAL_BIN}:${BUILD_TOOLS_DIR}"
else
  PATH_ENTRY="${LOCAL_BIN}"
  echo "WARNING: Android build-tools not found under ${SDK_ROOT}/build-tools (install Android SDK build-tools for aapt2/apksigner/zipalign)." >&2
fi

# 5. Persist PATH idempotently in ~/.bashrc
BASHRC="${HOME}/.bashrc"
touch "${BASHRC}"
# Strip any non-interactive early-return guard so non-interactive shells pick up PATH.
sed -i '/case \$- in/,/esac/d' "${BASHRC}" 2>/dev/null || true

EXPORT_LINE="export PATH=\"${PATH_ENTRY}:\$PATH\" ${MARKER}"
if ! grep -qF "${MARKER}" "${BASHRC}"; then
  printf '\n%s\n' "${EXPORT_LINE}" >> "${BASHRC}"
else
  # Replace existing marked line in case build-tools version changed.
  awk -v marker="${MARKER}" -v line="${EXPORT_LINE}" 'index($0, marker) { print line; next } { print }' "${BASHRC}" > "${BASHRC}.tmp.$$"
  mv -f "${BASHRC}.tmp.$$" "${BASHRC}"
fi

export PATH="${PATH_ENTRY}:${PATH}"

# 6. Verify toolchain
echo "=== Pyan Pyin Toolchain Verification ==="
echo "java       : $(command -v java) ($(java -version 2>&1 | head -n 1))"
if command -v aapt2 >/dev/null 2>&1; then
  echo "aapt2      : $(command -v aapt2) ($(aapt2 version 2>&1 | head -n 1))"
else
  echo "aapt2      : MISSING"
fi
if command -v apksigner >/dev/null 2>&1; then
  echo "apksigner  : $(command -v apksigner) ($(apksigner --version 2>&1 | head -n 1))"
else
  echo "apksigner  : MISSING"
fi
echo "jadx       : $(command -v jadx) ($("${LOCAL_BIN}/jadx" --version 2>&1 | head -n 1))"
echo "apktool    : $(command -v apktool) ($("${LOCAL_BIN}/apktool" --version 2>&1 | head -n 1))"
echo "morphe-cli : $(command -v morphe-cli) ($("${LOCAL_BIN}/morphe-cli" -V 2>&1 | tail -n 1 || true))"
echo "Toolchain setup complete."

#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO_ROOT"

VERSION_NAME="${AADISPLAY_VERSION_NAME:-}"
VERSION_CODE="${AADISPLAY_VERSION_CODE:-}"
KEYSTORE_PATH="${ANDROID_KEYSTORE_PATH:-$HOME/.keystore/aadisplayplus-release.jks}"
KEY_ALIAS="${ANDROID_KEY_ALIAS:-aadisplayplus}"
SKIP_DEBUG_CHECKS=false

usage() {
  cat <<'EOF'
Usage: tools/build_release.sh [options]

Build and verify a signed release APK for AADisplayPlus.

By default (when --version-name and --version-code are not specified), this
script derives the last debug build's version from aa-display/local-version.properties
(patch - 1, code - 1) and exports AADISPLAY_VERSION_NAME / AADISPLAY_VERSION_CODE
so local-version.properties is not incremented during the release build.

Options:
  --version-name <name>   Override versionName (must be paired with --version-code)
  --version-code <code>   Override versionCode (must be paired with --version-name)
  --keystore <path>       Keystore file path (default: ~/.keystore/aadisplayplus-release.jks)
  --alias <alias>         Key alias (default: aadisplayplus)
  --skip-debug-checks     Skip :aa-display:testDebugUnitTest and :aa-display:verifyDebugXposedMetadata
  -h, --help              Show this help message and exit

Environment overrides:
  ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, ANDROID_KEY_PASSWORD
  AADISPLAY_VERSION_NAME, AADISPLAY_VERSION_CODE
EOF
}

resolve_last_debug_version() {
  local props_file="$REPO_ROOT/aa-display/local-version.properties"
  if [[ ! -f "$props_file" ]]; then
    echo "Error: $props_file not found; pass --version-name and --version-code explicitly" >&2
    exit 1
  fi

  local major="" minor="" patch="" code="" line key val
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ -z "$line" || "$line" == \#* ]] && continue
    key="${line%%=*}"
    val="${line#*=}"
    case "$key" in
      versionMajor) major="$val" ;;
      versionMinor) minor="$val" ;;
      versionPatch) patch="$val" ;;
      versionCode) code="$val" ;;
    esac
  done < "$props_file"

  if ! [[ "$major" =~ ^[0-9]+$ && "$minor" =~ ^[0-9]+$ && "$patch" =~ ^[0-9]+$ && "$code" =~ ^[0-9]+$ ]]; then
    echo "Error: Failed to parse version values from $props_file" >&2
    exit 1
  fi

  local target_patch="$patch"
  local target_code="$code"
  if (( patch > 0 && code > 1 )); then
    target_patch=$((patch - 1))
    target_code=$((code - 1))
  fi

  VERSION_NAME="${major}.${minor}.${target_patch}"
  VERSION_CODE="${target_code}"
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version-name)
      [[ $# -ge 2 ]] || { echo "Error: --version-name requires a value" >&2; exit 1; }
      VERSION_NAME="$2"
      shift 2
      ;;
    --version-code)
      [[ $# -ge 2 ]] || { echo "Error: --version-code requires a value" >&2; exit 1; }
      VERSION_CODE="$2"
      shift 2
      ;;
    --keystore)
      [[ $# -ge 2 ]] || { echo "Error: --keystore requires a value" >&2; exit 1; }
      KEYSTORE_PATH="$2"
      shift 2
      ;;
    --alias)
      [[ $# -ge 2 ]] || { echo "Error: --alias requires a value" >&2; exit 1; }
      KEY_ALIAS="$2"
      shift 2
      ;;
    --skip-debug-checks)
      SKIP_DEBUG_CHECKS=true
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

if [[ -n "$VERSION_NAME" && -z "$VERSION_CODE" ]] || [[ -z "$VERSION_NAME" && -n "$VERSION_CODE" ]]; then
  echo "Error: Specify both --version-name and --version-code together" >&2
  exit 1
fi

if [[ -z "$VERSION_NAME" && -z "$VERSION_CODE" ]]; then
  resolve_last_debug_version
fi

if [[ -z "${JAVA_HOME:-}" && -d "$HOME/.local/jdk-17" ]]; then
  export JAVA_HOME="$HOME/.local/jdk-17"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

if [[ ! -f "$KEYSTORE_PATH" ]]; then
  echo "Error: Keystore file not found: $KEYSTORE_PATH" >&2
  exit 1
fi

KEYSTORE_PASSWORD="${ANDROID_KEYSTORE_PASSWORD:-}"
if [[ -z "$KEYSTORE_PASSWORD" ]]; then
  read -rsp "Keystore password: " KEYSTORE_PASSWORD
  echo
fi
if [[ -z "$KEYSTORE_PASSWORD" ]]; then
  echo "Error: Keystore password must not be empty" >&2
  exit 1
fi

KEY_PASSWORD="${ANDROID_KEY_PASSWORD:-}"
if [[ -z "$KEY_PASSWORD" ]]; then
  read -rsp "Key password (press Enter to reuse keystore password): " KEY_PASSWORD
  echo
  if [[ -z "$KEY_PASSWORD" ]]; then
    KEY_PASSWORD="$KEYSTORE_PASSWORD"
  fi
fi

export ANDROID_KEYSTORE_PATH="$KEYSTORE_PATH"
export ANDROID_KEYSTORE_PASSWORD="$KEYSTORE_PASSWORD"
export ANDROID_KEY_ALIAS="$KEY_ALIAS"
export ANDROID_KEY_PASSWORD="$KEY_PASSWORD"
export AADISPLAY_VERSION_NAME="$VERSION_NAME"
export AADISPLAY_VERSION_CODE="$VERSION_CODE"

echo "==> Target release version: $AADISPLAY_VERSION_NAME (code=$AADISPLAY_VERSION_CODE)"

if [[ "$SKIP_DEBUG_CHECKS" == false ]]; then
  echo "==> Running debug unit tests and debug metadata verification..."
  ./gradlew :aa-display:testDebugUnitTest :aa-display:verifyDebugXposedMetadata
fi

echo "==> Building release APK and verifying libxposed metadata..."
./gradlew :aa-display:verifyReleaseXposedMetadata

RELEASE_APK="$(find aa-display/build/outputs/apk/release -maxdepth 1 -type f -name '*.apk' -printf '%T@ %p\n' | sort -nr | head -n 1 | cut -d' ' -f2-)"
if [[ -z "$RELEASE_APK" || ! -f "$RELEASE_APK" ]]; then
  echo "Error: No release APK found under aa-display/build/outputs/apk/release" >&2
  exit 1
fi

APK_SIZE="$(stat -c%s "$RELEASE_APK")"
APK_SHA256="$(sha256sum "$RELEASE_APK" | awk '{print $1}')"

echo
echo "Release build complete:"
echo "  Version: $AADISPLAY_VERSION_NAME (code=$AADISPLAY_VERSION_CODE)"
echo "  APK    : $REPO_ROOT/$RELEASE_APK"
echo "  Size   : $APK_SIZE bytes"
echo "  SHA256 : $APK_SHA256"

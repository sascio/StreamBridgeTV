#!/usr/bin/env bash
#
# Prepare the Android SDK on GitHub Actions runners deterministically.
# Validates existing SDK/NDK components, clears corrupt download caches,
# and installs any missing platform, build-tools, CMake, or NDK pin.

set -euo pipefail

log() { printf '%s\n' "$*"; }
fail() { printf '::error::%s\n' "$*" >&2; exit 1; }
notice() { printf '::notice::%s\n' "$*"; }

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
COMPILE_SDK="${ANDROID_COMPILE_SDK:-36}"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-36.0.0}"
CMAKE_VERSION="${ANDROID_CMAKE_VERSION:-3.22.1}"
NDK_PIN="${ANDROID_NDK_VERSION:-29.0.14206865}"

[[ -d "$SDK" ]] || fail "Android SDK root does not exist: $SDK"
PLATFORM="android-${COMPILE_SDK}"

SDKMANAGER="$(command -v sdkmanager || true)"
if [[ -z "$SDKMANAGER" ]]; then
  for candidate in \
    "$SDK/cmdline-tools/latest/bin/sdkmanager" \
    "$SDK/cmdline-tools/bin/sdkmanager" \
    "$SDK/tools/bin/sdkmanager"; do
    if [[ -x "$candidate" ]]; then
      SDKMANAGER="$candidate"
      break
    fi
  done
fi
[[ -n "$SDKMANAGER" ]] || fail "sdkmanager was not found under $SDK"
log "sdkmanager: $SDKMANAGER"
"$SDKMANAGER" --version
yes | "$SDKMANAGER" --licenses >/dev/null 2>&1 || true

clear_download_cache() {
  local cache="$1"
  [[ -d "$cache" ]] || return 0
  log "Dropping SDK download cache at $cache"
  rm -rf "$cache"
}

component_is_usable() {
  local dir="$1"
  [[ -f "$dir/source.properties" || -f "$dir/package.xml" ]]
}

install_component() {
  local spec="$1" dest="$2" attempts="${3:-3}"
  if component_is_usable "$dest"; then
    log "$spec already installed at $dest"
    return 0
  fi
  if [[ -d "$dest" ]]; then
    log "Removing incomplete $spec at $dest"
    rm -rf "$dest"
  fi
  local attempt
  for attempt in $(seq 1 "$attempts"); do
    clear_download_cache "$SDK/.downloadIntermediates"
    log "Installing $spec (attempt ${attempt}/${attempts})"
    if "$SDKMANAGER" --install "$spec"; then
      if component_is_usable "$dest"; then
        return 0
      fi
      log "$spec left incomplete metadata at $dest"
      rm -rf "$dest"
    else
      log "$spec install attempt ${attempt} failed"
    fi
    sleep $((attempt * 5))
  done
  return 1
}

ndk_usable() {
  local dir="$1"
  [[ -f "$dir/source.properties" && -f "$dir/ndk-build" ]]
}

repair_ndk() {
  local version="$1"
  local dest="$SDK/ndk/$version"
  if ndk_usable "$dest"; then
    log "NDK $version already installed and usable"
    return 0
  fi
  if [[ -d "$dest" ]]; then
    log "Removing broken NDK directory at $dest"
    rm -rf "$dest"
  fi
  install_component "ndk;$version" "$dest" || return 1
  ndk_usable "$dest"
}

install_component "platforms;$PLATFORM" "$SDK/platforms/$PLATFORM" \
  || fail "Could not install platforms;$PLATFORM"

install_component "build-tools;$BUILD_TOOLS" "$SDK/build-tools/$BUILD_TOOLS" \
  || fail "Could not install build-tools;$BUILD_TOOLS"

install_component "cmake;$CMAKE_VERSION" "$SDK/cmake/$CMAKE_VERSION" \
  || fail "Could not install cmake;$CMAKE_VERSION"

if [[ -d "$SDK/ndk" ]]; then
  while IFS= read -r version; do
    [[ -n "$version" ]] || continue
    if ! ndk_usable "$SDK/ndk/$version"; then
      log "Removing unusable preinstalled NDK $version"
      rm -rf "$SDK/ndk/$version"
    fi
  done < <(find "$SDK/ndk" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' 2>/dev/null | sort)
fi

repair_ndk "$NDK_PIN" || fail "Could not install NDK $NDK_PIN"

echo "ANDROID_HOME=$SDK" >> "${GITHUB_ENV:-/dev/null}"
echo "ANDROID_SDK_ROOT=$SDK" >> "${GITHUB_ENV:-/dev/null}"
echo "ANDROID_NDK_HOME=$SDK/ndk/$NDK_PIN" >> "${GITHUB_ENV:-/dev/null}"
echo "ANDROID_NDK_VERSION=$NDK_PIN" >> "${GITHUB_ENV:-/dev/null}"
notice "Android SDK ready: platform=$PLATFORM build-tools=$BUILD_TOOLS cmake=$CMAKE_VERSION ndk=$NDK_PIN"

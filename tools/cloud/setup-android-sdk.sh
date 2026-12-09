#!/usr/bin/env bash
# Installs what Gradle needs to build Daak on a Linux machine (Claude cloud sessions):
#   - JDK 17 (the Gradle toolchain asks for 17; the cloud image ships JDK 21) via apt
#   - Android SDK command-line tools + platform 36 + build-tools 36.0.0 from dl.google.com
# Idempotent. Writes $SDK/.ready on success, $SDK/.failed on failure.
# Needs network access to dl.google.com: in the cloud environment settings, add it to
# "Allowed domains" (Limited access) or use Full access.
set -euo pipefail

SDK="${ANDROID_HOME:-$HOME/.android-sdk}"
CMDLINE_TOOLS_URL="https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip"

mkdir -p "$SDK"
exec 9>/tmp/android-setup.lock
flock -n 9 || { echo "Another Android SDK setup is already running."; exit 0; }
rm -f "$SDK/.ready" "$SDK/.failed"
trap 'echo "Android SDK setup FAILED (see messages above)."; touch "$SDK/.failed"' ERR

SUDO=""
if [ "$(id -u)" -ne 0 ] && command -v sudo >/dev/null 2>&1; then SUDO="sudo -n"; fi

echo "== JDK 17"
if ! ls -d /usr/lib/jvm/*17* >/dev/null 2>&1; then
  $SUDO apt-get update -qq || true
  DEBIAN_FRONTEND=noninteractive $SUDO apt-get install -y -qq openjdk-17-jdk-headless
fi
ls -d /usr/lib/jvm/*17*

# Java ignores HTTPS_PROXY env vars. If the VM uses one, hand it to Gradle and sdkmanager.
proxy="${HTTPS_PROXY:-${https_proxy:-}}"
if [ -n "$proxy" ]; then
  hp="${proxy#*://}"; hp="${hp##*@}"; hp="${hp%%/*}"
  phost="${hp%:*}"; pport="${hp##*:}"
  if [ -n "$phost" ] && [ -n "$pport" ] && [ "$phost" != "$pport" ]; then
    mkdir -p "$HOME/.gradle"
    if ! grep -q 'systemProp.https.proxyHost' "$HOME/.gradle/gradle.properties" 2>/dev/null; then
      {
        echo "systemProp.https.proxyHost=$phost"
        echo "systemProp.https.proxyPort=$pport"
        echo "systemProp.http.proxyHost=$phost"
        echo "systemProp.http.proxyPort=$pport"
        echo "systemProp.http.nonProxyHosts=localhost|127.0.0.1"
      } >> "$HOME/.gradle/gradle.properties"
      echo "== Gradle proxy set to $phost:$pport"
    fi
    export SDKMANAGER_OPTS="-Dhttps.proxyHost=$phost -Dhttps.proxyPort=$pport -Dhttp.proxyHost=$phost -Dhttp.proxyPort=$pport"
  fi
fi

echo "== Android command-line tools"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  tmp="$(mktemp -d)"
  curl -fsSL --retry 3 -o "$tmp/clt.zip" "$CMDLINE_TOOLS_URL"
  if command -v unzip >/dev/null 2>&1; then
    unzip -q "$tmp/clt.zip" -d "$tmp"
  else
    python3 -m zipfile -e "$tmp/clt.zip" "$tmp"
    chmod +x "$tmp"/cmdline-tools/bin/*
  fi
  mkdir -p "$SDK/cmdline-tools"
  rm -rf "$SDK/cmdline-tools/latest"
  mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$tmp"
fi

SM="$SDK/cmdline-tools/latest/bin/sdkmanager"
echo "== Licenses + packages"
yes 2>/dev/null | "$SM" --sdk_root="$SDK" --licenses >/dev/null || true
"$SM" --sdk_root="$SDK" "platforms;android-36" "build-tools;36.0.0" "platform-tools" >/dev/null

touch "$SDK/.ready"
echo "Android SDK ready at $SDK"

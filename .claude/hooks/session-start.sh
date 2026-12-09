#!/usr/bin/env bash
# Claude Code SessionStart hook.
# Does nothing on the laptop. In a Claude cloud session (mobile app / claude.ai/code) it points
# Gradle at an Android SDK and starts installing JDK 17 + the SDK in the background.
set -u
[ "${CLAUDE_CODE_REMOTE:-}" = "true" ] || exit 0

ROOT="${CLAUDE_PROJECT_DIR:-$(cd "$(dirname "$0")/../.." && pwd)}"
SDK="$HOME/.android-sdk"
LOG=/tmp/android-setup.log

if [ -n "${CLAUDE_ENV_FILE:-}" ]; then
  {
    echo "export ANDROID_HOME=$SDK"
    echo "export ANDROID_SDK_ROOT=$SDK"
  } >> "$CLAUDE_ENV_FILE"
fi

# Gradle reads sdk.dir from local.properties (git-ignored; no live-lookup secrets in the cloud).
[ -f "$ROOT/local.properties" ] || echo "sdk.dir=$SDK" > "$ROOT/local.properties"

if [ -f "$SDK/.ready" ]; then
  echo "[cloud setup] Android SDK ready at $SDK."
  exit 0
fi

# Install in the background so the session starts at once.
if command -v setsid >/dev/null 2>&1; then
  setsid nohup bash "$ROOT/tools/cloud/setup-android-sdk.sh" >"$LOG" 2>&1 </dev/null &
else
  nohup bash "$ROOT/tools/cloud/setup-android-sdk.sh" >"$LOG" 2>&1 </dev/null &
fi
echo "[cloud setup] Installing JDK 17 + Android SDK in the background (log: $LOG). Before running Gradle, follow CLAUDE.md > 'Cloud sessions'."
exit 0

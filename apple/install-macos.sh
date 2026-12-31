#!/usr/bin/env bash
set -euo pipefail

SERVER_URL="${TODO_SERVER_URL:-http://127.0.0.1:8095}"
SERVER_URL="${SERVER_URL%/}"
INSTALL_DIR="${TODO_INSTALL_DIR:-/Applications}"
APP_PATH="$INSTALL_DIR/Todo.app"

if [ "$(uname -s)" != "Darwin" ]; then
  echo "This installer is for macOS. For Linux use: $SERVER_URL/download/linux/install.sh" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "Downloading Todo.app from $SERVER_URL..."
curl -fsSL "$SERVER_URL/download/macos/Todo.zip" -o "$TMP_DIR/Todo.zip"

ditto -xk "$TMP_DIR/Todo.zip" "$TMP_DIR/unpacked"
if [ ! -d "$TMP_DIR/unpacked/Todo.app" ]; then
  echo "error: Todo.app not found in archive" >&2
  exit 1
fi

# Close running instance if open
osascript -e 'tell application "Todo" to quit' >/dev/null 2>&1 || true
sleep 0.3

if [ -w "$INSTALL_DIR" ]; then
  rm -rf "$APP_PATH"
  ditto "$TMP_DIR/unpacked/Todo.app" "$APP_PATH"
else
  sudo rm -rf "$APP_PATH"
  sudo ditto "$TMP_DIR/unpacked/Todo.app" "$APP_PATH"
fi

xattr -dr com.apple.quarantine "$APP_PATH" 2>/dev/null || true
codesign --force --deep --sign - "$APP_PATH" >/dev/null 2>&1 || true

echo ""
echo "Installed Todo.app -> $APP_PATH"
echo "Launch with: open -a Todo"
echo "Update anytime by re-running this command."

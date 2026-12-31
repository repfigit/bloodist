#!/usr/bin/env bash
set -euo pipefail

SERVER_URL="${TODO_SERVER_URL:-http://127.0.0.1:8095}"
SERVER_URL="${SERVER_URL%/}"
APP_ID="com.todoapp.linux"
BIN_DIR="$HOME/.local/bin"
APP_DIR="$HOME/.local/share/applications"
ICON_DIR="$HOME/.local/share/icons/hicolor/256x256/apps"
ICON_PATH="$ICON_DIR/$APP_ID.png"
DESKTOP_PATH="$APP_DIR/$APP_ID.desktop"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]:-.}")" 2>/dev/null && pwd || true)"
SYS_PY="/usr/bin/python3"
if [ ! -x "$SYS_PY" ]; then
  SYS_PY="$(command -v python3)"
fi

mkdir -p "$BIN_DIR" "$APP_DIR" "$ICON_DIR"

# Install app script and icon (from local checkout if present, otherwise fetch from server)
if [ -n "$SCRIPT_DIR" ] && [ -f "$SCRIPT_DIR/todo_gtk.py" ] && [ -f "$SCRIPT_DIR/todo-app.png" ]; then
  install -m 755 "$SCRIPT_DIR/todo_gtk.py" "$BIN_DIR/todo-app"
  install -m 644 "$SCRIPT_DIR/todo-app.png" "$ICON_PATH"
else
  echo "Downloading Todo Linux app from $SERVER_URL..."
  TMP_PY="$(mktemp "$BIN_DIR/.todo-app.XXXXXX")"
  TMP_PNG="$(mktemp "$ICON_DIR/.todo-app.XXXXXX")"
  trap 'rm -f "$TMP_PY" "$TMP_PNG"' EXIT
  curl -fsSL "$SERVER_URL/download/linux/todo_gtk.py" -o "$TMP_PY"
  curl -fsSL "$SERVER_URL/download/linux/todo-app.png" -o "$TMP_PNG"
  "$SYS_PY" -B -c "import sys; compile(open(sys.argv[1]).read(), sys.argv[1], 'exec')" "$TMP_PY"
  chmod 755 "$TMP_PY"
  chmod 644 "$TMP_PNG"
  mv -f "$TMP_PY" "$BIN_DIR/todo-app"
  mv -f "$TMP_PNG" "$ICON_PATH"
fi

# Remove legacy desktop entry name so GNOME/Wayland binds strictly to com.todoapp.linux.desktop
rm -f "$APP_DIR/todo-app.desktop"

cat > "$DESKTOP_PATH" <<EOF
[Desktop Entry]
Type=Application
Name=Bloodist
Comment=Bloodist — Data-sovereign self-hosted Todoist replacement (GTK4 + Libadwaita)
Exec=$BIN_DIR/todo-app
Icon=$ICON_PATH
Terminal=false
Categories=Office;Utility;
StartupWMClass=$APP_ID
EOF

gtk-update-icon-cache -f -t "$HOME/.local/share/icons/hicolor" 2>/dev/null || true
update-desktop-database "$APP_DIR" 2>/dev/null || true

# Verify GTK4 + Libadwaita Python bindings on system python3
if ! "$SYS_PY" -c 'import gi; gi.require_version("Gtk","4.0"); gi.require_version("Adw","1"); from gi.repository import Gtk, Adw' 2>/dev/null; then
  echo ""
  echo "NOTE: GTK4 + Libadwaita Python bindings are missing. Install them once:"
  if command -v pacman >/dev/null 2>&1; then
    echo "  sudo pacman -S --needed python-gobject gtk4 libadwaita"
  elif command -v apt >/dev/null 2>&1; then
    echo "  sudo apt update && sudo apt install -y python3-gi gir1.2-gtk-4.0 gir1.2-adw-1"
  else
    echo "  Install python-gobject, gtk4, and libadwaita for your distro."
  fi
fi

echo ""
echo "Installed Todo Linux app (self-updating from $SERVER_URL):"
echo "  Command:  $BIN_DIR/todo-app"
echo "  Icon:     $ICON_PATH"
echo "  Launcher: $DESKTOP_PATH"
echo "  Update:   todo-app --update (or via in-app banner / Settings)"

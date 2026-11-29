#!/bin/sh
# Installs Switchboard for your user: ~/.local/opt/switchboard, a launcher entry
# and the `switchboard` command. Run it again to update. Uninstall: ./install.sh --uninstall
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
DEST="$HOME/.local/opt/switchboard"
APPS="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICONS="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
BIN="$HOME/.local/bin"

if [ "$1" = "--uninstall" ]; then
    rm -rf "$DEST" "$APPS/switchboard.desktop" "$ICONS/scalable/apps/switchboard.svg" "$ICONS/512x512/apps/switchboard.png" "$BIN/switchboard"
    echo "Switchboard removed. Your settings and messages are still in ~/.config/switchboard and ~/.local/share/switchboard."
    exit 0
fi

# Stop a running copy so its files can be replaced.
pkill -f "$DEST/lib/app" 2>/dev/null || true

rm -rf "$DEST"
mkdir -p "$DEST" "$APPS" "$ICONS/scalable/apps" "$ICONS/512x512/apps" "$BIN"
cp -r "$HERE/switchboard/." "$DEST/"
cp "$HERE/switchboard.svg" "$ICONS/scalable/apps/switchboard.svg"
cp "$HERE/switchboard.png" "$ICONS/512x512/apps/switchboard.png"
ln -sf "$DEST/bin/switchboard" "$BIN/switchboard"
sed "s|@EXEC@|$DEST/bin/switchboard|" "$HERE/switchboard.desktop" > "$APPS/switchboard.desktop"
command -v update-desktop-database >/dev/null && update-desktop-database "$APPS" 2>/dev/null || true
command -v gtk-update-icon-cache >/dev/null && gtk-update-icon-cache -q "$ICONS" 2>/dev/null || true

echo "Switchboard installed in $DEST"
echo "Start it from your app launcher, or run: switchboard"
for c in notify-send ffmpeg; do
    command -v "$c" >/dev/null || echo "Optional: install $c ($( [ "$c" = notify-send ] && echo 'libnotify, for notifications' || echo 'for voice messages and video thumbnails'))"
done

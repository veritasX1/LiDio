# Sourced by install.sh (ROOT, DATA, APP_ID set there). Only on this computer, excluded from the published source.
if [ -d lidio/privat ]; then
  cat > "$HOME/.local/bin/lidio-privat" <<SCRIPT
#!/bin/sh
LIDIO_PRIVAT=1 exec /usr/bin/python3 "$ROOT/main.py" "\$@"
SCRIPT
  chmod +x "$HOME/.local/bin/lidio-privat"
  cp "data/$APP_ID.Privat.svg" "$DATA/icons/hicolor/scalable/apps/$APP_ID.Privat.svg"
  sed "s|@EXEC@|$HOME/.local/bin/lidio-privat|" "data/$APP_ID.Privat.desktop.in" > "$DATA/applications/$APP_ID.Privat.desktop"
  python3 -c "
import sys, gi; gi.require_version('GdkPixbuf', '2.0')
from gi.repository import GdkPixbuf
import os
for size in (32, 48, 64, 128, 256, 512):
    f = '$DATA/icons/hicolor/%dx%d/apps' % (size, size); os.makedirs(f, exist_ok=True)
    GdkPixbuf.Pixbuf.new_from_file_at_size('data/$APP_ID.Privat.svg', size, size).savev(f + '/$APP_ID.Privat.png', 'png', [], [])
" || true
  update-desktop-database "$DATA/applications" 2>/dev/null || true
  gtk-update-icon-cache -q -f -t "$DATA/icons/hicolor" 2>/dev/null || true
  echo "LiDio privat installiert – Befehl: lidio-privat"
fi

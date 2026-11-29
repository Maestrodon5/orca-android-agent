#!/bin/sh
# Orca: connect this Mac's AI apps (Claude Desktop, Codex, Cursor, Antigravity) to your phone.
cd "$(dirname "$0")"
if ! command -v node >/dev/null 2>&1; then
  for p in /opt/homebrew/bin /usr/local/bin; do [ -x "$p/node" ] && PATH="$p:$PATH"; done
fi
if ! command -v node >/dev/null 2>&1; then
  echo "Orca needs Node.js. Install it from https://nodejs.org (or: brew install node), then run this again."
  read -r _; exit 1
fi
printf "Code from Orca (Brain > Computer apps > Connect a computer), or press Enter to tap Allow on the phone: "
read -r CODE
if [ -n "$CODE" ]; then node ./orca-setup.js --code "$CODE"; else node ./orca-setup.js; fi
echo "Press Enter to close."; read -r _

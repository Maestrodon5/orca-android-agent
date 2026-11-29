Orca — connect your computer's AI apps to your phone
=====================================================

Works with Claude Desktop, Codex, Cursor and Antigravity on Windows and macOS. Needs Node.js 16+ (https://nodejs.org).

Easiest: on the phone open Orca → Brain → Computer apps → Connect a computer, then open the address it shows
in this computer's browser and follow the page. Or use this folder:

  Windows:  double-click Connect-Orca-Windows.cmd
  Mac:      right-click Connect-Orca-Mac.command → Open (first time), or run:  node orca-setup.js --code 123456

What it does: copies orca-mcp.js to ~/.orca, adds an "orca" MCP server to every supported app it finds
(keeping a .bak-orca backup of each config it changes) and pairs with your phone using the code.
Restart the app afterwards.

Remove:  node orca-setup.js --uninstall
Phone and computer must be on the same Wi-Fi. If your router hides devices from each other, add
--phone http://PHONE-IP:8765 (the address shown in Orca), or plug the phone in by USB with adb installed.

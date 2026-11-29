#!/usr/bin/env node
/*
 * Orca setup — connects this computer's AI apps to the Orca app on your phone. No dependencies.
 *
 *   node orca-setup.js [--code 123456] [--phone http://192.168.1.4:8765] [--only codex,cursor] [--uninstall]
 *
 * 1. Copies the connector to ~/.orca/orca-mcp.js (one stable place, shared by every app).
 * 2. Adds Orca to every app it finds — Claude Desktop, Codex, Cursor, Antigravity — on Windows, macOS or Linux,
 *    keeping a one-time backup of each config file it changes.
 * 3. With --code (shown in Orca → Brain → Computer apps → Connect a computer) it pairs right away, no tap needed.
 */
"use strict";
const fs = require("fs");
const os = require("os");
const path = require("path");
const http = require("http");
const dgram = require("dgram");

const HOME = os.homedir();
const WIN = process.platform === "win32", MAC = process.platform === "darwin";
const ORCA_DIR = path.join(HOME, ".orca");
const CONNECTOR = path.join(ORCA_DIR, "orca-mcp.js");
const NODE = process.execPath;                     // absolute: apps opened from the Dock/Start menu may not have node on PATH
const PC_NAME = os.hostname().replace(/\.local$/i, "");

function arg(name) { const i = process.argv.indexOf("--" + name); return i > 0 ? (process.argv[i + 1] || "") : null; }
const CODE = (arg("code") || process.env.ORCA_CODE || "").replace(/\D/g, "");
const PHONE = (arg("phone") || process.env.PHONE_URL || "").replace(/\/$/, "");
const ONLY = (arg("only") || "").toLowerCase().split(",").map((s) => s.trim()).filter(Boolean);
const UNINSTALL = process.argv.includes("--uninstall");

const appData = process.env.APPDATA || path.join(HOME, "AppData", "Roaming");
const APPS = [
  {
    id: "claude", name: "Claude Desktop", kind: "json",
    dir: WIN ? path.join(appData, "Claude") : MAC ? path.join(HOME, "Library", "Application Support", "Claude") : path.join(HOME, ".config", "Claude"),
    file: "claude_desktop_config.json",
  },
  { id: "codex", name: "Codex", kind: "toml", dir: process.env.CODEX_HOME || path.join(HOME, ".codex"), file: "config.toml" },
  { id: "cursor", name: "Cursor", kind: "json", dir: path.join(HOME, ".cursor"), file: "mcp.json" },
  { id: "antigravity", name: "Antigravity", kind: "json", dir: path.join(HOME, ".gemini", "config"), file: "mcp_config.json",
    detect: [path.join(HOME, ".gemini", "antigravity"), path.join(HOME, ".gemini", "antigravity-ide"), path.join(HOME, ".gemini", "antigravity-cli"), path.join(HOME, ".gemini", "config")] },
];

const say = (s = "") => process.stdout.write(s + "\n");
const ok = (s) => say("  ✓ " + s), warn = (s) => say("  ! " + s), skip = (s) => say("  · " + s);

function backup(file) {
  const b = file + ".bak-orca";
  if (fs.existsSync(file) && !fs.existsSync(b)) fs.copyFileSync(file, b);
}

function entry(app) { return { command: NODE, args: [CONNECTOR, "--client", app.id] }; }

// ------------------------------------------------------------------ JSON configs (Claude Desktop, Cursor, Antigravity)
function writeJson(app) {
  const file = path.join(app.dir, app.file);
  let cfg = {};
  if (fs.existsSync(file)) {
    const raw = fs.readFileSync(file, "utf8").trim();
    if (raw) {
      try { cfg = JSON.parse(raw); }
      catch { throw new Error(`${file} isn't valid JSON — fix it or add Orca by hand (see the snippet in Orca).`); }
    }
  }
  if (typeof cfg !== "object" || Array.isArray(cfg) || !cfg) cfg = {};
  cfg.mcpServers = cfg.mcpServers && typeof cfg.mcpServers === "object" ? cfg.mcpServers : {};
  if (UNINSTALL) delete cfg.mcpServers.orca;
  else cfg.mcpServers.orca = entry(app);
  fs.mkdirSync(app.dir, { recursive: true });
  backup(file);
  fs.writeFileSync(file, JSON.stringify(cfg, null, 2) + "\n");
  return file;
}

// ------------------------------------------------------------------ TOML (Codex): replace our [mcp_servers.orca] table only
function tomlLit(s) { return s.includes("'") ? JSON.stringify(s) : "'" + s + "'"; }   // literal strings keep Windows backslashes as-is

function writeToml(app) {
  const file = path.join(app.dir, app.file);
  let text = fs.existsSync(file) ? fs.readFileSync(file, "utf8") : "";
  const lines = text.split(/\r?\n/), out = [];
  let skipping = false;
  for (const l of lines) {
    const h = l.match(/^\s*\[([^\]]+)\]\s*$/);
    if (h) skipping = /^mcp_servers\.(orca|"orca")(\.|$)/.test(h[1].trim());
    if (!skipping && !/^# Orca — control your Android phone/.test(l)) out.push(l);
  }
  text = out.join("\n").replace(/\n{3,}/g, "\n\n").replace(/\s+$/, "");
  if (!UNINSTALL) {
    const e = entry(app);
    text += (text ? "\n\n" : "") + "# Orca — control your Android phone (added by orca-setup.js)\n[mcp_servers.orca]\n"
      + "command = " + tomlLit(e.command) + "\n"
      + "args = [" + e.args.map(tomlLit).join(", ") + "]\n"
      + "tool_timeout_sec = 180\n";
  }
  fs.mkdirSync(app.dir, { recursive: true });
  backup(file);
  fs.writeFileSync(file, text + "\n");
  return file;
}

// ------------------------------------------------------------------ pairing now (with the code)
function request(method, url, body, timeout = 15000) {
  return new Promise((resolve, reject) => {
    const data = body ? Buffer.from(JSON.stringify(body)) : null;
    const u = new URL(url);
    const req = http.request({ method, hostname: u.hostname, port: u.port || 80, path: u.pathname, timeout,
      headers: Object.assign({ "Content-Type": "application/json", "X-Client": "Orca setup", "X-PC": PC_NAME }, data ? { "Content-Length": data.length } : {}) }, (res) => {
      const c = [];
      res.on("data", (d) => c.push(d));
      res.on("end", () => { let j = null; try { j = JSON.parse(Buffer.concat(c).toString("utf8")); } catch { } resolve({ status: res.statusCode, json: j }); });
    });
    req.on("timeout", () => req.destroy(new Error("timed out")));
    req.on("error", reject);
    if (data) req.write(data);
    req.end();
  });
}

function discover(ms = 7000) {
  return new Promise((resolve) => {
    const sock = dgram.createSocket({ type: "udp4", reuseAddr: true });
    const done = (v) => { try { sock.close(); } catch { } resolve(v); };
    const t = setTimeout(() => done(null), ms);
    sock.on("message", (msg, r) => {
      try { const b = JSON.parse(msg.toString("utf8")); if (b.orca || b.talos) { clearTimeout(t); done({ url: `http://${r.address}:${b.port || 8765}`, name: b.name }); } } catch { }
    });
    sock.on("error", () => { clearTimeout(t); done(null); });
    try { sock.bind(8766); } catch { clearTimeout(t); done(null); }
  });
}

function saveState(s) {
  fs.mkdirSync(ORCA_DIR, { recursive: true });
  fs.writeFileSync(path.join(ORCA_DIR, "bridge.json"), JSON.stringify(s, null, 2));
}

async function pairNow() {
  let url = PHONE, name = "your phone";
  if (!url) { say("  Looking for Orca on your Wi-Fi…"); const f = await discover(); if (f) { url = f.url; name = f.name || name; } }
  if (!url) {
    warn("Couldn't find the phone on this Wi-Fi. The code is saved — the first app that starts will pair with it.");
    saveState({ code: CODE });
    return;
  }
  try {
    const r = await request("POST", url + "/pair", { pc: PC_NAME, app: "Orca setup", code: CODE }, 75000);
    if (r.status === 200 && r.json && r.json.token) {
      saveState({ url, token: r.json.token, name: r.json.name || name });
      ok(`Paired with ${r.json.name || name} (${url})`);
    } else {
      warn((r.json && r.json.error) || `Pairing failed (${r.status}).`);
      saveState({ url, code: CODE });
    }
  } catch (e) {
    warn(`Couldn't reach ${url}: ${e.message}. The code is saved for later.`);
    saveState({ url, code: CODE });
  }
}

// ------------------------------------------------------------------ main
(async () => {
  say("");
  say(UNINSTALL ? "Removing Orca from this computer's apps" : "Orca setup — connect this computer to your phone");
  say(`  ${os.type()} · ${PC_NAME} · node ${process.version}`);
  if (parseInt(process.versions.node, 10) < 16) { warn("Node 16 or newer is needed. Get it from https://nodejs.org"); process.exit(1); }
  say("");

  if (!UNINSTALL) {
    fs.mkdirSync(ORCA_DIR, { recursive: true });
    const src = path.join(__dirname, "orca-mcp.js");
    if (!fs.existsSync(src)) { warn("orca-mcp.js is missing next to this script."); process.exit(1); }
    if (path.resolve(src) !== path.resolve(CONNECTOR)) fs.copyFileSync(src, CONNECTOR);
    ok("Connector installed: " + CONNECTOR);
  }

  const changed = [];
  for (const app of APPS) {
    if (ONLY.length && !ONLY.includes(app.id)) continue;
    const present = (app.detect || [app.dir]).some((d) => fs.existsSync(d)) || ONLY.includes(app.id);
    if (!present) { skip(`${app.name}: not found on this computer`); continue; }
    try {
      const file = app.kind === "toml" ? writeToml(app) : writeJson(app);
      ok(`${app.name}: ${UNINSTALL ? "removed from" : "added to"} ${file}`);
      changed.push(app.name);
    } catch (e) { warn(`${app.name}: ${e.message}`); }
  }

  if (!UNINSTALL && CODE) { say(""); await pairNow(); }
  else if (!UNINSTALL && PHONE) saveState({ url: PHONE });

  say("");
  if (!changed.length) {
    say("No supported apps were found. Install Claude Desktop, Codex, Cursor or Antigravity, then run this again,");
    say("or add Orca by hand with the snippet shown in Orca → Brain → Computer apps.");
  } else if (UNINSTALL) {
    say("Done. Restart " + changed.join(", ") + ".");
  } else {
    say("Done! Restart " + changed.join(", ") + ", then ask it to do something on your phone,");
    say('e.g. "Open YouTube on my phone and search lo-fi music".');
    if (!CODE) say("The first time, tap Allow on the phone.");
  }
  say("");
})().catch((e) => { warn(e.message); process.exit(1); });

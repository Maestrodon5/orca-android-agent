# Security policy

Orca is an AI agent that can read and operate everything on an Android phone. We take security reports seriously, even while the project is in early alpha.

## Supported versions

| Version | Supported |
|---|---|
| Latest alpha release | ✅ security fixes |
| Older alphas | ❌ please update |

## Reporting a vulnerability

**Please don't open a public issue for security problems.**

Report privately through GitHub: go to the repository's **Security** tab → **Report a vulnerability** ([private vulnerability reporting](https://github.com/endlessodds/orca-android-agent/security/advisories/new)).

Please include:
- what an attacker can do, and what they need first (same Wi-Fi, a malicious web page or message, physical access, a malicious app…);
- steps to reproduce, with a proof of concept if possible;
- Orca version, phone model and Android version.

What to expect:
- we acknowledge your report within **7 days**;
- we share a fix plan or our assessment within **30 days**;
- we credit you in the release notes unless you prefer otherwise.

There is no bug bounty at this time.

## In scope

- **Prompt injection** that makes the agent take actions the user didn't ask for, especially bypassing confirmations.
- The **local bridge** (`BridgeServer`, port 8765, UDP beacon 8766): authentication bypass, pairing-code brute force, unauthorized phone control, data leaks.
- The **desktop connector** and installers (`orca-mcp.js`, `orca-setup.js`, `/install.*` scripts served by the phone).
- Leaks of API keys, screenshots or session history to other apps or networks.
- Bypassing panic stop, app blocking or sensitive-info protections.
- Exported Android components that other apps can abuse.

## Known risks (already documented)

These are known weaknesses of the current alpha. Reports that only restate them are welcome as discussion, but they don't count as new findings:

- prompt injection isn't fully prevented (an open problem for all LLM agents);
- bridge traffic isn't encrypted yet, and the pairing code is 6 digits;
- `usesCleartextTraffic` is enabled app-wide (needed for local model servers and the bridge);
- API keys are stored in app-private storage, not hardware-backed.

See [README → Security risks](README.md#security-risks-read-before-installing) for the full user-facing list.

## For users

- Install Orca only from this repository's **Releases** page, and compare the SHA-256 checksum listed there.
- Use a spare phone or block sensitive apps, keep panic stop on, and set spending limits on API keys.

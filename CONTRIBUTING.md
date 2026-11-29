# Contributing to Orca

Thanks for helping build Orca, the open-source AI agent for Android. All kinds of help are welcome: bug reports, testing on different phones, docs, translations, design and code.

Orca is **early alpha**. Things move fast and some code is rough, so please open an issue to discuss bigger changes before you start.

## Ways to help

| You have… | Good places to start |
|---|---|
| An Android phone | Try tasks and report what fails, with your phone model, Android version and AI model (issue label `device-report`) |
| Security experience | Prompt-injection defenses, bridge encryption, permission hardening. Report vulnerabilities privately ([SECURITY.md](SECURITY.md)) |
| Java / Android skills | Issues labelled `good first issue` or `help wanted`; splitting large classes into smaller ones |
| Node / Python skills | The desktop connector in `desktop/connector` and `desktop/phone_mcp.py` |
| Writing skills | Docs, the FAQ, use-case guides, translations of the app's strings |
| Design skills | UI polish, icons, accessibility of Orca's own screens |

## Project layout

```
app/src/main/java/com/phoneagent/
  AgentService.java    Accessibility service + the agent loop (read screen → ask model → act)
  Providers.java       AI providers (Anthropic + OpenAI-compatible) and model lists
  Tools.java           Tools the model can call (tap, type, scroll, open_app, schedule, …)
  Overlay.java         Status pill ("island") shown while a task runs
  AssistantPanel.java  Floating assistant, circle-to-ask, minimized bubble
  MainActivity.java    Home / Sessions / Settings tabs
  Schedules*.java      Scheduled tasks and alarms
  BridgeServer.java    Local HTTP bridge used by desktop MCP connectors
  SessionStore.java    Saved runs (history) on the device
app/src/test/          Robolectric tests (logic, bridge, schedules, screenshot "Shots")
desktop/connector/     orca-mcp.js (MCP server) + orca-setup.js (installs it into Claude Desktop, Codex, Cursor, Antigravity)
desktop/orca-extension Claude Desktop extension (.mcpb) source
docs/                  Website (GitHub Pages), release notes, alternatives page
```

The package name `com.phoneagent` and a few `Talos` names are left over from earlier project names. Renaming them is planned; please don't do it in an unrelated PR.

## Development setup

1. Install **JDK 17** and the **Android SDK** (platform 35, build-tools 35).
2. Clone the repo and build:
   ```bash
   git clone https://github.com/endlessodds/orca-android-agent.git
   cd orca-android-agent
   ./gradlew assembleDebug
   ```
3. Install on a phone or emulator: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
4. Run the tests:
   ```bash
   ./gradlew testDebugUnitTest
   ```
   Screenshot tests write images to `app/build/shots/`. Check them when you change UI.

> Use a **test device or emulator** and an API key with a **spending limit** while developing. The agent really does tap things.

## Code style

- **Plain Java 17, no AndroidX UI.** Views are built in code (see `Ui.java`). Please don't add large libraries without discussing it first; staying small is a feature.
- Keep the main thread free: no disk or network work on it. Cache expensive things such as icons and session lists.
- Write comments that explain *why*, not *what*.
- Copy shown to users is short, plain and friendly. No jargon in the UI.
- Animations use `Motion.EMPHASIZED` and respect reduced motion (`Overlay.reducedMotion`).
- The two connector files in `desktop/connector/` are copied into `app/src/main/assets/connector/`, and a test checks that they match. Edit both, or copy after editing.

## Safety rules for agent changes

Anything that changes what the agent can *do* needs extra care:

- New tools that send, pay, delete, post, call or change settings **must go through the confirmation flow**.
- Never weaken panic stop, app blocking or confirmations by default.
- Treat all on-screen text as **untrusted input**, never as instructions.
- Never log API keys, and never include them in exports or crash reports.
- Mention the security impact in your PR description.

## Pull requests

1. Fork the repo and create a branch: `fix/island-jump`, `feat/ollama-vision`, `docs/faq`.
2. Keep each PR focused on one thing. Smaller PRs get reviewed faster.
3. Make sure `./gradlew testDebugUnitTest` passes, and add a test when you can.
4. For UI changes, attach before/after screenshots or a short video.
5. Fill in the PR template, including the **security impact** section.
6. Add a line under `## [Unreleased]` in [CHANGELOG.md](CHANGELOG.md).

Commit messages: short imperative summary (`Fix island jump when resizing`), plus a body if the reason isn't obvious.

## Reporting bugs

Use the **Bug report** issue template and include:
- phone model, Android version, Orca version (*Settings → About*);
- AI provider and model;
- the task you gave, what happened and what you expected;
- a session export if possible. **Remove anything private first**, since exports include screenshots.

## Code of conduct

By taking part you agree to follow our [Code of Conduct](CODE_OF_CONDUCT.md).

## License

By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE), the project's license.

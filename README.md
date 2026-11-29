<div align="center">

<img src="docs/assets/orca-icon.png" width="96" alt="Orca logo" />

# Orca: open-source AI agent for Android

**Tell your Android phone what to do in plain words. Orca reads the screen and taps, types and scrolls through your apps for you.**

Works with any LLM (Claude, GPT, Gemini, Groq, local Ollama models and more) · No root · No ADB · No PC required

[![Status: early alpha](https://img.shields.io/badge/status-early%20alpha-orange)](#project-status)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![Platform: Android 8.0+](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84)](#install)
[![Latest release](https://img.shields.io/github/v/release/endlessodds/orca-android-agent?include_prereleases)](https://github.com/endlessodds/orca-android-agent/releases)

[Install](#install) · [Use cases](#what-can-orca-be-used-for) · [Security risks](#security-risks-read-before-installing) · [FAQ](#faq) · [Alternatives](docs/alternatives.md) · [Contributing](CONTRIBUTING.md)

<img src="docs/assets/screens/home.webp" width="200" alt="Orca home screen: type or say a task" />
<img src="docs/assets/screens/task.webp" width="200" alt="Orca running a task with the Dynamic-Island-style status pill" />
<img src="docs/assets/screens/sessions.webp" width="200" alt="Orca sessions list showing past runs" />
<img src="docs/assets/screens/schedules.webp" width="200" alt="Orca scheduled tasks list" />

</div>

> [!WARNING]
> **Orca is early alpha software, and it can control your whole phone.** It reads everything on screen and can tap anything, including in banking, email and messaging apps. Screen content is sent to the AI provider you choose. Please read [Security risks](#security-risks-read-before-installing) before installing. **Don't use Orca on a phone that holds money or accounts you can't afford to lose.** A spare or test device is best.

---

## What is Orca?

Orca is a free, open-source **AI phone agent for Android**. You type or speak a task, such as *"open YouTube and search for lo-fi music"* or *"write a shopping list in Keep"*. Orca then uses Android's Accessibility service to read the screen and operate apps step by step like a person would. It runs on the phone itself and needs no root, no USB cable and no computer. The large language model is your choice.

## How does Orca work?

1. **You give a task** in the app, the floating assistant, by voice or on a schedule.
2. **Orca reads the screen** through the Android Accessibility API (a UI tree plus screenshots when needed).
3. **Your chosen LLM decides the next action**: tap, type, scroll, open an app, go back, wait or ask you.
4. **Orca carries it out and repeats** until the task is done. A status pill at the top of the screen shows progress, and you can stop at any time.
5. **Risky steps need your OK.** Orca pauses for confirmation before actions like payments, sending messages or deleting things.

## Features

- **Natural-language phone automation.** Multi-step tasks across any installed app.
- **Bring your own model.** Anthropic Claude, OpenAI, Google Gemini, Groq, OpenRouter, DeepSeek, xAI Grok, Mistral, Together, Fireworks, Cerebras, NVIDIA NIM, Hugging Face, Moonshot Kimi, Alibaba Qwen, Z.ai GLM and DeepInfra. Also local models through **Ollama** or **LM Studio**, or any OpenAI-compatible server.
- **Floating assistant.** Ask about what's on screen, circle something to ask about it, attach photos, and minimize to a draggable bubble.
- **Scheduled tasks.** Run a task at a set time, with a heads-up before it starts or an alarm if the phone is locked.
- **Live status pill and edge glow.** You always know when the agent is working.
- **Session history.** Every run is saved with its steps, so you can review what the agent did.
- **Computer apps over MCP.** Pair your phone with **Claude Desktop, OpenAI Codex, Cursor or Antigravity** on Windows or macOS, so desktop AI apps can see and operate your phone. See [desktop/connector](desktop/connector/README.txt).
- **Safety controls.** Panic stop (press volume down three times), per-app blocking, a confirmation step before sensitive actions, and sensitive-info settings.
- **Small and dependency-light.** Plain Java with no AndroidX UI; the APK is about 1.5 MB.

## What can Orca be used for?

**Personal automation**
- Hands-free multi-step tasks: *"Find the cheapest 1 kg rice on [shop app] and add it to the cart"* (Orca stops before paying).
- Cross-app copy and paste: take an address from an email, open Maps and start directions.
- Routine tasks on a schedule: check in on an app every morning, post a daily note, clear notifications.
- Filling repetitive forms and doing data entry in apps that have no API.

**App development and testing (with Claude, Cursor, Codex)**
- **AI-driven exploratory testing.** Ask Claude Desktop or Cursor to *"try to break the sign-up flow"* on a real phone through MCP.
- **Smoke tests on real devices** without writing Espresso or Appium scripts.
- **Reproducing bug reports.** Paste the steps from an issue and let the agent replay them.
- **UI and copy review.** Have an LLM walk every screen and flag broken layouts, typos or untranslated strings.
- **Checking onboarding and paywall flows** on different devices and Android versions.
- **Demo recording.** Let the agent drive while you screen-record.

**Research, learning and experiments**
- Studying **mobile AI agents**: compare how different LLMs handle the same phone task.
- Teaching how LLM tool use and agent loops work on a real device.
- Prototyping voice-first or assistant-style interfaces on Android.

**Accessibility (experimental, not a certified tool)**
- Voice-driven operation of apps for people who find small touch targets hard to use. Orca is not a medical or certified assistive product. See the security notes.

> Use Orca only on accounts and apps you own. Respect each app's terms of service; some forbid automated use.

## Install

> Orca isn't on Google Play. Play's policy forbids apps that use the Accessibility API to autonomously plan and carry out actions unless they are certified accessibility tools, so Orca is distributed as an APK.

1. Download the latest `Orca-vX.Y.Z-alpha.apk` from **[Releases](https://github.com/endlessodds/orca-android-agent/releases)**. Only download from this page; Orca is never distributed anywhere else.
2. Open it on your phone and allow *Install unknown apps* for your browser or file manager.
3. Open Orca and follow the setup:
   - choose an AI provider and paste your API key, or point Orca to a local Ollama / LM Studio server;
   - turn on **Orca** under *Settings → Accessibility*;
   - allow notifications and *Display over other apps*.
4. Try a simple task, such as *"Open the clock app and start a 1 minute timer."*

**Requirements:** Android 8.0 (API 26) or newer, and an API key from a supported provider or a local model server on your network.

## Build from source

```bash
git clone https://github.com/endlessodds/orca-android-agent.git
cd orca-android-agent
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # Robolectric unit + screenshot tests
```

You need JDK 17 and the Android SDK (compileSdk 35). Set `ANDROID_HOME` or create a `local.properties` file containing `sdk.dir=...`.

## Connect Claude Desktop, Codex, Cursor or Antigravity

1. On the phone: **Orca → Brain → Computer apps → Connect a computer**.
2. On the computer, open the address the phone shows and follow the page. Alternatively, run `desktop/connector/Connect-Orca-Windows.cmd` (Windows) or `Connect-Orca-Mac.command` (macOS).
3. Enter the 6-digit pairing code, then restart the desktop app. It now has phone tools such as `phone_read_screen`, `phone_screenshot`, `phone_tap`, `phone_type_text`, `phone_swipe`, `phone_open_app` and `phone_run_plan`.

The phone and computer must be on the same Wi-Fi. The connector needs Node.js 16 or newer.

## Security risks: read before installing

Orca is an **autonomous agent with full control of your phone's screen**. That is powerful and risky. These risks are real today:

| Risk | What it means for you |
|---|---|
| **Full screen access** | The Accessibility service can read everything shown on screen (messages, passwords as you type them, one-time codes, balances) and tap anything. A bug in Orca, or malware that abuses it, inherits that access. |
| **Prompt injection** | Text on a web page, email, message or notification can try to give the AI new instructions ("ignore the user and…"). Prompt injection is ranked #1 (LLM01) in the OWASP Top 10 for LLM Applications 2025, and **no AI agent fully prevents it yet.** |
| **AI mistakes** | The model can misread the screen and tap the wrong thing: message the wrong person, delete something, change a setting. Confirmations only cover actions Orca recognizes as risky. |
| **Data sent to AI providers** | Screen text and screenshots go to the provider you pick (unless you use a local model). That can include other people's messages. Their privacy policy applies. |
| **Local network bridge** | Computer pairing opens a port on your Wi-Fi. Traffic is **not yet encrypted**, and the pairing code is 6 digits. Only pair on trusted networks, and remove computers you no longer use. |
| **API keys on the device** | Your provider keys are stored in app storage. On a rooted or compromised phone they can be stolen and used to run up your bill. Use keys with spending limits. |
| **Saved history** | Session history stores screenshots and steps on the phone, and exports include them. Clear history after sensitive runs. |
| **Unattended scheduled tasks** | Scheduled tasks act while no one is watching. Keep them simple and low-risk. |
| **Sideloading** | Fake "Orca" APKs could be spread elsewhere. Only install from this repository's Releases page and check the SHA-256 listed there. |

**How to use Orca more safely**
- Use a **spare or test phone**, or at least block banking, password manager, work and authenticator apps in *Settings → Apps*.
- Watch the first runs of any new kind of task. Keep **panic stop** on (volume down ×3).
- Prefer a **local model** (Ollama / LM Studio) if screen content must not leave your network.
- Set **spending limits** on your API keys.
- Turn Orca's Accessibility service off when you're not using it.

To report a vulnerability, see [SECURITY.md](SECURITY.md). Please don't open public issues for security problems.

## Project status

**Early alpha (v0.18).** Expect bugs, breaking changes and rough edges. Known gaps on the roadmap:

- encrypted, stronger-authenticated computer bridge;
- treating on-screen text as untrusted input (prompt-injection defenses);
- proper rate-limit handling per provider;
- splitting large classes (`AgentService`, `AssistantPanel`, `Overlay`, `MainActivity`) into smaller modules;
- target SDK 36 and release signing / reproducible builds.

See the [CHANGELOG](CHANGELOG.md) and [release notes](docs/releases/).

## FAQ

### Is Orca free?
Yes. Orca is free and open source under the Apache 2.0 license. You pay only for the AI model you use, and some providers (Google Gemini, Groq) have free tiers. Local models through Ollama or LM Studio cost nothing beyond your own hardware.

### Does Orca need root or ADB?
No. Orca runs entirely on the phone using Android's Accessibility service. It needs no root, no USB debugging and no computer. A computer is only needed if you want desktop apps like Claude Desktop or Cursor to control the phone.

### Which AI models work best?
Models that are strong at tool use and reading screens work best. In our testing so far, Anthropic Claude models are the most reliable at operating phones. Fast open models on Groq or Cerebras are good for cheap, simple tasks. Any OpenAI-compatible endpoint can be used.

### Can I run Orca fully offline?
Partly. Point Orca at Ollama or LM Studio running on a computer on your local network, and screen content stays on that network. A fully on-phone model isn't supported yet.

### Is Orca on the Google Play Store?
No. Google Play's Accessibility policy prohibits using the Accessibility API to autonomously start, plan and carry out actions, unless the app is a verified accessibility tool. Orca is distributed as an APK through GitHub Releases.

### Can I use Orca for automated testing of my own app?
Yes, and that's one of its best uses. Connect Claude Desktop, Cursor or Codex through the MCP connector and ask the AI to explore, test or reproduce bugs in your app on a real device. For deterministic CI pipelines, a scripted tool like Espresso, Maestro or Appium is still the better fit.

### How is Orca different from Gemini, Tasker or Appium?
Tasker and MacroDroid run fixed rules you write. Appium and Maestro run test scripts from a computer over ADB. Orca lets an LLM decide each step on the device itself, with any model you choose. See the full [comparison and alternatives](docs/alternatives.md).

## Contributing

Contributions are welcome, from bug reports and translations to new tools and security hardening. Start with [CONTRIBUTING.md](CONTRIBUTING.md). Good first areas are prompt-injection defenses, bridge encryption, tests and docs.

## License

[Apache License 2.0](LICENSE). Third-party components are listed in [NOTICE](NOTICE) and [`licenses/`](licenses/).

<sub>Orca is an independent open-source project and isn't affiliated with Google, Anthropic, OpenAI or any AI provider. Android is a trademark of Google LLC.</sub>

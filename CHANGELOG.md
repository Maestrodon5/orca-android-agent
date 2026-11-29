# Changelog

All notable changes to Orca are listed here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow [Semantic Versioning](https://semver.org/) with an `-alpha` tag while the project is in early alpha.

## [Unreleased]

## [0.18.0-alpha] - 2026-11-29

First public open-source release.

### Changed
- Tabs (Home, Sessions, Settings) are built once and cross-fade instantly, with no blank frame. Sessions and Settings are prepared in the background after launch.
- The Sessions list reads cached summaries instead of re-parsing every saved run; app icons and storage size are cached.
- The minimized assistant bubble drags smoothly, glides to the nearest edge and remembers its spot.
- Reopening the assistant from the bubble shows the green edge glow again.
- The status pill resizes in sync with its window (no sideways jump), and "Done" shrinks and fades out in one motion.

## [0.17.0-alpha] - 2026-11-29
### Added
- **Computer apps:** one MCP connector for Claude Desktop, OpenAI Codex, Cursor and Antigravity on Windows and macOS.
- `orca-setup.js` installer, a setup page served by the phone, one-line installers, 6-digit pairing, and a list of paired computers with removal.

## [0.16.0-alpha] - 2026-11
### Added
- "No internet connection" handling in the status pill, the assistant and chats, with a stop confirmation.
- Plan counter (for example "1/5") in the status ring, and an orb image in the pill.
- Green edge glow while a task runs.
### Removed
- Provider rate-limit countdown (to be redone properly).

## [0.15.0-alpha] - 2026-11
### Added
- Draw on the screen to circle something and ask about it.
- "+" menu (Circle, Whole screen, Photos, Camera) and an attachment tray.
- Minimize the assistant to a bubble; drag it onto the × to close.
### Fixed
- Assistant keyboard handling.

## [0.14.0-alpha] - 2026-11
### Changed
- Redesigned alarm screen and compact list rows; simpler Sessions wording.

## [0.13.0-alpha] - 2026-11
### Added
- Scheduled tasks: a heads-up before running when the phone is unlocked; an alarm, notification or run-on-unlock when it is locked.

## [0.12.0-alpha] - 2026-11
### Added
- Circle-to-ask with a resizable selection box.

## [0.11.0-alpha] - 2026-11
### Added
- Code blocks with Copy, a copy button under answers, and assistant chats listed in Sessions.

## [0.10.0-alpha] - 2026-11
### Added
- Floating assistant overlay and LaTeX math rendering.

## [0.1.0 – 0.9.0] - 2026-11
- Private prototypes (earlier names: Phone Agent, Talos): the agent loop, providers, status pill, onboarding and session history.

[Unreleased]: https://github.com/endlessodds/orca-android-agent/compare/v0.18.0-alpha...HEAD
[0.18.0-alpha]: https://github.com/endlessodds/orca-android-agent/releases/tag/v0.18.0-alpha

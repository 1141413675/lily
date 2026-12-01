<p align="center">
  <img src="docs/images/hero.png" alt="Lily" width="100%">
</p>

<h3 align="center">A local-first AI companion app for Android</h3>

<p align="center">
  <a href="https://github.com/1141413675/lily/actions"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/1141413675/lily/ci.yml?style=flat-square"></a>
  <img alt="Android 11+" src="https://img.shields.io/badge/Android-11%2B-83608C?style=flat-square">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1-83608C?style=flat-square">
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-83608C?style=flat-square">
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-83608C?style=flat-square"></a>
</p>

<p align="center">
  中文 · <a href="README.md">README</a>　|　Chat · Voice calls · Multi-character · Group chat · Feed · Memory
</p>

---

Lily is an open-source AI companion for Android. Keep a few characters, talk with them by text or
voice, watch them post to a private feed, and let them remember what you said and how long you have
been together.

> AI companionship is like a lily: beautiful, fragrant, and poisonous to cats. Too controllable is
> frightening; too charming is just as dangerous. Lily wants to be the flower that keeps its own
> label attached.

Characters, messages, memories and call records stay on your phone. No account, no cloud sync, no
analytics SDK.

## Screens

| Character home | Chat settings |
| --- | --- |
| ![Character home](docs/images/role-profile.png) | ![Chat settings](docs/images/chat-settings.png) |

| Theme · light | Theme · dark |
| --- | --- |
| ![Light theme](docs/images/theme-light.png) | ![Dark theme](docs/images/theme-dark.png) |

## What it does

- **Chat and voice calls** — text, voice notes, images, stickers, forwards, song cards; every message
  type has a long-press menu. Speech is synthesised sentence by sentence and streamed. Calls are
  turn-based: stop talking for about a second and the recording ends; recognised, thinking and
  speaking states each look different. Speaker / earpiece switching, echo cancellation, and a
  status-bar call bubble so a call survives going to the background.
- **Many characters, group chats** — each character has its own profile, persona, voice, chat,
  memory and call history; several agents live in one app. Group chats are one room per file with
  per-room unread counts.
- **Feed and image generation** — characters post on their own, with generated images cropped to a
  fixed ratio. Like, comment, reply and forward.
- **Memory and relationship** — memories are Basic Memory Markdown notes with optional local vector
  search and a Chinese keyword fallback; a relationship page tracks days together and how you get
  along. Overnight "dreams" tidy up the day. Deleted characters and chats go to a trash bin.
- **Vendor capability packs** — pick one provider and chat, vision, web search, link reading, voice
  and image generation all switch together; or configure each one separately (Volcano Ark, OpenAI,
  Anthropic, Gemini, DeepSeek, Moonshot, Zhipu, SiliconFlow, OpenRouter, Ollama / LM Studio ...).
  Keys are encrypted locally with AndroidX Security Crypto.
- **Optional phone actions (inherited from upstream)** — with the accessibility service enabled, a
  character can follow skills (`SKILL.md` / `flow.yaml`) to operate the phone. Every step passes the
  Sentinel policy layer: password fields and secure screens are denied; payments, sending and
  deleting ask you first. MCP servers can be attached as well.

## Stack

Kotlin 2.1 · Jetpack Compose + Material 3 with a custom token set · Coroutines / Flow ·
OkHttp + kotlinx.serialization · JUnit / Robolectric / Paparazzi · Android 11 (API 30) and up.

## Modules

```
lily/
├── app/            # UI and feature wiring: chat, calls, feed, memory, settings
├── core-api/       # contracts and data types, the only thing every module depends on
├── core-agent/     # orchestration: chat, prompts, tools, operator loop, approvals
├── core-llm/       # OpenAI / Anthropic compatible model clients
├── core-memory/    # Basic Memory Markdown notes + retrieval
├── core-skills/    # skill loading and validation
├── core-sentinel/  # allow / ask / deny policy with an audit trail
├── core-mcp/       # MCP client
├── core-device/, core-health/  # device abstractions, health data and step counting
├── hands/          # Android accessibility layer
├── web-server/     # web version server
├── ios-hands/, ios-runner/     # iOS device interface and Mac runner
├── cli/, skills/examples/      # skill developer CLI and sample skills
└── docs/, scripts/             # documentation and build scripts
```

`core-*` are plain Kotlin/JVM modules with no Android API dependency, so their tests run anywhere.
See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (Chinese).

## Build

JDK 17 and Android SDK 35.

```
scripts/gradle.sh --online test :app:assembleDebug   # first run fetches dependencies
scripts/gradle.sh test :app:assembleDebug            # later runs work offline
```

`scripts/gradle.sh` wraps `./gradlew` and keeps build output outside the checkout. GitHub Actions
builds a debug APK as well.

After installing: open **Me → Models and APIs**, pick a provider and enter the API key (address and
model are prefilled), then go back to **Chat** and start talking. Enable the accessibility service
only if you want phone actions.

## Privacy

- Everything is written to app-private storage on your device; memories are readable Markdown under
  `/sdcard/Android/data/dev.lily.app/files/memory/` and can be pulled with `adb`.
- Keys are encrypted at rest and only sent to the provider you configured, in the request headers.
- There is no backend, no account system, no analytics and no ad SDK. Nobody else receives your
  content.
- Uninstalling removes everything; back up what you care about.

## Upstream

Lily is built on the open-source project Xiaoman (MIT, upstream copyright retained). The
accessibility-driven phone-action loop, Sentinel, the Basic Memory format, the skill system, MCP,
the iOS and web versions come from upstream. Multi-character companionship, voice calls, group
chats, the feed with image generation, memory and relationship tracking, and the interface redesign
are Lily's own work.

## License

[MIT](LICENSE), based on Xiaoman with the upstream copyright notice retained.

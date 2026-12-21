<p align="center">
  <img src="screenshots/icon.svg" alt="Hermes Hybrid AI icon" width="96" />
</p>

# Hermes Hybrid AI (Android)

[![Build & Release Android APK](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml/badge.svg)](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/Vrbx84/hermes-hybrid-app?label=Release)](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2026%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![LiteRT-LM](https://img.shields.io/badge/LiteRT--LM-0.21.0%20%7C%20Gemma%204%20E4B-8B5CF6)](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm)
[![llama.cpp](https://img.shields.io/badge/llama.cpp-GGUF%20Native%20JNI-38BDF8)](https://github.com/ggml-org/llama.cpp)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**Hermes Hybrid AI** is a privacy-first Android AI assistant that combines **on-device offline inference (Google LiteRT-LM + native `llama.cpp` GGUF)** with **real-time online search**. When connected to the internet, it grounds replies in live web search, trends, and news; when offline, it runs completely on-device without sending data to external servers.

---

## Screenshots

| Home | Online Mode (Live Trends) | Offline Mode | Setup & Model Manager |
|:---:|:---:|:---:|:---:|
| <img src="screenshots/01_home.jpg" width="190" alt="Home screen" /> | <img src="screenshots/02_online_trends.jpg" width="190" alt="Online live trends" /> | <img src="screenshots/03_offline_mode.jpg" width="190" alt="Offline mode" /> | <img src="screenshots/04_setup_models.jpg" width="190" alt="Setup and model manager" /> |

---

## System Requirements

| Requirement | Details |
|---|---|
| **Architecture** | **`arm64-v8a` only** (64-bit ARM phones; 32-bit `armeabi-v7a` and x86 emulators are not supported) |
| **Android Version** | **Android 8.0+ (`minSdk 26`, `targetSdk 35`)** |
| **App Storage (Online mode)** | ~40–60 MB |
| **Gemma 4 E4B (`.litertlm`)** | **~3.3 GB** free storage · **6–8 GB RAM** recommended |
| **Dolphin 3B Uncensored (`.gguf` Q4_K_M)** | **~2.0 GB** free storage · **4–6 GB RAM** recommended |

---

## Key Features

- **Hybrid Routing (`Auto` | `Online` | `Offline`):**
  - `HybridAgentRouter` classifies each message (`WIKI_LOOKUP`, `MEMORY_RECALL`, `CASUAL_OR_META`, `EXPAND_FOLLOWUP`, `TOPIC_PIVOT`, `NEW_QUERY`) to route between live search, local knowledge, or direct offline inference.
  - Supports live token streaming, instant cancellation, Markdown rendering, selectable text, **Copy**, **Listen/Stop (TTS)**, and built-in **Voice Input (Mic)**.
- **Dual On-Device Offline LLM Engines:**
  - **LiteRT-LM `0.21.0`:** Supports `gemma-4-E4B-it.litertlm` and `gemma-4-E4B-it-gpu.litertlm` with a **CPU / GPU** backend toggle.
  - **Native `llama.cpp` JNI (`GGUF`):** Supports `.gguf` models directly on-device, including a built-in **Dolphin 3B Uncensored (Q4_K_M)** preset.
  - Built-in resumable model downloader (`.part` temp safety + live progress) and local file importer in the **Setup** tab.
- **Live Internet Search (`WebSearchPlugin`):**
  - Live web search via DuckDuckGo HTML, live headlines via Google News RSS & Google Trends RSS, and webpage/trends parsing via `r.jina.ai`.
  - Expandable citation drawer (`Sources`) with clickable links under each online response.
- **Local Markdown / Wiki Knowledge Sync (`WikiManager`):**
  - Connect any local Android Markdown/Obsidian folder via Storage Access Framework (`OpenDocumentTree`) or sync a GitHub Markdown repository (public or private with a Personal Access Token).
  - **Instant Exact-Row Search:** Fast, zero-LLM grep-style lookup across synced `.md` files with multilingual script/phonetic matching.
- **Persistent Chat History, Memory & Skills:**
  - **Chat History (`ChatHistoryManager`):** Saves multi-turn conversations locally in `chat_history.json`.
  - **Long-Term Memory (`MemoryManager`):** Room SQLite (`hermes_memory.db`) + `memory_notes.md`. Use `/remember <fact>` in chat or manage entries in the **Memory** tab.
  - **Custom Skills (`SkillManager`):** Create and edit `.md` instruction files in `files/skills/` directly from the **Skills** tab.
- **Update Checker (`AppUpdater`):**
  - Checks GitHub Releases via the public web redirect (avoiding `api.github.com` HTTP 403 rate limits on mobile networks) and opens the release APK in your browser for **in-place updates**.
  - Does **not** request `REQUEST_INSTALL_PACKAGES`.

---

## Security & Privacy

- Offline chats, local memory, skills, and synced Markdown notes stay on your device.
- **GitHub Personal Access Tokens** (used for optional private repo sync) are encrypted at rest with **Android Keystore (`AES/GCM/NoPadding`, 256-bit key)**; legacy plain-text tokens are migrated automatically.
- No `REQUEST_INSTALL_PACKAGES` permission and no analytics/trackers.

---

## Installation (APK)

1. Download the latest signed release `HermesHybrid-v*.apk` from [Releases](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest).
2. Install on an `arm64-v8a` Android 8.0+ device.
3. For future updates, tap **Setup → Check for App Update** — it opens the latest release in your browser and updates **in-place** without uninstalling (same package ID & release key).

### First-Time Setup

1. Open the **Setup** tab and choose either **CPU (Stable)** or **GPU (Fast)**.
2. Pick a model preset (**Gemma 4 E4B `.litertlm`** or **Dolphin 3B Uncensored `.gguf`**) and tap **Download Model in App**, or import an existing model file from device storage.
3. Optionally connect a local Markdown folder or GitHub repo under **Wiki & GitHub Repo Sync**.

---

## Building from Source

This repository includes the **Gradle 9.3.1 Wrapper** (`gradlew` / `gradlew.bat`), so you don't need to install Gradle separately.

### Requirements
- **JDK:** 21
- **Gradle Wrapper:** 9.3.1 (bundled) | **AGP:** 9.1.1 | **Kotlin:** 2.2.21
- **Android SDK:** `compileSdk 35`, `minSdk 26`, `targetSdk 35` (with NDK & CMake for `llama.cpp`)

### Build Steps

```bash
git clone https://github.com/Vrbx84/hermes-hybrid-app.git
cd hermes-hybrid-app

# Required for the native GGUF engine (same step used in GitHub Actions)
git clone --depth 1 https://github.com/ggml-org/llama.cpp.git app/src/main/cpp/llama.cpp

# Build APK (Linux/macOS)
./gradlew assembleDebug -PappVersionName=1.0.0 -PappVersionCode=1

# Build APK (Windows)
# gradlew.bat assembleDebug -PappVersionName=1.0.0 -PappVersionCode=1
```

For signed release builds, provide a keystore and set `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` before running `./gradlew assembleRelease`. (All `*.keystore`, `*.jks`, and `*.apk` files are ignored by `.gitignore`.)

---

## Project Structure

```text
app/src/main/
├── cpp/
│   ├── CMakeLists.txt               # Native build config for llama.cpp JNI
│   └── llama_jni.cpp                # JNI bridge for on-device GGUF inference
└── java/com/alam/hermeshybrid/
    ├── MainActivity.kt              # Jetpack Compose UI (Chat, Memory, Skills, Setup, History, TTS/Mic)
    ├── engine/
    │   ├── HybridAgentRouter.kt     # TurnIntent classification and online/offline/wiki routing
    │   ├── LocalLlmEngine.kt        # Unified engine wrapper (LiteRT-LM + llama.cpp)
    │   ├── LlamaCppEngine.kt        # Kotlin wrapper for native llama.cpp JNI bridge
    │   ├── ModelDownloader.kt       # Resumable .litertlm / .gguf model downloader
    │   ├── AppUpdater.kt            # Zero-rate-limit GitHub Releases checker (opens browser)
    │   └── NetworkMonitor.kt        # Network availability monitor
    ├── memory/
    │   ├── MemoryDatabase.kt / Dao / Entity / MemoryManager.kt
    │   └── ChatHistoryManager.kt    # Persistent JSON chat session storage
    ├── plugins/
    │   ├── WebSearchPlugin.kt       # Live web, news, trends, and URL reader plugin
    │   └── LocalNotesPlugin.kt      # Offline notes plugin
    ├── skills/
    │   └── SkillManager.kt          # Markdown skill file manager
    └── wiki/
        └── WikiManager.kt           # Encrypted token storage, SAF/GitHub sync & instant search
screenshots/                         # App icon (icon.svg) and store screenshots
```

---

## License

This project is licensed under the [MIT License](LICENSE).

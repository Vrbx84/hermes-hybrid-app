# Hermes Hybrid AI (Android)

[![Build & Release Android APK](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml/badge.svg)](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/Vrbx84/hermes-hybrid-app?label=Release)](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2026%2B%20(Target%2035)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![LiteRT-LM](https://img.shields.io/badge/LiteRT--LM-0.21.0%20%7C%20Gemma%204%20E4B-8B5CF6)](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

**Hermes Hybrid AI** is a privacy-first Android AI assistant that combines **on-device offline inference (Google LiteRT-LM + Gemma 4 E4B)** with **real-time online search**. When connected to the internet, it grounds replies in live web search, trends, and news; when offline, it runs completely on-device without sending data to external servers.

---

## Key Features

- **Hybrid Routing (`Auto` | `Online` | `Offline`):**
  - `HybridAgentRouter` classifies each message (`WIKI_LOOKUP`, `MEMORY_RECALL`, `CASUAL_OR_META`, `EXPAND_FOLLOWUP`, `TOPIC_PIVOT`, `NEW_QUERY`) to decide whether to use live search, local knowledge, or direct offline inference.
  - Supports live token streaming (`sendMessageStream`), instant cancellation (`cancelProcess()`), and session reset (`New Chat`).
- **On-Device Offline LLM (`LiteRT-LM 0.21.0`):**
  - Supports `gemma-4-E4B-it.litertlm` and `gemma-4-E4B-it-gpu.litertlm` with a **CPU / GPU** backend toggle.
  - Built-in resumable model downloader (`.part` temp safety + live progress) and local `.litertlm` file importer in the **Setup** tab.
- **Live Internet Search (`WebSearchPlugin`):**
  - Live web search via DuckDuckGo HTML.
  - Live headlines via Google News RSS and Google Trends RSS.
  - Direct webpage reading and live trends parsing via `r.jina.ai`.
  - Expandable citation drawer (`Sources`) with clickable links under each online response.
- **Local Markdown / Wiki Knowledge Sync (`WikiManager`):**
  - Connect any local Android Markdown/Obsidian folder via Storage Access Framework (`OpenDocumentTree`) or sync a GitHub Markdown repository (public or private with a Personal Access Token).
  - **Instant Exact-Row Search:** Fast, zero-LLM grep-style lookup across synced `.md` files with multilingual script/phonetic matching and automatic fallback to full-folder overview summaries.
- **Persistent Chat History, Memory & Skills:**
  - **Chat History (`ChatHistoryManager`):** Saves multi-turn conversations locally in `chat_history.json` and restores them across app restarts.
  - **Long-Term Memory (`MemoryManager`):** Stores facts in Room SQLite (`hermes_memory.db`) and `memory_notes.md`. Use `/remember <fact>` in chat or manage entries in the **Memory** tab.
  - **Custom Skills (`SkillManager`):** Create and edit `.md` instruction files in `files/skills/` directly from the **Skills** tab.
- **In-App Self-Updater (`AppUpdater`):**
  - Checks GitHub Releases on startup and lets you download and install newer APKs directly from the **Setup** tab or top notification banner.

---

## Installation (APK)

1. Download the latest `HermesHybrid-v*.apk` from the [Releases](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest) page.
2. Open the APK on your Android device (API 26+) and allow **"Install unknown apps"** if prompted.
3. For future updates, use **Setup → App Update** or tap the update banner inside the app.

### First-Time Setup

1. **Load an Offline Model:**
   - Open the **Setup** tab.
   - Under **Offline Model (Gemma 4 E4B LiteRT-LM)**, tap **Download Model in App** (or import an existing `.litertlm` file from device storage).
   - Choose **CPU (Stable)** or **GPU (Fast)**. Once the status turns green (`Ready`), offline inference is active.
2. **Connect a Local Knowledge Folder (Optional):**
   - Under **Setup → Wiki & GitHub Repo Sync**, tap **Connect Phone Wiki Folder** to select a local folder of `.md` notes, or enter a GitHub `owner/repo` to sync Markdown notes for offline search.

---

## Building from Source

### Requirements
- **JDK:** 21
- **Gradle:** 9.3.1 | **AGP:** 9.1.1 | **Kotlin:** 2.2.21
- **Android SDK:** `compileSdk 35`, `minSdk 26`, `targetSdk 35`

### Build Steps

```bash
git clone https://github.com/Vrbx84/hermes-hybrid-app.git
cd hermes-hybrid-app
./gradlew assembleDebug
```

The compiled APK will be generated at:
`app/build/outputs/apk/debug/app-debug.apk`

---

## Project Structure

```text
app/src/main/java/com/alam/hermeshybrid/
├── MainActivity.kt                  # Jetpack Compose UI (Chat, Memory, Skills, Setup tabs + History dialog)
├── engine/
│   ├── HybridAgentRouter.kt         # TurnIntent classification and online/offline/wiki routing
│   ├── LocalLlmEngine.kt            # LiteRT-LM 0.21.0 Gemma 4 E4B streaming and cancellation
│   ├── ModelDownloader.kt           # Resumable .litertlm model downloader
│   ├── AppUpdater.kt                # GitHub Releases self-updater and FileProvider installer
│   └── NetworkMonitor.kt            # Network availability monitor
├── memory/
│   ├── MemoryDatabase.kt / Dao / Entity / MemoryManager.kt
│   └── ChatHistoryManager.kt        # Persistent JSON chat session storage
├── plugins/
│   ├── WebSearchPlugin.kt           # Live web, news, trends, and URL reader plugin
│   └── LocalNotesPlugin.kt          # Offline notes plugin
├── skills/
│   └── SkillManager.kt              # Markdown skill file manager
└── wiki/
    └── WikiManager.kt               # Local SAF / GitHub Markdown sync and instant exact-row search
```

---

## License

This project is licensed under the [MIT License](LICENSE).

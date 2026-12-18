# Hermes Hybrid AI (Android)

[![Build & Release Android APK](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml/badge.svg)](https://github.com/Vrbx84/hermes-hybrid-app/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/Vrbx84/hermes-hybrid-app?label=Release)](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest)
[![Android](https://img.shields.io/badge/Android-API%2026%2B%20(Target%2035)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![LiteRT-LM](https://img.shields.io/badge/LiteRT--LM-0.21.0%20%7C%20Gemma%204%20E4B-8B5CF6)](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm)

**Hermes Hybrid AI** ek privacy-first Android AI assistant hai jo **On-Device Offline AI (Google LiteRT-LM + Gemma 4 E4B)** aur **Live Online Search** ko ek single dark-mode app mein combine karta hai. Internet ON hone par yeh real-time web, Google Trends, X/Twitter trends, aur news ke saath jawab deta hai — aur Internet OFF hone par poori tarah offline phone par chalta hai.

---

## Screenshots

| Online Mode + Live Sources | Wiki Read & Instant Search | GPU Mode + Chat History |
| :---: | :---: | :---: |
| <img src="docs/screenshots/chat-online.jpg" width="240" alt="Online Mode Chat" /> | <img src="docs/screenshots/chat-wiki.jpg" width="240" alt="Offline Wiki Search" /> | <img src="docs/screenshots/chat-gpu-history.jpg" width="240" alt="GPU Mode and Chat History" /> |

---

## Key Features

- **Smart Hybrid Routing (`Auto` | `Online` | `Offline`):**
  - `HybridAgentRouter` har message ka intent classify karta hai (`WIKI_LOOKUP`, `MEMORY_RECALL`, `CASUAL_OR_META`, `EXPAND_FOLLOWUP`, `TOPIC_PIVOT`, `NEW_QUERY`).
  - Live token streaming (`sendMessageStream`), instant **Stop** button (`cancelProcess()`), aur `↻ New Chat` reset.
- **On-Device Offline LLM (`LiteRT-LM 0.21.0`):**
  - `gemma-4-E4B-it.litertlm` (~3.3 GB) aur `gemma-4-E4B-it-gpu.litertlm` support, **CPU / GPU** backend toggle ke saath.
  - Setup tab se direct in-app model downloader (`.part` resume safety + progress bar) ya local storage importer.
- **Live Internet Search (`WebSearchPlugin`):**
  - **Trends24 India** (`r.jina.ai/https://trends24.in/india/`) — real-time India X/Twitter hashtags & topics.
  - **Google Trends India RSS** (`trends.google.com/trending/rss?geo=IN`) — live search trends & traffic.
  - **DuckDuckGo HTML Search**, **Google News India RSS**, aur direct **URL Reader** (`r.jina.ai/<url>`).
  - Expandable `📚 N Sources ▾` clickable citation drawer har online reply ke neeche.
- **Local Wiki Sync & Instant Zero-LLM Search (`WikiManager`):**
  - Phone ke kisi bhi Obsidian / Markdown folder (SAF `OpenDocumentTree`) ya GitHub repository (`owner/repo` + optional PAT) ko offline cache mein sync karta hai (`1,200` notes tak, priority folders `family_trees/`, `voter_lists/`, `vaad/`, `App Creator/` pehle).
  - **Instant Exact-Row Search (`📖 Wiki Search (Instant)`):** Person/Gata/Khata/Voter queries par 4B model ke wait ke bina `< 0.2s` mein exact matching lines dikhata hai — Hindi Devanagari matra (`\p{M}`) preservation aur Roman ↔ Devanagari bilingual matching (`Asgar Ali` ↔ `असगर अली`, `Mo Moosa` ↔ `मो० मूसा`) ke saath.
- **Persistent Memory, History & Skills:**
  - **Chat History (`ChatHistoryManager`):** Chats `chat_history.json` mein auto-save aur restart par restore hoti hain (`🕒` History dialog).
  - **Long-Term Memory (`MemoryManager`):** Room SQLite (`hermes_memory.db`) + `memory_notes.md`. Chat mein `/remember <fact>` likh kar ya **Memory** tab se facts save karein.
  - **Custom Skills (`SkillManager`):** `files/skills/*.md` markdown instructions directly **Skills** tab se edit/add karein.
- **In-App Self-Updater (`AppUpdater`):**
  - App launch par GitHub Releases check karta hai aur naya version aane par top banner se direct in-app download & install karta hai (persistent signing keystore ke saath bina uninstall kiye updates).

---

## Installation (APK)

1. [Latest Release](https://github.com/Vrbx84/hermes-hybrid-app/releases/latest) page se `HermesHybrid-v1.0.x-debug.apk` download karein.
2. Phone par APK tap karke install karein (agar prompt aaye toh browser/files ke liye **"Install unknown apps"** allow karein).
3. Future updates ke liye app ke andar **Setup → App Update** ya top update banner se direct update kar sakte hain.

### First-Time Setup Inside App

1. **Offline Model Load Karein:**
   - **Setup** tab kholein → **Offline Model (Gemma 4 E4B LiteRT-LM)** card mein **Download Model in App** tap karein (ya pehle se downloaded `.litertlm` file ko **Phone Storage se Import karein** se select karein).
   - **CPU (Stable)** ya **GPU (Fast)** choose karein (`Ready` green hone ke baad offline mode ready hai).
2. **Wiki Folder / GitHub Sync (Optional):**
   - **Setup → Wiki & GitHub Repo Sync** mein **Connect Phone Wiki Folder** tap karke apna Markdown/Obsidian folder select karein, ya GitHub repo (`owner/repo` + token) sync karein.

---

## Build From Source

### Requirements
- **JDK:** 21
- **Gradle:** 9.3.1 | **AGP:** 9.1.1 | **Kotlin:** 2.2.21
- **Android SDK:** `compileSdk 35`, `minSdk 26`, `targetSdk 35`

### Commands

```bash
git clone https://github.com/Vrbx84/hermes-hybrid-app.git
cd hermes-hybrid-app
./gradlew assembleDebug
```

Generated APK path:
`app/build/outputs/apk/debug/app-debug.apk`

> **Note on CI Builds:** `.github/workflows/build.yml` har `main` push par automatically APK build karke GitHub Release publish karta hai (persistent `DEBUG_KEYSTORE_B64` secret + `apksigner` verification ke saath).

---

## Project Structure

```text
app/src/main/java/com/alam/hermeshybrid/
├── MainActivity.kt                  # Jetpack Compose UI (Chat, Memory, Skills, Setup tabs + History dialog)
├── engine/
│   ├── HybridAgentRouter.kt         # 6-way TurnIntent routing, online/offline/wiki orchestration
│   ├── LocalLlmEngine.kt            # LiteRT-LM 0.21.0 Gemma 4 E4B streaming + Stop support
│   ├── ModelDownloader.kt           # Resumable .litertlm downloader with progress flow
│   ├── AppUpdater.kt                # GitHub Releases self-updater + FileProvider installer
│   └── NetworkMonitor.kt            # Connectivity check
├── memory/
│   ├── MemoryDatabase.kt / Dao / Entity / MemoryManager.kt
│   └── ChatHistoryManager.kt        # Persistent multi-turn JSON chat history
├── plugins/
│   ├── WebSearchPlugin.kt           # Trends24, Google Trends RSS, DuckDuckGo, Google News RSS, Jina Reader
│   └── LocalNotesPlugin.kt          # Offline note search/save
├── skills/
│   └── SkillManager.kt              # Markdown agent skills loader
└── wiki/
    └── WikiManager.kt               # Priority SAF/GitHub Wiki sync + bilingual exact-row search
```

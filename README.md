# Hermes Hybrid App (Android)

Hybrid AI Android app with **Offline Gemma 4 E4B (MediaPipe/LiteRT)** + **Online Web Search** + **Memory (Room + Markdown)** + **Skills (`.md`)** + **Plugins**.

## Features
- **Auto / Online / Offline Routing (`HybridAgentRouter.kt`):**
  - Automatically detects network & trending/heavy queries (`latest`, `news`, `trend`, `today`, etc.).
  - Runs `WebSearchPlugin` when online, and falls back to pure offline `Gemma 4 E4B` when disconnected.
- **Memory (`MemoryManager.kt`):** Saves facts in Room SQLite (`hermes_memory.db`) and `memory_notes.md`. Use `/remember <fact>` in chat.
- **Skills (`SkillManager.kt`):** Reads `.md` skill files from `files/skills/` (comes with `hindi_assistant.md`).
- **Plugins (`PluginRegistry.kt`):** Includes `WebSearchPlugin` (online) and `LocalNotesPlugin` (offline).

## Setup Model
1. Open this folder in Android Studio or build with Gradle.
2. Place your converted **Gemma 4 E4B** `.task` or `.litertlm` file inside the app's `files/models/` directory (`Android/data/com.alam.hermeshybrid/files/models/` or push via ADB).

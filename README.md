From 6553a6f55f147936a699517ae1716cce5841c3c3 Mon Sep 17 00:00:00 2001
From: Feroz <Firoz.fa505@gmail.com>
Date: Fri, 18 Dec 2026 23:19:32 +0300
Subject: [PATCH] README: APK install steps, in-app model download,
 requirements

---
 README.md | 33 +++++++++++++++++++++++++++++++--
 1 file changed, 31 insertions(+), 2 deletions(-)

diff --git a/README.md b/README.md
index 9a0188f..476431b 100644
--- a/README.md
+++ b/README.md
@@ -2,14 +2,43 @@
 
 Hybrid AI Android app with **Offline Gemma 4 E4B (MediaPipe/LiteRT)** + **Online Web Search** + **Memory (Room + Markdown)** + **Skills (`.md`)** + **Plugins**.
 
+## Download & Install (APK)
+
+1. Go to the [Releases page](https://github.com/Vrbx84/hermes-hybrid-app/releases) and download the latest `app-release.apk` (or `app-debug.apk`).
+2. On your Android phone, open the downloaded APK and allow "Install unknown apps" for your browser/file manager when asked.
+3. Install and open **Hermes Hybrid**.
+4. On first launch, open **Setup** inside the app to download the AI model (see below). Internet is needed only for the model download and online search; after that the app works fully offline.
+
+> Requirements: Android 8.0 (API 26) or newer, ~4 GB free storage for the model, 6 GB+ RAM recommended for smooth offline replies.
+
 ## Features
+
 - **Auto / Online / Offline Routing (`HybridAgentRouter.kt`):**
   - Automatically detects network & trending/heavy queries (`latest`, `news`, `trend`, `today`, etc.).
   - Runs `WebSearchPlugin` when online, and falls back to pure offline `Gemma 4 E4B` when disconnected.
 - **Memory (`MemoryManager.kt`):** Saves facts in Room SQLite (`hermes_memory.db`) and `memory_notes.md`. Use `/remember <fact>` in chat.
 - **Skills (`SkillManager.kt`):** Reads `.md` skill files from `files/skills/` (comes with `hindi_assistant.md`).
 - **Plugins (`PluginRegistry.kt`):** Includes `WebSearchPlugin` (online) and `LocalNotesPlugin` (offline).
+- **In-app Model Download (`ModelDownloader.kt`):** Download the Gemma model from inside the app with live progress — no computer or ADB needed.
 
 ## Setup Model
-1. Open this folder in Android Studio or build with Gradle.
-2. Place your converted **Gemma 4 E4B** `.task` or `.litertlm` file inside the app's `files/models/` directory (`Android/data/com.alam.hermeshybrid/files/models/` or push via ADB).
+
+### Option 1: Download inside the app (recommended)
+
+1. Open the app and go to **Setup**.
+2. Paste the direct download URL of a converted **Gemma 4 E4B** `.litertlm` (or `.task`) model file and tap **Download**.
+3. Wait for the progress to finish; the model is saved automatically in the app's `files/models/` folder and selected for offline use.
+
+### Option 2: Copy the model file manually
+
+1. Place your converted **Gemma 4 E4B** `.task` or `.litertlm` file inside the app's `files/models/` directory
+   (`Android/data/com.alam.hermeshybrid/files/models/` or push via ADB), or pick it from storage using the file picker in **Setup**.
+
+## Build from Source
+
+1. Open this folder in Android Studio, or build with Gradle: `./gradlew assembleRelease`
+2. The APK is generated under `app/build/outputs/apk/`.
+
+## Screenshots
+
+<!-- TODO: add app screenshots here, e.g. ![Chat screen](docs/screenshots/chat.png) -->
-- 
2.43.0


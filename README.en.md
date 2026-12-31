# Fu chat

> A crayon-journal style, natively fast 120Hz Android AI chat client built with Jetpack Compose.

**[中文](README.md) | English**

[Download the public APK](https://app.287471.xyz/#versions) · [GitHub v1.8.4-public](https://github.com/yang59741-commits/SimpleChat-Releases/releases/tag/v1.8.4-public)
[![License](https://img.shields.io/badge/license-MIT-green)](LICENSE)

## Introduction

**Fu chat** is a native Android AI chat client designed for long-form creative writing, everyday companionship, and deep thinking. Crafted with a warm crayon-journal visual aesthetic, it connects directly to any OpenAI- or Anthropic-compatible endpoint (BYOK) with zero bundled keys, no accounts, and no cloud sync. The app stores chat history and credentials on your device. Online features send the content they need, such as text and reference images, directly to the services you configure.

Good for:

- Long-form writing, world building, role-play, and everyday conversation
- Multi-turn long sessions that benefit from context budgets, compaction, cross-chat search, and long-term memory
- Users who want to personalize their assistant's look, stickers, weekly zine, and daily check-ins with their own models
- Self-hosted or third-party OpenAI / Anthropic compatible APIs (BYOK)

## Contents

- [Introduction](#introduction)
- [Features](#features)
- [Not included](#not-included)
- [Getting started](#getting-started)
- [Usage](#usage)
- [Configuration](#configuration)
- [Development](#development)
- [Tech stack](#tech-stack)
- [Project layout](#project-layout)
- [Privacy & security](#privacy--security)
- [Contributing](#contributing)
- [License](#license)

## Features

- **Crayon journal and high-refresh displays.** Light and dark themes feature hand-drawn borders and paper grain. Markdown layout for long replies adapts to the current screen refresh rate, including 60 Hz and 120 Hz.
- **Adventure Shelf.** In an immersive chat, tap the assistant’s avatar at the top and choose **Adventure**. Pick a story, write or import a script, or generate one from a single idea. Return to the shelf to save your place. Revisit a choice in the story tree to explore another ending. When the story ends, you can save it as a fictional memory.
- **Switch characters in one step.** Preview a local image in More → Character Studio and apply it to the avatar, splash, drawer and built-in stickers. Restore individual images at any time. Your custom stickers stay in the library.
- **Try a character first.** Choose a reference in Character Studio, then select **Draw one sample** to preview the day avatar. Discard it, keep it on its own, or draw 13 more images to replace both avatars, the splash images and sidebar portraits together. Stickers are excluded. When a per-image rate is available, the preview shows estimates for the full set and the remaining images.
- **Create a sticker in chat.** Try telling a tool-capable model “I wish I had a sticker of you waving.” The bar above the message box shows the name, reference count and cost information. Use **Pose & style** to adjust this sticker. Selecting **Draw one** sends the pose image directly to your image provider. Choose **Not now** or send another message to skip the offer. The result appears in the original reply and in Custom. Long-press a custom sticker to save it to your gallery or move it to a group.
- **Sticker templates.** Save a character image, a style image and a style description separately in Character Studio → Sticker templates. Templates apply only to new stickers. The original style remains available as the default.
- **Weekly Zine & Badge Customization**: Automatically or manually binds each week's chat topics, new memories, daily check-in stamps, and voice highlights into a time-capsule zine with 2x long-poster export and one-tap privacy redaction. Ships with illustrated journal badges and built-in stamp style prompts in Zine settings so you can upload or generate custom seasonal and full-week attendance badges with your own image model.
- **Daily goals.** Choose Anytime to check in as soon as you finish. Reminders stop once you check in. Scheduled lets you choose a start time and a grace period of 1–12 hours. Each day ends at 03:00 local time, even if the grace period would run longer. Skipping setup keeps the 09:00 start with reminders off. Existing plans stay scheduled until you switch modes in Daily goal.
- **Multi-Provider BYOK (Zero Bundled Keys)**: Save and switch freely among multiple OpenAI-compatible endpoints plus DeepSeek and OpenCode Go presets; the official DeepSeek endpoint also supports the **Anthropic-compatible extended channel** (smart web search, link reading, and inline `[ⁿ]` citations). Balance monitoring and the local Token Ledger use only user-provided read-only credentials or pure on-device accounting.
- **MCP Tool Support**: Connect custom Streamable HTTP Model Context Protocol (MCP) servers and call external tools directly inside chat.
- **Cross-chat memory.** The **Recent chat directory** lists titles, dates and available summaries for up to 8 recent or relevant chats. During casual conversation in regular or immersive mode, the assistant can pick a chat on another topic and read it before deciding whether to bring it up. With long-term memory on, it can also draw on preferences and plans shared with the same character. Later corrections, rescheduling and cancellations take priority. History searches remain available with the directory off.
- **Visual Vault & Red-Crayon Circle Editing**: Conversational and standalone image generation, multi-reference citations, character & style vault cards, red-crayon circle-to-edit markup directly on images, and one-tap sticker minting with white journal borders.
- **Offline Speech-to-Text & Realtime Voice**: On-demand offline SenseVoice transcription via ONNX Runtime (with optional tone cues), system TTS read-aloud with voice preview, and user-configured realtime voice calls with camera/gallery vision bridging.
- **Live Streaming, Native Math & Offline Mermaid**: Token-by-token SSE Markdown streaming, collapsible thinking timer, in-place continue generating, native Compose LaTeX math (`$…$` / `$$…$$` / `\[…\]`), and offline Mermaid diagrams with fullscreen zoom.
- **Branches and context summaries.** Regenerate a reply without losing the original branch or fork a conversation from a message. Long chats are summarized in sections at complete turn boundaries. The original messages stay on your device. Tap the ring to the left of the sticker button in the composer to see the overview. Once there are at least two sections, select **View summaries** to browse them.
- **Full Backup & Reconciled Import**: JSON backup and full ZIP archive export (including attachments, per-chat Markdown, long-term memory, check-ins, zines, visual vault, and custom stickers); imports Fu chat / SimpleChat backups, Chatbox backups, and DeepSeek official exports (`deepseek_data-*.zip`) with item-by-item reconciliation.
- **Bilingual UI & Verified In-App Updates**. The UI, prompts, and export templates support Simplified Chinese and English. From 1.8.0, the updater checks signed public releases through the website, CNB, and GitHub.

## Not included

- Any bundled API keys, proxy backends, or user accounts.
- Client-side rewriting of prompts or replies. Requests go straight to your configured endpoints.
- Cloud sync, telemetry, or analytics.
- Heavy framework dependencies such as Navigation, Hilt, Koin, Retrofit, Markwon, or material-icons-extended.

## Getting started

### Requirements

- JDK 17 (Android Studio's bundled JBR 21 works)
- Android SDK platform 37, build-tools 37.0.0
- Gradle is downloaded automatically by the wrapper

### Build

```bash
git clone --branch codex/source --single-branch https://github.com/yang59741-commits/SimpleChat-Releases.git
cd SimpleChat-Releases
sh gradlew :app:assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`.

On Windows, point at a JDK explicitly:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug
```

## Usage

1. Install and launch **Fu chat**.
2. Open **Settings → API**, choose or add a provider, enter your own API key, and tap **Test connection**.
3. Return to chat. To use a local picture, open More → Character Studio. For AI drawing, configure an image service in Multimodal and extension services → Image generation first.

## Configuration

### API (BYOK)

| Item | Description | Default | Required |
|---|---|---|---|
| Provider | DeepSeek / OpenCode Go / any OpenAI- or Anthropic-compatible endpoint | DeepSeek | yes |
| Base URL | Endpoint base URL | per provider | yes |
| Model | Chat model (supports model list fetching & manual capability overrides) | `deepseek-flash` | yes |
| API Key | Server key, stored encrypted locally via Android Keystore | empty | yes |

### Helper model

Chat and helper tasks default to DeepSeek Flash at `https://api.deepseek.com`. Choose another saved connection under **Settings → Models & services → Helper model**. This controls titles, search summaries, context compaction, memory processing, speech summaries, settings help and journal writing. Switching the chat model does not route those tasks to another provider. Dedicated compaction and journal models take precedence.

If the helper connection is unavailable, tasks run locally where possible or pause. Image generation, vision, voice and embeddings have separate settings. Paid backup cover generation requires an explicit opt-in.

### Multimodal and extension services

Choose a provider for image generation, vision, embeddings or compatible read-aloud. Saved connections supply the address only. Enter a key for that provider and select **Fetch models** to search the catalog. You can also enter a model ID manually. Recommendations compare prices in the same currency and unit when available. Lightweight labels do not indicate actual prices. Save the configuration to apply your choices.

Studio, chat images and landscape journal covers use the general image service. Custom stickers and daily rewards use it by default. To choose another provider, select the use under **Image generation**, turn on **Use a separate provider and model**, enter its key, pick a model and save. Switching it off restores the general service and keeps your separate settings. Portrait magazine covers have their own provider and key settings below Image generation.

### Upgrading to 1.8.4-public

[Release notes in Chinese](release-notes/1.8.4-public.md) · Version code 15

Install over 1.8.3-public on the same device to keep your chats, memories, custom stickers and saved keys. Image generation keeps its endpoint, model, both keys and preferred account. Custom stickers and daily rewards use these settings by default. Magazine cover settings stay the same.

We recommend exporting a full ZIP backup from Settings → Data management first. Keep the old app installed and its data intact. You will need to enter your keys again on a new device.

- The introduction now takes seven steps. Search 54 chapters in **More → Tour center** or pick a gesture to practice.
- Alie has 19 new reactions, bringing the built-in collection to 44. Short phrases and emoji also suggest custom stickers. Drawing uses references that fit the chosen model. The app can remove plain black or white backgrounds on-device.
- With the recent chat directory on, the model can choose a conversation and read it directly. In both regular and immersive chats, it can pick up on earlier plans even if you use different words.

### Upgrading to 1.8.3-public

[Release notes in Chinese](release-notes/1.8.3-public.md) · Version code 14

Install over the stable public edition to keep your chats, memories and settings. We recommend choosing **Export full backup (ZIP)** in Settings → Data management first. Alpha and Beta data stay separate.

- Chat and Image Studio now put text above the tools. Tap the paw bookmark to resume reading. When space is tight, a smaller paw appears at the top left of the composer. In Image Studio, scroll sideways through the aspect ratio, vault cards and previous image. The estimated cost stays next to Send.
- Tap the illustration beside the plus button to choose Off, Low, Medium, High or Max. Every level except Off requests reasoning. Support varies by provider. In an existing chat, tap the lock beside a model to pin that provider and model to this chat only. Tap again to unlock.
- Regular chats now allow web searches as needed by default. Your saved choice still applies. Searches may cost extra. To turn them off, go to **Settings → API → Smart search**.
- Add your preferred name or interests under **More → Personal → About me**. The app shares this description with the models you use for chat, calls and memory suggestions. You won’t be asked to save the same details again. Leave it blank to keep the previous behavior, or clear the text and save to remove your description.

### Upgrading to 1.8.2-public

[Release notes in Chinese](release-notes/1.8.2-public.md) · Version code 13

Install the update over the existing stable public edition without uninstalling it. We recommend choosing **Export full backup (ZIP)** in Settings → Data management first. Alpha, Beta and the stable public edition store data separately. Installing the stable app does not automatically import test data.

- Existing chats, memories and summaries are preserved. Older conversations remain searchable. Messages without character information stay unassigned. Linking eligible new interactions to a character requires memory writes and automatic extraction to be enabled.
- Compacting a long chat can take several model requests. Saving a manually edited overview replaces the section summaries and keeps the original messages.
- This update also improves light theme contrast and touch targets, restores the keyboard after sticker adjustments if it was open, and limits how much data the app reads when importing backups and scripts.

### Upgrading to 1.8.1-public

Install over your existing public edition. Enable immersive roleplay in the assistant profile to start with the next reply. It stays on for that chat, so start a new chat to return to regular mode. You can also snooze note reminders for 30 minutes and create groups with the plus button at the end of the sticker tabs.

### Upgrading to 1.8.0-public

If your current public version cannot reach GitHub, download the APK from the [official site](https://app.287471.xyz/#versions) and install it over the existing app. After upgrading, you can check for updates through domestic mirrors, read verified release notes and resume interrupted downloads.

### Upgrading to 1.7.0-public

- Install over 1.6.1-public to keep your settings and data. Existing daily goals stay in Scheduled mode. You can switch to Anytime in Daily goal.
- Scheduled check-ins allow a grace period of 1–12 hours and close no later than 03:00 local time the next day. With reminders and reward images both enabled, the app can start preparing the new day’s image in the background from 03:00, subject to Android scheduling and network availability.
- Daily journal entries and weekly zine excerpts now show stickers in place of raw name tags. Long-press a custom sticker to move it to a group or save it to your gallery.
- In Character Studio, apply a local image for free or draw one sample avatar before deciding whether to draw the remaining 13 images. Before you confirm, you can see how many images will be drawn, how many custom images they’ll replace and the estimated total when a unit price is available.
- Save multiple sticker templates with separate character and style references. In chat, adjust the pose and composition for a single sticker before you confirm.
- Choose providers, fetch models and browse recommendations separately for image generation, vision, embeddings and compatible read-aloud. Fetching the catalog does not run a model. Configure the weekly zine’s magazine cover provider and key separately under Image generation.

### Upgrading to 1.6.1-public

- With Smart search on, ask a question like “What’s in the news today?” The model can use web search based on the question and context, without a special command. Tap the search activity in Chat to inspect sources.
- DeepSeek chat now follows the same provider order as **Test automatic search**. It tries your preferred service (Tavily or Bocha), then the other. Only if neither has a usable key does it try the official DeepSeek search API, which may incur separate charges. Turning Smart search off disables automatic web searches.
- Install over 1.6.0-public to keep your settings and data.

### Upgrading to 1.6.0-public

- Install over 1.5.0-public to keep your data. We recommend exporting a backup from Settings first.
- Image Studio has a smaller action bar. Tap an older image’s prompt to reveal its actions, swipe between versions, or press and hold to compare. Leaving an image-only thread returns you to Chat and preserves your draft. **Add to chat** places the image in the composer.
- With Smart search on, a short request such as “Search the web for Beijing weather” runs a search before the model replies. Turning Smart search off disables automatic searches. Thinking has a separate switch.
- The app tries your preferred search service (Tavily or Bocha), then the other one. Only when neither has a usable key does it try a saved official DeepSeek connection. Searches may incur separate charges. Use **Test automatic search** to check which service responded and how many results it returned.
- Model discovery, connection checks, and key tests show progress and results next to the controls. A successful list request confirms access to the catalog. Access to individual models can vary.

### Upgrading to 1.5.0-public

- Install over 1.4.0-public without uninstalling it. We recommend exporting a backup in Settings first.
- When you reopen a long conversation, tap the paw bookmark above the composer to resume reading. On smaller screens the action moves into the composer. Start new conversations from the top bar in Chat or Image Studio.
- Tap the search leaf on the memory map. Switching to the list keeps your search terms. The timeline and archive now sit along a tree trunk. Updated outlines make selected controls and focused fields easier to see.
- The daily reward switch now sits in the settings header. To redraw, open the check-in page, choose **More options → Regenerate reward picture**, and review the date and possible charges before confirming. The original is replaced only after generation succeeds. Copies in your gallery stay intact. Rewards still require at least one character or style reference image.
- For contributors, conversation switching, reply generation, and reading position now have separate implementations under `ui/chat`. The settings catalog, chat repository, and memory store are also organized by responsibility.

### Upgrading to 1.4.0-public

- Upload custom images locally in Character Studio or the weekly badge editor. AI drawing requires a reference and an image service. The app asks before sending the prompt and reference. Batches make one request per image.
- Set a time, reminders and chat integration for your daily goal. Reward images require at least one character or style reference. Weekly covers can use drawing references from Check-in Rewards or Character Studio.
- Browse memory by category, history or archive. Original texts from old compressed groups are retained as individual entries. New compression keeps only summaries and keywords and cannot be undone. Export a backup first if you need the original text.
- Preview an issue by flipping through its pages. Issues become final 24 hours after first binding. Weeks without voice sessions can show costs or activity and completed notes.
- Tap a music note to resume speech. Photos and documents share an attachment shelf. Direct file uploads on supported providers accept PDFs only. Existing audio and video remain available locally and in backups. JSON exports stream one conversation at a time.

### Building releases

Maintainers can follow the [public release guide](scripts/RELEASE.md). Release signing reads the local `keystore.properties` file, which must stay out of version control.

```properties
storeFile=keystore/xxx.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without that file, Gradle uses the local debug signing key. For an in-place update, run `gradlew :app:signingReport` and check the release certificate against GitHub release `v1.4.0-public`. Its SHA-256 fingerprint is `3be8a7df0b949cb258de2c2fe4021ee093e5bf5ebfef13f5a54aff2ac3e2df11`. Keep `com.simplechat.app.publicedition`, increment the version code and verify the resulting APK with `apksigner verify --print-certs`.

## Development

```bash
sh gradlew :app:testDebugUnitTest    # unit tests
sh gradlew :app:assembleDebug        # debug build, package suffix .debug
sh gradlew :app:assembleRelease      # release build (com.simplechat.app.publicedition)
```

Unit tests cover pure logic, protocol parsing, update verification, backup/import, and state machines with no emulator required.

The Debug package, `com.simplechat.app.publicedition.debug`, stores its data separately from the stable public edition.

## Tech stack

| Item | Version |
|---|---|
| Gradle | 9.7.1 |
| AGP | 9.4.1 (Kotlin built in) |
| Kotlin | 2.4.10 |
| KSP | 2.3.12 |
| Compose BOM | 2026.09.00 |
| compileSdk / targetSdk | 37 |
| minSdk | 26 (Android 8.0) |
| JVM | 17 |
| Room | 2.8.5 |
| OkHttp | 5.5.0 |
| kotlinx.serialization | 1.11.0 |
| DataStore | 1.2.1 |
| ONNX Runtime Android | 1.22.0 |

Full dependency list: [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Project layout

```text
app/src/main/java/com/simplechat/app/
├─ adventure/     adventure scripts, bookshelf, branches and endings
├─ balance/       balance monitoring, quota trend analysis, and local token ledger
├─ data/          repository layer: conversations, backup/import, attachments, Keystore crypto, token estimation
│  ├─ archive/    ZIP archive and Markdown bundling
│  └─ import/     Chatbox / DeepSeek archive parsers, docx / PDF extractors
├─ db/            Room entities, DAOs, explicit migrations, FTS4 search index, message-tree pure functions
├─ embedding/     optional semantic vector index and hybrid search
├─ mcp/           Streamable HTTP MCP client and server registry
├─ media/         image chats, visual vault, red-crayon circle markup, realtime voice, offline SenseVoice ASR
├─ medication/    general daily check-ins, reminder scheduling, retention, and daily reward cards
├─ memory/        long-term memory store, extraction, and proactive check-in reminders
├─ net/           OpenAI / Anthropic dual-channel transport, SSE parser, web search, model catalog
├─ system/        background keep-alive, Live Updates notifications, external share / text-selection intake
├─ update/        verified GitHub `-public` release checker and installer
├─ zine/          Weekly Zine, seasonal badges, badge customization studio, and 2x poster export
└─ ui/
   ├─ adventure/  Adventure Shelf, script editor, story tree and endings
   ├─ chat/       chat screen, message list, input bar, character stickers, streaming timeline
   ├─ history/    history drawer and fullscreen hybrid search
   ├─ settings/   settings screens (API, models & keys, balance, data management, about)
   ├─ markdown/   Markdown, native LaTeX math, incremental syntax highlighting, offline Mermaid diagrams
   ├─ common/     crayon-journal design tokens/widgets, Character Studio, and opening splash animation
   └─ theme/      colors, typography, and shapes
```

## Privacy & security

- **Zero bundled secrets**: Neither the repository nor release APKs contain any API keys, tokens, cookies, or personal defaults.
- **Hardware-backed local encryption**: All API keys, search keys, and balance query tokens are stored as AES-256-GCM ciphertext in Android Keystore (isolated per UID) and are never exported into chat backups.
- **Direct connections**: Network traffic goes straight from your device to the endpoints you configure, with no relay servers or telemetry.
- **Verified updates**. The installed APK certificate authenticates the release notes and version metadata. Downloads resume across CNB, the download proxy, and GitHub. The updater checks the filename, sources, size, SHA-256, package name, version, and APK signing identity.
- **Explicit migrations**: Room database upgrades always use explicit `Migration` paths rather than `fallbackToDestructiveMigration`.

## Contributing

Issues and pull requests are welcome. Keep changes focused, run `sh gradlew :app:testDebugUnitTest` before submitting, and never commit personal credentials or private data.

## License

This project builds on [Pokanshuu/Simple-Chat](https://github.com/Pokanshuu/Simple-Chat) under the [MIT license](LICENSE).

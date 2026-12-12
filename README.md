<p align="center">
  <img src="docs/images/banner.jpg" alt="Koda Dev Banner" width="100%" />
</p>

<p align="center">
  <img src="docs/images/app_icon.jpg" alt="Koda Dev Icon" width="84" height="84" style="border-radius: 20%;" />
</p>

<h1 align="center">Koda Dev</h1>

<p align="center">
  <b>Android-Native Self-Hosting AI Coding Agent & Full Linux Development Environment</b>
</p>

<p align="center">
  <a href="https://github.com/Sumit4codes/code_agent/releases/latest"><img src="https://img.shields.io/github/v/release/Sumit4codes/code_agent?color=00F0FF&label=Release&logo=github&style=flat-square" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg?style=flat-square" alt="License" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?logo=android&logoColor=white&style=flat-square" alt="Android Support" />
  <img src="https://img.shields.io/badge/PRoot-Ubuntu%2024.04%20Noble-E95420?logo=ubuntu&logoColor=white&style=flat-square" alt="Ubuntu in PRoot" />
  <img src="https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=kotlin&logoColor=white&style=flat-square" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Theme-Material%203%20Expressive%20%26%20Obsidian-161B22?style=flat-square" alt="Material 3 Expressive & Obsidian" />
</p>

<p align="center">
  <a href="https://github.com/Sumit4codes/code_agent/releases/latest"><b>Download APK (v1.2.0)</b></a> •
  <a href="#-screenshots--ui-tour">Screenshots</a> •
  <a href="#-key-features">Key Features</a> •
  <a href="#-on-device-self-hosting-milestone">Self-Hosting</a> •
  <a href="#-architecture">Architecture</a> •
  <a href="#-build--run">Build & Run</a>
</p>

---

## 📱 Screenshots & UI Tour

<table align="center" width="100%">
  <tr>
    <td width="25%" align="center" valign="top">
      <b>Projects</b><br>
      <sub>Recent project directories & one-tap workspace open</sub><br><br>
      <img src="docs/images/screenshot_projects.png" alt="Projects List" width="100%" />
    </td>
    <td width="25%" align="center" valign="top">
      <b>Agent Chat Ready</b><br>
      <sub>Material 3 Expressive floating capsule, model selector, & prompt starters</sub><br><br>
      <img src="docs/images/screenshot_chat_ready.png" alt="Agent Chat Ready" width="100%" />
    </td>
    <td width="25%" align="center" valign="top">
      <b>Autonomous Agent</b><br>
      <sub>Multi-turn execution, streaming deltas, & context usage gauge</sub><br><br>
      <img src="docs/images/screenshot_chat_execution.png" alt="Autonomous AI Chat Execution" width="100%" />
    </td>
    <td width="25%" align="center" valign="top">
      <b>Workspace Terminal</b><br>
      <sub>Integrated slide-up Linux terminal sheet over active workspace</sub><br><br>
      <img src="docs/images/screenshot_terminal_sheet.png" alt="Workspace Terminal Sheet" width="100%" />
    </td>
  </tr>
  <tr>
    <td width="33%" align="center" valign="top">
      <b>On-Device Self-Build</b><br>
      <sub>Full-screen Ubuntu 24.04 PRoot terminal running the on-device build tool</sub><br><br>
      <img src="docs/images/screenshot_terminal_build.png" alt="Ubuntu Terminal On-Device Build" width="100%" />
    </td>
    <td width="33%" align="center" valign="top">
      <b>Code Editor</b><br>
      <sub>Syntax-highlighted editing with tabs & accessory key bar</sub><br><br>
      <img src="docs/images/screenshot_editor.png" alt="Code Editor" width="100%" />
    </td>
    <td width="33%" align="center" valign="top">
      <b>Settings & Providers</b><br>
      <sub>Multi-provider routing, Agent Skills, & cloud sync preferences</sub><br><br>
      <img src="docs/images/screenshot_settings.png" alt="Settings & AI Providers Hub" width="100%" />
    </td>
  </tr>
</table>

---

## ⚡ The On-Device Self-Hosting Milestone

**Koda Dev is a self-hosting development platform.** It doesn't just run on Android—**it builds itself on Android**:

```
 ┌────────────────────────────────────────────────────────────────────────┐
 │                      On-Device Compilation Flow                        │
 │                                                                        │
 │  Android Phone (ARM64) ──> Ubuntu 24.04 PRoot ──> OpenJDK 21          │
 │                                                         │              │
 │  app-debug.apk (35MB) <── D8/R8 <── kotlinc <── Bundled ARM64 AAPT2   │
 └────────────────────────────────────────────────────────────────────────┘
```

1. **Native ARM64 AAPT2 Integration**: Android Gradle Plugin (AGP) normally downloads x86_64 AAPT2 binaries from Google Maven, resulting in `Exec format error` on ARM64 hardware. Koda Dev bundles a native ARM64 AAPT2 binary (Platform Tools 37.0.0) and dynamically overrides AGP via `System.setProperty("android.aapt2FromMavenOverride", ...)`.
2. **On-Device Proof**: On a physical Realme 8i (ARM64-v8a, 4GB RAM), Koda Dev pulled its own git commits, compiled its resources, ran its Gradle tasks, and built its own signed 35MB production APK directly on-device.

---

## 🚀 Key Features

### 🤖 Autonomous Coding Agent
- **Unbounded Multi-Turn Execution**: The agent autonomously loops through tool calls—reading files, searching code, proposing edits, and running commands—without artificial iteration caps.
- **Background Task Manager (`manage_task`)**: Agent manages long-running commands (dev servers, test runners, builds) in the background with `list`, `status`, `kill`, and `send_input` controls, protected by a reactive stall watchdog and a 5-task concurrency ceiling.
- **Safety-Bounded File Reading**: 800-line pagination limit, 45 KB output limit, and 10 MB pre-read file-size cap prevent LLM context blowups and excessive memory use while giving the agent explicit next-page guidance.
- **Diff Review System**: Agent file edits are applied to the workspace immediately so builds/tests can run; each change is recorded and shown as a colored diff that users can approve or roll back. Shell commands can also mutate files outside this review tracking.

### 🧩 Agent Skills System
- **Installable Skills**: Discover and install agent skills (`SKILL.md` bundles) from a curated catalog or directly from GitHub repositories, with staged, validated installation before activation.
- **Project & Global Scopes**: Skills live per-workspace (`.agents/skills/`) or globally, are listed in the Skill Manager dialog (Installed / Discover & Install), and selected skills are injected into the agent prompt.
- **`read_skill` Tool**: The agent loads skill instructions on demand via the `read_skill` tool across both scopes, keeping reusable workflows (build, review, design, security) out of the base prompt until needed.
- **Supply-Chain Hardening**: Explicit git refs are rejected during discovery, relative paths are traversal-validated, downloaded file contents are validated, and frontmatter parsing is hardened against untrusted YAML.

### 🐧 Real Linux Terminal (Ubuntu 24.04 PRoot)
- **Standard glibc Linux Userland**: Runs Ubuntu 24.04 LTS (Noble) inside PRoot without root access or Android API 29+ `W^X` SELinux restrictions.
- **Real Package Manager (`apt`)**: Install real compilers and tools: `build-essential`, `gcc`, `g++`, `make`, `python3`, `openjdk-21-jdk`, `nodejs`, `rustc`, `vim`, `git`.
- **Termux Terminal Engine**: VT100 / ANSI terminal emulator with 24-bit truecolor, alternate screen buffers (`vim`, `nano`, TUIs), dynamic font scaling (9–28 sp), pinch-to-zoom, and multi-session tabs.
- **Mobile Programmer Keyboard**: Accessory bar with dedicated `ESC`, `TAB`, `CTRL`, `CTRL-C`, arrow keys (`↑`, `↓`, `←`, `→`), and quick bash tokens.

### 🌐 Antiroute Tunnel & Web Intelligence
- **Antiroute Tunnel Provider**: Built-in 1-tap CameraX QR code scanner to instantly connect to local/remote Antiroute LLM tunnels without typing keys or URLs.
- **Multi-Provider & Live Model Discovery**: OpenAI-compatible providers, Anthropic Messages API (`/v1/messages`), OpenRouter, DeepSeek, Ollama, Antiroute, and custom proxies support streaming tool calls and dynamic `/models` queries.
- **Agent Web Intelligence**: Jsoup-powered `web_search` and `fetch_web_page` tools allow the agent to look up real-time documentation and debugging solutions.

### 💎 Material 3 Expressive Design System & Typography
- **Material 3 Expressive Foundation**: `MaterialExpressiveTheme` (Compose BOM 2026.12.00 / Material 3 1.5.0) with `MotionScheme.expressive()` spring physics, the standardized `KodaShapes` scale, and full tonal color tokens (`surfaceContainer*` hierarchy, `surfaceDim`/`surfaceBright`) in both the dark Obsidian and light schemes.
- **Stock Tonal Floating Chrome**: Floating TopAppBar, unified input capsule with circular context usage gauge, and bottom navigation dock are plain official Material 3 `Surface`s — solid tonal containers with hairline outlines and elevation shadow. There is deliberately **no backdrop blur or custom shader**: the previous Liquid Glass AGSL refraction system was removed (see DECISIONS D26–D27).
- **Cutout-Safe Bars**: All floating top bars pad with `WindowInsets.safeDrawing`, so they clear display cutouts (notch/punch-hole) on any device and adapt automatically — status-bar height on notch-less devices, cutout height in immersive mode on notched ones.
- **Obsidian Dark Palette & Physics**: Dark-first theme (`KodaDevTheme(darkTheme = true)`), high-contrast obsidian surfaces (`#0D1117` background, `#161B22` surface), expressive press feedback driven by `motionScheme`, and synchronized top-level tab transitions. Chat scroll edges use background gradient scrims so text fades under the floating bars instead of hard-clipping.
- **JetBrains Mono Typography**: First-class monospace developer typography across all editor, terminal, chat, and status surfaces.

### 🔐 Zero-Knowledge Cloud Sync ($0 Infrastructure)
- **End-to-End Encryption**: Synchronize API keys, provider configurations, and settings cross-device via hidden GitHub Gists.
- **Client-Side AES-256-GCM + PBKDF2**: Encrypted using passphrases derived with 100,000 iterations—no third-party servers or subscriptions.
- **1-Tap GitHub Browser OAuth**: Seamless authentication via OAuth Device Authorization Flow in your default web browser.

---

## 🏗️ Architecture

```
┌──────────────────────────────────────────────────────────────────┐
│                             app                                  │
│         MainActivity · AppNavHost · AppModule (DI)               │
├────────────┬────────────┬────────────┬────────────┬──────────────┤
│  feature/  │  feature/  │  feature/  │  feature/  │  feature/    │
│  projects  │   chat     │   editor   │  terminal  │  settings    │
├────────────┴────────────┴────────────┴────────────┴──────────────┤
│ core/agent      core/terminal     core/ai         core/files       │
│ AgentOrch.      TermuxSession     AiProvider      File FS          │
│ ToolExec.       PosixExecutor     SSE/Fetch       PathSafe / Diff  │
│ TaskManager     PRoot Userland    ModelFetch                       │
├───────────────────────────────────────┬──────────────────────────┤
│              core/data                │         core/ui          │
│   Room DB · EncryptedKeyStore         │    Theme · MarkdownView  │
│   CloudSyncManager · VaultCrypto      │    Obsidian · JBMono     │
│   GitHubGistSyncClient · SyncAccount  │                          │
├───────────────────────────────────────┴──────────────────────────┤
│                           core/model                             │
│              Project · Session · Message · Tools                 │
└──────────────────────────────────────────────────────────────────┘
```

### Module Breakdown

| Module | Responsibility |
|---|---|
| `app` | Navigation (`AppNavHost` with warm top-level tabs & synchronized tonal nav bar), Hilt entry point, `DynamicAiProvider` bindings |
| `feature/projects` | Directory browser, deduplicated recent workspaces (`ProjectsViewModel`), quick launch to Editor or Chat |
| `feature/chat` | AI chat interface with streaming text deltas, tool-call cards, background task pills, diff review banners, and quick Editor switch |
| `feature/editor` | Responsive split view / full-screen code editor, dark tonal file explorer & search capsule, breadcrumbs, diff review, terminal & AI chat shortcuts |
| `feature/terminal` | Dedicated Linux terminal screen, Termux `TerminalView` canvas, soft keyboard toggle, compact accessory bar |
| `feature/settings` | Multi-provider manager (OpenAI, Anthropic, Gemini, Antiroute QR scanner), live dynamic model discovery, simplified preferences, repo info dialog, Zero-Knowledge E2EE cloud sync |
| `core/model` | Domain entities (`Project`, `Session`, `Message`, `PendingChange`, `ToolSpec`, `PopularProviders`) |
| `core/ai` | `AiProvider` interface, `OpenAiCompatibleProvider` & `AnthropicAiProvider` (`/v1/messages`) SSE streaming, dynamic `ModelFetcher`, `ModelCatalogResolver` |
| `core/agent` | Unbounded `AgentOrchestrator` loop, `TaskManager` (background concurrency & stall watchdog), `ToolExecutor`, `ToolRegistry`, `EditResolver` |
| `core/terminal` | `TermuxSessionManager` (PTY & Termux bridge), `UbuntuBootstrapManager` & `AlpineBootstrapManager` (PRoot), `PosixTerminalExecutor` |
| `core/files` | Direct file filesystem (`FileProjectFileSystem`), path safety guards, diff engine |
| `core/data` | Room database, `VaultCrypto` (AES-256-GCM + PBKDF2), `CloudSyncManager`, `GitHubGistSyncClient`, `SyncAccountStorage`, skills (`GitHubSkillInstaller`, `WorkspaceSkillDiscovery`, `CuratedSkillsCatalog`, frontmatter parser) |
| `core/ui` | Koda Obsidian Material 3 Expressive theme (`MaterialExpressiveTheme`, `KodaShapes`), stock tonal `FloatingSurface`, JetBrains Mono monospace styling, Markdown rendering composable |

---

## 🛠️ Build & Run

### Prerequisites

| Tool | Version | Install Guide |
|---|---|---|
| **JDK** | 21 (Temurin) | `sdk install java 21.0.12-tem` |
| **Android SDK** | `platforms;android-37.2` | Android Studio SDK Manager, or `sdkmanager "platforms;android-37.2"` (modules use `compileSdk = 37` + `compileSdkMinor = 2` — Compose BOM 2026.12.00 requires compileSdk ≥ 37.1) |
| **Gradle** | 9.7+ | `./gradlew` wrapper bundled |

### Build Options

```bash
# Using build helper script:
./build.sh                  # Build debug APK
./build.sh --release        # Build release APK (35 MB)
./build.sh --bundle         # Build Android App Bundle (AAB)
./build.sh --clean          # Clean and rebuild

# Or directly via gradlew:
export JAVA_HOME=~/.local/opt/jdk-21
./gradlew assembleRelease
```

Release APK output: `app/build/outputs/apk/release/app-release-unsigned.apk` (or signed `koda-dev-v1.2.0.apk`).

### Run Unit Tests

```bash
# Run the unit test suites across the core and feature modules:
./test.sh

# Run specific module or test class:
./test.sh -m core:agent
./test.sh -c ToolExecutorTest --report
```

### On-Device Self-Build (Android Smartphone)

Koda Dev can build itself inside its own Ubuntu terminal on an ARM64 Android device:

```bash
# Inside Koda Dev Ubuntu terminal:
./build.sh --release
```

*Bundled ARM64 AAPT2 and Gradle memory configurations (`-Xmx1536m`) are automatically configured.*

### Install on Device

```bash
# Install directly via ADB:
./install.sh --adb --launch

# Or start a local Wi-Fi server with a terminal QR code to scan with your phone camera:
./install.sh --qr
```

---

## 📋 Milestones & Roadmap

- [x] **v1.0.0 Core Scaffold & Multi-Module Architecture**
- [x] **v1.1.0 Full IDE Code Editor & Apple Liquid Glass Design System**
- [x] **v1.1.1 Anthropic Native Provider, UI Polish & Workspace Hardening**
- [x] **Full Device Storage Access (`MANAGE_EXTERNAL_STORAGE`)**
- [x] **Autonomous Tool-Calling Agent Loop (Unbounded with Safety Pagination)**
- [x] **Terminal Engine & Ubuntu 24.04 LTS (Noble) PRoot Userland**
- [x] **ARM64 AAPT2 Integration & On-Device Self-Hosting**
- [x] **Autonomous Background Task Engine (`manage_task`) & Stall Watchdog**
- [x] **Antiroute Tunnel Provider & CameraX QR Code Scanner**
- [x] **Agent Web Intelligence (Jsoup Search & Web Scraping)**
- [x] **Zero-Knowledge E2EE Cloud Sync via Secret GitHub Gists**
- [x] **Liquid Glass Design System & JetBrains Mono Typography** (superseded by Material 3 Expressive, see below)
- [x] **Skill Installation System (GitHub installer, curated catalog & `read_skill` tool)**
- [x] **Material 3 Expressive Design System (stock tonal floating bars, supersedes Liquid Glass) & Cutout-Safe Layout**
- [ ] **Integrated Dev Server & In-App Web Preview**
- [ ] **Visual Git Studio & 3-Way Merge Conflict Resolver**
- [ ] **Adaptive Multi-Pane IDE for Foldables, Tablets & Samsung DeX**
- [ ] **Language Server Protocol (LSP) Engine in PRoot**

---

## 📄 License

This project is licensed under the [GNU General Public License v3.0](LICENSE) (GPL-3.0).

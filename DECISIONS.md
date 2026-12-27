# Decision Log

## D1: AGP 9.4 with Built-in Kotlin
**Decision:** Use AGP 9.4.0's built-in Kotlin support. Add Kotlin 2.4.20 to `buildscript { dependencies {} }` as a classpath entry only, not as an applied plugin.

**Rationale:** AGP 9.0+ ships with Kotlin compiler built-in. Applying `org.jetbrains.kotlin.android` separately causes build failures. To use Kotlin 2.4.20, we add the kotlin-gradle-plugin to the buildscript classpath without applying it.

**Trade-off:** Less familiar DSL than AGP 8.x, but aligns with Google's direction and AGP 10.0 will make this mandatory.

## D2: Hand-rolled Code Viewer Instead of sora-editor
**Decision:** Implement a basic Compose-based code viewer with regex syntax highlighting for MVP, rather than using sora-editor 0.24.6.

**Rationale:** sora-editor is LGPL-2.1, which creates compliance burden for an Apache-2.0 app distributed as APK. For MVP read-only mode, a simple Compose `Text` with line numbers and basic highlighting is sufficient.

**Trade-off:** Less feature-rich than sora-editor, but avoids license complications. Can integrate sora-editor later if LGPL compliance is acceptable.

## D3: multiplatform-markdown-renderer 0.45.0
**Decision:** Use `com.mikepenz:multiplatform-markdown-renderer:0.45.0` for Markdown rendering.

**Rationale:** Actively maintained (Aug 2026), Apache-2.0, Compose-native. Alternatives: halilibo/compose-richtext (still alpha), Markwon (View-based, old).

## D4: No build-logic Convention Plugins (Initially)
**Decision:** Use per-module `build.gradle.kts` files with a shared version catalog, not `build-logic` convention plugins.

**Rationale:** With AGP 9.4's new variant API and built-in Kotlin, convention plugins add complexity. 14 explicit build files are transparent and easier to debug. Can refactor to `build-logic` once stable.

## D5: JDK 21 (Temurin)
**Decision:** Use JDK 21 for running Gradle, even though AGP 9.4 minimum is JDK 17.

**Rationale:** Gradle 9.7.1 supports JDK 21. Temurin 21 is the current LTS. JDK 21 provides better performance and is forward-compatible.

## D6: Package Name `com.koda.dev.app`
**Decision:** Use `com.koda.dev.app` as applicationId and package name.

**Rationale:** Neutral name, avoids OpenCode branding per requirements. Can be changed later by updating `namespace` and `applicationId` in `app/build.gradle.kts`.

## D7: Full Device File Access (MANAGE_EXTERNAL_STORAGE) Instead of SAF
**Decision:** Transition from Android's Storage Access Framework (SAF) to full device storage access (`MANAGE_EXTERNAL_STORAGE`).

**Rationale:** SAF document URIs (`content://...`) require complex cursor querying through `DocumentsContract` and cannot be operated on by standard POSIX-oriented tools like JGit and ProcessBuilder. By requesting `MANAGE_EXTERNAL_STORAGE` and utilizing direct `java.io.File` access via `FileProjectFileSystem`, file path handling for AI agents is vastly simplified. Agents can specify standard relative paths or absolute file paths without SAF lookup bottlenecks.

**Trade-off:** Requires users to grant All Files Access permission in system settings (Android 11+ / API 30+), which is standard for developer, file manager, and terminal tools on Android.

## D8: Multi-Provider Architecture with Dynamic Live Model Fetching
**Decision:** Transition the settings architecture from a single-provider form into a modular multi-provider configuration system. Each provider stores its own endpoint, protocol, and separate encrypted API key. Models are fetched dynamically via an automated `ModelFetcher` service querying provider `/models` endpoints.

**Rationale:** Users work across multiple LLM providers (e.g., OpenAI for flagship reasoning, DeepSeek for fast coding, OpenRouter for Claude/Llama gateways, Ollama for local privacy, and custom private proxies). A monolithic single-provider screen was cluttered and forced users to manually re-enter API keys and URLs whenever switching. Dynamic model fetching eliminates the need for users to memorize or manually type model identifiers.

**Trade-off:** Requires network access to query `/models` endpoints, mitigated with pre-configured fallback models for all popular providers so users can configure offline or behind firewalls.

## D9: Self-Contained POSIX Process Execution Engine & Interactive Visual Terminal (Option C)
**Decision:** Completely eliminate the mock in-memory `VirtualShell` and Java `JGit` in favor of a real native POSIX process execution engine (`PosixTerminalExecutor` and `CliGitOperations`), packaged as a self-contained APK architecture (Option C) with a dual-surface developer interface.

**Rationale:**
1. **Full Agentic Control:** Toy virtual shells and pure-Java git abstractions cannot run real development workflows (e.g. bash pipelines, find/grep filters, redirects, real git hooks, diffs, subshells, and builds). Real POSIX process execution via `/system/bin/sh` gives autonomous coding agents genuine environment control.
2. **Android W^X SELinux Compliance:** Under Android API 29+, executing binaries directly out of writable app storage (`/data/data/.../files`) is forbidden (`W^X` SELinux restriction). Option C addresses this cleanly by resolving binaries from `context.applicationInfo.nativeLibraryDir` (where `lib*.so` binaries are extracted with executable `r-xp` permissions) and system directories, with shell preamble function routing.
3. **Dual-Surface Developer Experience:** The architecture serves two distinct requirements:
   - *Headless Streaming Execution:* The AI agent invokes commands programmatically with output streaming line-by-line via real-time callbacks.
   - *Interactive Developer Terminal (`feature:terminal`):* A dedicated visual terminal screen with monospace dark console, persistent working directory tracking, command history buffer (`↑`/`↓`), and a mobile programmer keyboard accessory bar (`Tab`, `Ctrl-C`, `|`, `&&`, `/`, `git`, `clear`).

**Trade-off:** The execution environment operates within the Android app's sandbox user ID (UID) and available system/bundled CLI utilities.

## D10: Relicense to GNU General Public License v3.0 (GPL-3.0)
**Decision:** Relicense the CodeAgent project from Apache-2.0 to GNU General Public License v3.0 (GPL-3.0).

**Rationale:**
1. **Enables Termux Terminal Engine (`terminal-view` & `terminal-emulator`):** Termux's native terminal emulation ecosystem is licensed under GPL-3.0. Moving CodeAgent to GPL-3.0 allows direct integration of Termux's battle-tested Xterm/VT100 screen buffer, alternate screen handling (`\e[?1049h`), 24-bit truecolor, and JNI pseudo-terminal (PTY) lifecycle needed for full-screen CLI tools like `vim`, `nano`, `htop`, and interactive shells.
2. **Harmonizes LGPL-2.1 Components:** Removes license friction with LGPL-2.1 components (such as `sora-editor`, previously noted in D2), enabling future upgrades to full mobile code editing and LSP integration.
3. **Copyleft Protection:** Protects the open-source community by ensuring all forks, modifications, and distributed derivatives of CodeAgent remain free and open source.

**Trade-off:** Strong copyleft enforcement prevents proprietary, closed-source commercial distribution of derivative versions.

## D11: Zero-Knowledge E2EE Cloud Sync via GitHub Gist ($0 Backend Architecture)
**Decision:** Implement cross-device cloud synchronization for API keys, AI provider configurations, and settings by storing an encrypted vault in a secret GitHub Gist, authenticated via the GitHub OAuth Device Authorization Flow.

**Rationale:**
1. **$0 Infrastructure & Privacy:** Avoids standing up, maintaining, or paying for centralized cloud databases or backend servers. The user owns their data entirely inside their personal GitHub account.
2. **End-to-End Cryptography (`VaultCrypto`):** Encrypted with client-side AES-256-GCM using keys derived via PBKDF2 (SHA-256, 100,000 iterations, 128-bit random salt, 96-bit random IV) from a user-supplied encryption passphrase. Neither GitHub nor any intermediary can inspect or tamper with stored API keys.
3. **Frictionless Browser Sign-In:** 1-tap browser OAuth Device Flow allows authorization directly through the user's default mobile web browser, eliminating the need to manually generate or paste Personal Access Tokens.

**Trade-off:** If the user loses their encryption passphrase, the encrypted vault cannot be recovered by anyone.

## D12: Termux TerminalView Integration with PRoot Alpine Linux Container
**Decision:** Embed Termux's native `TerminalView` canvas and VT100 emulator backed by an Alpine Linux userland rootfs running inside PRoot.

**Rationale:**
1. **Full Linux Toolchain:** Mobile developers require genuine toolchains (`apk add git python3 gcc make vim nodejs`) and full interactive visual terminal capabilities (curses/alternate screen buffer `\e[?1049h` for `vim`/`nano`, PTY signals like `Ctrl-C`, soft keyboard input connection).
2. **Android W^X SELinux Compliance:** PRoot executes in userland within the app's sandboxed data directory, providing Linux filesystem emulation (`/`, `/usr/bin`, `/bin`) while mounting host storage (`/sdcard`, `/storage`) without requiring root access or violating Android API 29+ `W^X` SELinux restrictions.
3. **Resilience & Fallback:** Session creation runs strictly on the UI thread (`Dispatchers.Main`) to respect `Looper` and Android View thread requirements, with an automatic fallback to the native Android Toybox shell (`/system/bin/sh`) if PRoot is uninitialized.

**Trade-off:** PRoot introduces slight ptrace emulation overhead compared to bare-metal binaries, which is well worth the benefit of a full package manager (`apk`).

## D13: Agent Read-File Safety Bounds (800 Lines / 45 KB / 100 MB) & Unbounded Autonomous Loop
**Decision:** Remove the artificial tool iteration cap (`MAX_TOOL_ITERATIONS = 25`) from `AgentOrchestrator`, while enforcing strict safety bounds on file inspection in `ToolExecutor` (800 lines maximum per read, 45 KB byte limit, 100 MB maximum file size).

**Rationale:**
1. **Autonomous Task Completion:** Complex software engineering tasks (navigating unfamiliar codebases, refactoring multiple files, running builds, analyzing compiler errors, and iterating on fixes) regularly exceed 25 tool turns. Capping iterations leaves tasks half-finished. Removing the cap lets the agent run until task completion (`toolCalls.isEmpty()`) or explicit user cancellation.
2. **Context Window & Memory Protection:** Unbounded file reads risk exhausting LLM context limits (e.g. 100k tokens) or triggering Android JVM `OutOfMemoryError` on large source files or minified bundles.
3. **Antigravity-Inspired Pagination:** Enforcing an 800-line slice cap with explicit next-page guidance (`start_line=801`) and a 45 KB byte truncation guard ensures predictable token consumption while giving the model clear instructions on how to paginate through larger files.

**Trade-off:** The agent must make multiple paginated calls with `start_line` and `end_line` when inspecting very large files.

## D14: Terminal Display Scaling & User-Configurable Text Size (SP-to-Pixel Density Mapping, Real-Time Preview, and Gesture Zoom)
**Decision:** Store terminal font size preferences in `TerminalPreferencesRepository` (defaulting to 14 sp, clamped between 9 sp and 28 sp), translate SP values dynamically to Android device display density (`(fontSizeSp * scaledDensity).roundToInt()`), provide a dedicated settings panel with live terminal preview in `SettingsScreen`, and enable two-finger pinch-to-zoom and an in-terminal font size dialog in `TerminalScreen`.

**Rationale:**
1. **Raw Pixel Fix:** The underlying Termux `TerminalView.setTextSize(int)` expects raw pixels (`px`), rather than scale-independent points (`sp`). Passing unscaled integer literals (e.g. `14`) resulted in microscopic font rendering (~5 sp on modern 440 dpi screens). Multiplying the configured `fontSizeSp` by `displayMetrics.scaledDensity` ensures standard, crisp readability across all display densities.
2. **Settings Screen Discovery:** Developers need a dedicated setting to customize terminal text scaling according to their visual preference. `TerminalPreferencesCard` provides an interactive slider, step increment buttons, quick preset chips (`Compact (11 sp)`, `Default (14 sp)`, `Medium (16 sp)`, `Large (18 sp)`, `Huge (22 sp)`), and a real-time dark terminal preview box showing immediate text changes.
3. **In-Session Flexibility:** In addition to the Settings screen, developers can dynamically scale the terminal canvas during active coding sessions via two-finger pinch-to-zoom gestures (detected by `KodaTerminalViewClient.onScale`) or via the top-bar `FormatSize` action dialog.
4. **Clean Decoupling:** `TerminalPreferencesRepository` encapsulates persistence via Android `SharedPreferences`, exposing both reactive `Flow<Int>` and synchronous getters, with graceful in-memory fallbacks during unit testing.

**Trade-off:** Very large font sizes (>24 sp) reduce the number of columns and lines visible on compact smartphone screens in portrait orientation.

## D15: Concurrent Multi-Session Terminal Architecture (Tabs, Independent PTYs, Dynamic View Attachment, and Background Process Isolation)
**Decision:** Support multiple concurrent terminal sessions (tabs) managed within `TerminalViewModel` and displayed via `TerminalSessionTabBar` in `TerminalScreen`. Each session maintains its own shell process, pseudoterminal (PTY), emulator buffer, and `KodaTerminalSessionClient`. The single `TerminalView` canvas dynamically reattaches to whichever session is active via `TerminalView.attachSession(session)`.

**Rationale:**
1. **Developer Multitasking:** Developers on mobile frequently run multiple tasks simultaneously (e.g. running a build or local server in one tab while editing files in Vim or querying Git in another tab). Single-session terminals force users to exit tools or open external apps.
2. **Dynamic Canvas Reattachment:** Termux's `TerminalView.attachSession(newSession)` detaches from the current session and recalculates emulator dimensions, scrollback, and cursor for the incoming session without destroying the underlying PTY process. Sessions running in the background continue executing uninterrupted.
3. **Selective Screen Update Dispatching:** In `KodaTerminalSessionClient.onTextChanged` and `onColorsChanged`, updates are only forwarded to `terminalView.onScreenUpdated()` if the calling session is the active attached session (`terminalView.currentSession == changedSession`). This isolates canvas redrawing and saves CPU cycles when background sessions emit large volumes of output.
4. **Automatic Title Sync & Clean Lifecycle:** Sessions automatically update tab labels when child processes emit OSC title escapes (e.g. `vim`, `bash`, `python3`). Closing a tab safely terminates its PTY process, and closing the only tab automatically provisions a fresh session so the user is never stranded. On ViewModel teardown (`onCleared()`), all running sessions are cleaned up to prevent orphan processes or PTY descriptor leaks.

**Trade-off:** Multiple concurrent shell processes consume RAM and CPU resources on low-end Android hardware.

## D16: Ubuntu 24.04 LTS as Default Terminal Environment (Eliminating Toybox)
**Decision:** Make the Ubuntu 24.04 LTS (Noble) glibc userland container the default terminal environment across CodeAgent, and completely eliminate the Android Toybox shell fallback.

**Rationale:**
1. **Full Linux Compatibility:** Android's native Toybox shell lacks essential development utilities (e.g., standard GNU coreutils, apt, glibc, make, gcc, python3, pip, curl, openjdk-21). Running in Toybox created an inconsistent experience where tools expected by modern developers and AI coding agents were unavailable.
2. **Deterministic glibc Toolchain:** Ubuntu 24.04 LTS provides a standard glibc 2.39 userland running inside PRoot without root access or W^X SELinux violations. Standard software binaries compile and execute identically to desktop Linux servers.
3. **No Toybox Shell:** If Ubuntu userland is pending setup on first launch, the terminal explicitly displays the Ubuntu environment state and provides seamless 1-tap/automated bootstrap into Ubuntu bash, preventing accidental interaction with restricted Toybox shells.

**Trade-off:** Requires downloading and extracting the minimal Ubuntu base rootfs (~35 MB archive, ~90 MB extracted) on device during initial setup.

## D17: Rebranding to Koda Dev & Ecosystem Separation with Koda Flow
**Decision:** Rebrand the application from CodeAgent to **Koda Dev** (`com.koda.dev`), and separate on-device developer workflows from general device automation (which will live in a sister project, **Koda Flow**).

**Rationale:**
1. **Brand Identity:** "Koda Dev" provides a clean, memorable, 4-letter brand with distinct personality, separating the specialized Android IDE / coding agent from consumer phone automation.
2. **Permission Boundary:** Combining `MANAGE_EXTERNAL_STORAGE` (All Files Access) with `ACCESSIBILITY_SERVICE` (touch injection and screen reader) in a single application creates severe Google Play Store compliance and security risks. Keeping Koda Dev focused on code/development and Koda Flow focused on device touch automation ensures compliance and clarity.
3. **Full Monolithic Refactor:** Complete migration of all 14 module package namespaces to `com.koda.dev.*` and application ID to `com.koda.dev`.

## D18: Native ARM64 AAPT2 Integration & On-Device Self-Building Architecture
**Decision:** Bundle a native ARM64 (`aarch64`) AAPT2 executable in `tools/bin/arm64-v8a/aapt2`, configure dynamic AGP binary overriding via `System.setProperty("android.aapt2FromMavenOverride", ...)`, and optimize Gradle daemon memory limits to `-Xmx1536m` to enable Koda Dev to build itself on physical Android devices.

**Rationale:**
1. **Architecture Mismatch Elimination:** Android Gradle Plugin (AGP) normally downloads x86_64 AAPT2 binaries from Google Maven. Running on ARM64 Android devices under PRoot threw `Exec format error`. Since the rest of the Android compilation toolchain (Gradle, `kotlinc`, KSP, D8/R8, `javac`) runs on the JVM, AAPT2 was the only native barrier to on-device Android compilation.
2. **Gradle 9+ Compatibility:** In modern Gradle, `gradle.startParameter.projectProperties` is an `ImmutableMap` and throws `UnsupportedOperationException` upon mutation. Setting `System.setProperty("android.aapt2FromMavenOverride", usableAapt2.absolutePath)` in `settings.gradle.kts` overrides the binary cleanly across all Gradle versions.
3. **FUSE noexec Bypass & Mobile Heap Safety:** Android mounts `/sdcard` with the `noexec` flag, which prevents `./gradlew` from executing directly; scripts wrap Gradle execution via `bash ./gradlew ...`. Setting `-Xmx1536m` in `gradle.properties` prevents Android's Low Memory Killer (LMK) from aborting the build daemon during resource-heavy linking phases on devices with 4–8 GB of physical RAM.

**Trade-off:** The bundled AAPT2 binary adds ~6.7 MB to the repository and APK distribution.

## D19: Autonomous Background Task Management (`manage_task`) & Reactive Stall Watchdog
**Decision:** Implement an autonomous background task engine in `core:agent` exposed through the `manage_task` agent tool (`list`, `status`, `kill`, `send_input`), enforce a hard concurrency limit of 5 background tasks, and attach a reactive stall watchdog with an active task UI pill strip in `feature:chat`.

**Rationale:**
1. **Prevent Agent Deadlocks:** Coding agents executing long-running tasks (e.g. `gradlew assembleDebug`, local servers, test runners, watchers) previously blocked the synchronous command execution pipeline indefinitely if a command produced continuous output or waited for user input.
2. **Agent-First Task Governance:** Rather than killing tasks externally with an arbitrary timeout, the agent is granted full oversight: it can background a command after a configurable synchronous wait (`WaitMsBeforeAsync`), periodically inspect recent stdout/stderr lines with `status`, pipe interactive keystrokes with `send_input`, or terminate runaway jobs with `kill`.
3. **Mobile Resource Protection:** Mobile devices have strict CPU, battery, and memory budgets. Limiting active tasks to 5 (`MAX_CONCURRENT_TASKS = 5`) prevents the agent from spawning unbounded subprocesses that trigger system-level thermal throttling or OOM kills.
4. **Transparent User UI:** Active background processes are visually displayed directly in the chat screen via an interactive task strip with live animated pulses, elapsed run timers, and one-tap manual kill buttons.

**Trade-off:** Long commands require asynchronous multi-turn coordination between the agent and the background task dispatcher.

## D20: Antiroute Tunnel Provider with CameraX QR Code Scanner
**Decision:** Integrate Antiroute as a first-class AI provider and implement an in-app CameraX QR code scanner with Google ML Kit barcode analysis to automatically parse tunnel endpoints and authentication tokens.

**Rationale:**
1. **Zero-Configuration Onboarding:** Setting up private LLM proxies and remote tunneling services (such as Antiroute) requires entering lengthy URLs, ports, and bearer tokens. Typing or copy-pasting these across apps on mobile touch keyboards is cumbersome and prone to error.
2. **Instant Camera Pairing:** Scanning the QR code displayed in the Antiroute CLI automatically populates the base URL and API key fields in `SettingsScreen` and validates connectivity instantly.
3. **Privacy & Security:** Antiroute tunnels allow users to securely connect Koda Dev to home servers, desktop GPUs, or private API gateways over encrypted tunnels without exposing static public IP addresses.

**Trade-off:** Adds CameraX and ML Kit barcode dependencies to the app.

## D21: Agent Web Intelligence via Jsoup Web Search & Content Fetching
**Decision:** Equip the autonomous agent with `web_search` and `fetch_web_page` tools backed by native Jsoup HTTP scraping, controlled by a user-configurable toggle in Settings.

**Rationale:**
1. **Live Knowledge & Error Recovery:** LLMs frequently produce outdated code patterns or hallucinate non-existent API methods for newly released libraries. Providing web search gives the agent real-time access to official documentation, StackOverflow discussions, and GitHub issue trackers during debugging sessions.
2. **Lightweight & Fast:** Rather than bundling a heavyweight headless browser engine (such as Chromium / Puppeteer), Jsoup performs fast HTTP requests and parses HTML directly into clean, token-efficient Markdown, consuming minimal memory and bandwidth.
3. **Privacy Control:** Users who prefer strictly offline or local air-gapped coding can disable web search entirely with one tap in Settings.

**Trade-off:** Cannot render complex single-page applications (SPAs) that require client-side JavaScript execution.

## D22: Koda Obsidian Design System & JetBrains Mono Typography
**Decision:** Unify all UI themes around the **Koda Obsidian** palette (`#0D1117` background, `#161B22` surface, `#30363D` borders, `#238636` accent) and adopt **JetBrains Mono** as the primary monospace font across all terminal, editor, code block, and agent status components.

**Rationale:**
1. **Developer-First Aesthetic:** High-contrast dark interfaces reduce eye strain during prolonged mobile development sessions and provide a cohesive, professional IDE appearance.
2. **Monospace Legibility:** JetBrains Mono is purpose-designed for developers, offering clear character distinctions (e.g. `0` vs `O`, `1` vs `l` vs `I`), distinct programming ligatures, and optimal vertical metrics for high-density mobile screens.
3. **Visual Cohesion:** Unifies the design language across the project explorer, interactive terminal tabs, AI chat stream, and diff review screens.

## D23: Native Anthropic Messages API Provider (`AnthropicAiProvider`)
**Decision:** Replace the `UnsupportedAiProvider` stub for `ProviderType.ANTHROPIC` in `app/AppModule.kt` with a native `AnthropicAiProvider` targeting `/v1/messages` (`x-api-key`, `anthropic-version: 2023-06-01`, `stream = true`) and `/v1/models`.

**Rationale:**
1. **End-to-End Preset Support:** `PopularProviders.ANTHROPIC` is built into Settings; routing it to a native client completes Claude support without requiring external proxies.
2. **Protocol Compliance:** Extracts `Role.SYSTEM` messages into top-level `system`, maps `ToolSpec` definitions to `input_schema`, parses `tool_use` inputs as JSON objects, clamps `temperature` to `0.0–1.0`, merges consecutive `Role.USER` / `Role.TOOL` turns to satisfy Anthropic's strict role-alternation rule, and degrades orphaned post-compaction tool results to plain text.
3. **Accurate Streaming & Accounting:** Parses `message_start`, `content_block_start/delta/stop`, `message_delta`, `message_stop`, and `error` SSE frames, emitting `ToolCallStart`/`ToolCallArgsDelta`/`ToolCallComplete` events and a single aggregated `Usage` event (including cache token counts) without double-counting.

## D24: Removal of Unused `:core:git` Module (Supersedes `CliGitOperations` in D9)
**Decision:** Remove the unused `:core:git` module (`GitOperations`, `CliGitOperations`, `GitModule`) from `settings.gradle.kts`, `core/agent`, and `core/terminal`, keeping Git workflows inside the Ubuntu PRoot terminal (`apt install git`) and agent `execute_command`.

**Rationale:**
1. **Zero Dead Weight:** No screen, ViewModel, or agent component outside `:core:git` injected or called `GitOperations`.
2. **PRoot Reality:** `CliGitOperations` executed `git` directly via `ProcessBuilder` against Android's host `PATH`, ignoring user-installed `git` inside the Ubuntu PRoot environment (`apt install git`). Removing the unused wrapper simplifies the module graph and eliminates redundant KSP/Hilt build tasks.

## D25: Warm Top-Level Tab Transitions, Dark-First Theme Default, and Workspace Flow Polish
**Decision:** Host top-level bottom-bar tabs (`Projects`, `Terminal`, `Settings`) inside a warm `TopLevelTabContainer` synchronized with `FloatingLiquidGlassNavBar` via a shared `Transition`; default `KodaDevTheme(darkTheme = true)` in `core/ui`; normalize and deduplicate project directories in `ProjectsViewModel`; and wire direct bidirectional `Editor ↔ Chat` navigation in `AppNavHost`.

**Rationale:**
1. **Zero-Jank Tab Switching:** Keeping all three root tabs composed in `AppNavHost` prevents `NavHost` from tearing down and re-inflating `AndroidView(TerminalView)` on every tap, while driving both screen fade/translation and the bottom pill from one critically damped spring `Transition`.
2. **Consistent Dark Obsidian Chrome:** Defaulting `KodaDevTheme` to `darkTheme = true` and unifying `EditorScreen` (`FileExplorerPane`, compact search capsule, `EditorTopAppBar`), `DiffReviewScreen`, `TerminalScreen` (using `LocalFloatingNavBarClearance`), and `ChatScreen` eliminates light-theme Material bleed-through and layout clearance drift.
3. **Faster Workspace Iteration:** Direct `Editor ↔ Chat` top-bar buttons reuse adjacent backstack entries for the active project, and `ProjectsViewModel` preserves existing project IDs (and linked chat sessions) while refreshing recency when a folder is re-added or opened.

## D26: Material 3 Expressive Adoption (Supersedes the Liquid Glass Design System)
**Decision:** Replace the Liquid Glass design system (AGSL SDF lens refraction, chromatic dispersion, specular sheens, micro-glass surfaces) with **Material 3 Expressive** on Compose BOM `2026.12.00` (`androidx.compose.material3:material3:1.5.0`, the latest stable). `KodaDevTheme` now uses `MaterialExpressiveTheme` with `MotionScheme.expressive()` and the standardized `KodaShapes` scale; both color schemes carry the full tonal token set (`surfaceContainerLowest`–`surfaceContainerHighest`, `surfaceDim`/`surfaceBright`, `onSurfaceVariant`, …), completing the light scheme that previously hard-coded dark GitHub colors.

**Rationale:**
1. **Official, maintained foundation:** Expressive motion tokens, shapes, and tonal components come from Google's Material 3 1.5.0 — no custom shaders to maintain across Compose/AGP upgrades.
2. **Hardcoded colors eliminated:** Screens previously bypassed theming with literal hex values (1644 `Color(0x…)` call sites at migration start, largely in the glass system itself), which broke the light theme and made dark-theme tuning ad-hoc. Routing surfaces through `colorScheme` tokens fixed both.
3. **Supersession:** This supersedes the Liquid Glass portions of D22 (palette and JetBrains Mono choices are retained) and D25 (`FloatingLiquidGlassNavBar` is now `FloatingMaterialNavBar`, driven by `motionScheme` specs instead of a bespoke spring).

**Trade-off:** Loses the signature refraction/sheen look; expressive tonal surfaces and spring motion replace it.

## D27: Floating Chrome Uses Stock Material 3 Surfaces Only — No Backdrop Blur
**Decision:** Floating bars (top app bars, bottom navigation, chat composer, sheets) are plain official Material 3 `Surface`s (`FloatingSurface` in `core/ui/material`): solid tonal container color, hairline `outlineVariant` border, elevation shadow. There is no backdrop capture, no `RenderEffect` blur, and no custom `drawWithContent` drawing; `BackdropState`/`captureBackdrop` were deleted.

**Rationale:**
1. **On-device band artifact:** The custom backdrop-slice implementation (record root content to a `GraphicsLayer`, replay a translated slice with Gaussian blur) produced a sharp-edged horizontal band across both floating bars on device — an artifact class that cannot occur with a stock `Surface`.
2. **Per-frame invalidation:** Capture incremented a `drawVersion` counter on every draw of the captured content, forcing every frosted surface to redraw every frame (battery/CPU cost) for an effect that was invisible over the app's near-black backgrounds anyway.
3. **Scrolling text edges:** Instead of blur, Chat fades scrolling text under the floating bars with background gradient scrims (opaque behind the bars, transparent at their edges), and the scroll-to-bottom FAB derives visibility directly from `listState.canScrollForward`.

**Trade-off:** Content scrolling beneath floating bars is occluded rather than blurred — the standard Material 3 top/navigation bar behavior.

## D28: Cutout-Safe Top Bars via `safeDrawing`, and compileSdk 37.2 (`compileSdkMinor = 2`)
**Decision:** All floating top bars (and the fallback top-clearance calculations) pad with `WindowInsets.safeDrawing` (top + horizontal) instead of `statusBarsPadding()`. All modules set `compileSdk = 37` + `compileSdkMinor = 2`, requiring the `platforms;android-37.2` SDK platform locally and in CI (sdkmanager step with license auto-accept).

**Rationale:**
1. **Runtime-adaptive safe area:** `safeDrawing` is `max(systemBars, displayCutout)` per side, reported by the system per device — notch/punch-hole devices pad below the cutout, notch-less devices pad only by the status bar, landscape side cutouts pad horizontally. No device detection or hardcoded dp.
2. **Immersive interaction:** When the status bar is hidden (transient immersive), the `statusBars` inset collapses to 0 but the `displayCutout` inset persists — `statusBarsPadding()` therefore slid the Chat pill underneath the camera cutout, while `safeDrawing` correctly retains cutout padding. (Status-bar hiding itself was later removed as unnecessary once safeDrawing + scrims landed; the inset choice remains correct either way.)
3. **BOM 2026.12.00 requirement:** Its foundation/ui 1.13.1 AARs require compile against Android API 37.1+, enforced by `:app:checkDebugAarMetadata`; 37.2 is the installed platform (`targetSdk` stays 37).

**Trade-off:** CI and contributor machines must install the 37.2 platform (documented in AGENTS.md, README, and `scripts/check-env.sh`).

## D29: Agent Skills System — GitHub Installer, Curated Catalog, `read_skill` Tool, and Supply-Chain Hardening
**Decision:** Add a first-class skills system: domain models and frontmatter parsing (`SkillFrontmatterParser`), workspace/global discovery (`WorkspaceSkillDiscovery`), a curated catalog (`CuratedSkillsCatalog`), and a staged GitHub installer (`GitHubSkillInstaller`, `SkillManagerDelegate`) in `core/data`; the `read_skill` agent tool in `core/agent` (`ToolExecutor`/`ToolRegistry`); and the Skill Manager UI (Installed / Discover & Install) with prompt inclusion for project and global scopes. Installation rejects explicit git refs, validates relative paths against traversal, validates downloaded file contents, hardens staging, and recovers when the project skills path is a flattened symlink.

**Rationale:**
1. **Reusable agent workflows without prompt bloat:** Skills (`SKILL.md` bundles) hold detailed instructions that the agent loads on demand via `read_skill` instead of carrying them in every system prompt.
2. **Two scopes:** Per-workspace skills (`.agents/skills/`) travel with a project; global skills apply across workspaces. The manager UI and prompt injection honor both.
3. **Supply-chain safety:** Skills are executable-adjacent content fetched from the network, so discovery/install must not honor attacker-chosen refs, escape the skills directory via `../` paths, or activate unvalidated downloads — hence the staged, validated install path and the security fixes that followed it.

**Trade-off:** A new network-facing install surface in `core/data` that must be kept hardened as catalog sources evolve.

## D30: Coalesced Per-File Diff Review Across All Surfaces
**Decision:** Unify all pending-change review surfaces (`PendingChangesBanner`, `InChatDiffBottomSheet`, `DiffReviewScreen`, and `calculateDiffStats` / `FileChangesPill`) around `PendingChangeCoalescer.coalesce(pendingChanges)` so each file appears once with its net diff (`CREATE` + edits = single `CREATE` with the final content; `EDIT` + `EDIT` = single net `EDIT`). Add atomic `approveGroup` (chronological) and `rejectGroup` (LIFO rollback) in `PendingChangeManager` plus `approveFileChanges`/`rejectFileChanges` in `ChatViewModel` so resolving a multi-edit file updates every underlying `PendingChange` and emits at most one rejection feedback note. Timeline cards (`ToolCallCard`/`InlineDiffCard`) keep per-step history marked `PENDING` and link multi-edit files to the net diff review.

**Rationale:**
1. **Review final intent, not intermediate churn:** Users should not have to approve obsolete intermediate states produced while the agent iterates on the same file.
2. **Safe rollback & feedback:** Serialized group approval/LIFO rollback prevents clobbering newer edits or sending duplicate rejection notes.

## D31: Built-In Android Speech Recognition Only (Remove Moonshine Runtime)
**Decision:** Remove `ai.moonshine:moonshine-voice`, `MoonshineModelManager`, `MoonshineTranscriber`, `SttModels`, `SttPreferencesRepository`, and the **Voice Input** Settings option, using `AndroidSpeechTranscriber` directly by default for voice dictation.

**Rationale:**
1. **APK footprint:** Although Moonshine model weights were downloaded on demand (~35 MB), the `moonshine-voice` SDK bundled `libmoonshine.so`, `libmoonshine-jni.so`, and `libonnxruntime.so` for all three ABIs (~24.3 MiB compressed / ~47.2 MiB uncompressed in universal APKs).
2. **Simpler UX:** Zero extra download management or backend switcher settings for dictation.

**Trade-off:** Devices without an installed Android speech recognition service no longer have an offline fallback STT engine.






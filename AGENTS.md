# AGENTS.md

Koda Dev: Android-native AI coding agent + Linux terminal, Kotlin/Compose multi-module Gradle app.

## Verification commands (from repo root)

- Run all unit tests: `./test.sh`
- Run tests for a module: `./test.sh -m core:agent`
- Run a specific test class (auto-detects module): `./test.sh -c ToolExecutorTest`
- Run tests + specific class: `./test.sh -m core:agent -c ToolExecutorTest --report`
- Run both Debug and Release variants: `./test.sh -a`
- Filter by class pattern with `*`: `./test.sh -c PathSafetyTest`
- Run specific module with class: `./test.sh -m core:files -c PathSafetyTest`
- Env diagnostics: `./build.sh --check` (delegates to `scripts/check-env.sh`)
- Toolchain provisioning: `bash scripts/setup-toolchain.sh` (idempotent JDK 21 + SDK platform 37.2 + licenses + persisted env; `--dry-run` prints plan, `--sdk=` overrides root). `bash scripts/check-env.sh --fix` runs it on failure then re-checks. The on-device agent prompts direct toolchain setup here instead of improvising sdkmanager downloads (see `docs/ON_DEVICE_BUILD_CASE_STUDY.md`)
- Build debug APK: `./build.sh` (default)
- Build release APK: `./build.sh --release`
- Build AAB: `./build.sh --bundle`
- Clean + build: `./build.sh --clean`
- Build + install: `./build.sh --install`
- Build + run tests: `./build.sh --with-tests`
- All variants: `./build.sh --all`

## Build & release notes

- `./build.sh --help` / `./test.sh --help` list every flag; `-k/--check` runs `scripts/check-env.sh`
- Release signing reads `release.keystore` at repo root (exists, so release is signed); passwords come from env vars (`KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`) or the gitignored root `keystore.properties` (`storePassword` / `keyAlias` / `keyPassword`) — never hardcoded. If the keystore is absent, release builds unsigned.
- `isMinifyEnabled = false` for release; `versionCode`/`versionName` live in `app/build.gradle.kts` (`defaultConfig`)
- CI (`.github/workflows/build.yml`) runs on `ubuntu-latest` with JDK 21 Temurin: installs `platforms;android-37.2` via sdkmanager (license auto-accept + cmdline-tools refresh — bare sdkmanager fails non-interactively), then `./gradlew testDebugUnitTest assembleDebug` on push/PR to `main`
- Architecture and design rationale: `README.md` (module table) and `DECISIONS.md` (D1–D29 decision log)

## Environment quirks

- JDK 21 (Temurin) is required; scripts search `$HOME/.local/opt/jdk-21` first
- Android SDK from `local.properties` (`sdk.dir=`) or `ANDROID_HOME`; platform API 37.2 required (`platforms/android-37.2`) — modules set `compileSdk = 37` + `compileSdkMinor = 2` because Compose BOM 2026.12.00 (foundation/ui 1.13.1) requires compileSdk ≥ 37.1 (`:app:checkDebugAarMetadata`). Install with `sdkmanager "platforms;android-37.2"`
- **ARM64 aapt2 override**: On `aarch64/arm64` hosts, scripts auto-detect and use bundled `tools/bin/arm64-v8a/aapt2` via `android.aapt2FromMavenOverride` to avoid `Exec format error`. On x86_64, standard Google-Maven aapt2 is used.
- `gradle.properties` enables caching, configuration cache, parallel execution, VFS watching, `-Xmx1536m` Gradle heap, and `-Xmx1024m` Kotlin daemon heap
- `build.sh` and `test.sh` auto-add `--no-daemon -Dorg.gradle.parallel=false -Dorg.gradle.workers.max=2` on ARM64 to limit LMK risk
- **No lint/typecheck tasks configured** (no spotless/ktlint/detekt); verification is unit tests + build
- Kotlin bytecode targets JVM 17 (`jvmTarget = JVM_17`); Hilt/annotation processing is KSP-based (no kapt anywhere). `compileSdk = targetSdk = 37`, `minSdk = 26`

## Modules

- `app` + `core/{common,model,ui,ai,agent,files,data,terminal,testing}` + `feature/{projects,chat,editor,settings,terminal}` (settings.gradle.kts)
- `app` depends on core modules; features depend on core modules
- **Agent work**: `core/agent` (ToolExecutor incl. `read_skill` tool, PendingChangeManager, ToolRegistry), `core/ai` (OpenAiCompatibleProvider, AnthropicAiProvider), `core/data` skills (GitHubSkillInstaller, WorkspaceSkillDiscovery, CuratedSkillsCatalog), `feature/chat` (UI, SkillManagerSheet in `core/ui`)
- **Test fixtures**: `core:testing` provides `FakeProjectFileSystem`/`FakeUri`/`FakeAiProvider`/`FakePendingChangeDao`

## Testing notes

- Unit tests live in each module's `src/test`
- `./test.sh -m agent` fuzzy-matches module name to `:core:agent`; passing `-c ClassName` alone auto-detects the owning module (scans `src/test`)
- Extra args after `--` go straight to Gradle
- `ALL_VARIANTS` runs both Debug and Release (`./test.sh -a`)

## Conventions

- Conventional commit prefixes: `fix(agent,ai):`, `feat(chat):`, `docs(fastlane):`, `build(fdroid):`
- Play Store metadata lives in `fastlane/metadata/android/en-US/`; F-Droid changelogs kept short (under 500 chars)
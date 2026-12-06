# AGENTS.md

## Verification commands (from repo root)

- Unit tests: `./test.sh` (all modules, Debug variant; `--all-variants` for Debug+Release); filter examples: `./test.sh -m core:agent`, `./test.sh -c ToolExecutorTest --report`
- Build debug APK: `./build.sh` (release: `./build.sh -r`; bundle: `./build.sh -b`; install: `./build.sh -i`; combined test+build: `./build.sh -t`)
- Env diagnostics: `./build.sh --check` (delegates to `scripts/check-env.sh`)
- CI runs `./gradlew testDebugUnitTest assembleDebug` (.github/workflows/build.yml)

## Environment quirks

- JDK 21 (Temurin) is required; scripts auto-detect it (this checkout uses `$HOME/.local/opt/jdk-21`).
- Android SDK comes from `local.properties` (`sdk.dir=`) or `ANDROID_HOME`; platform API 37 is required (`platforms/android-37`).
- On ARM64/aarch64 hosts scripts auto-use the bundled ARM64 aapt2 at `tools/bin/arm64-v8a/aapt2` (via `android.aapt2FromMavenOverride`); on x86_64 hosts the standard Google-Maven aapt2 is used.
- `gradle.properties` enables local build cache, configuration cache, parallel execution, VFS watching, `-Xmx1536m` Gradle heap, and `-Xmx1024m` Kotlin daemon heap; `build.sh` and `test.sh` add `--no-daemon -Dorg.gradle.parallel=false -Dorg.gradle.workers.max=2` on ARM64 to limit LMK risk.
- No lint/typecheck tasks are configured (no spotless/ktlint/detekt); verification is unit tests + build.
- The Gradle build runs on JDK 21, but Kotlin bytecode targets JVM 17 (`jvmTarget = JVM_17`); Hilt/annotation processing is KSP-based (no kapt anywhere). compileSdk = targetSdk = 37, minSdk = 26.

## Modules

- `app` + `core/{common,model,ui,ai,agent,files,data,terminal,testing}` + `feature/{projects,chat,editor,settings,terminal}` (settings.gradle.kts). `app` depends on the core modules; features depend on core modules.
- For agent work: `core/agent` (ToolExecutor, PendingChangeManager, ToolRegistry), `core/ai` (OpenAiCompatibleProvider, AnthropicAiProvider), `feature/chat` (UI).

## Testing notes

- Unit tests live in each module's `src/test` (e.g. `core/agent/src/test/java/com/koda/dev/core/agent/`); `core:testing` provides `FakeProjectFileSystem`/`FakeUri`/`FakeAiProvider`/`FakePendingChangeDao` for agent tests.
- `./test.sh -m agent` fuzzy-matches the module name to `:core:agent`; passing `-c ClassName` alone auto-detects the owning module (it scans `src/test` for a matching file). Extra args after `--` go straight to Gradle.

## Conventions

- Conventional commit prefixes are used, e.g. `fix(agent,ai):`, `feat(chat):`, `docs(fastlane):`, `build(fdroid):`.
- Play Store metadata lives in `fastlane/metadata/android/en-US/` (changelogs in `changelogs/`); recent commits keep F-Droid changelogs short (under 500 chars).

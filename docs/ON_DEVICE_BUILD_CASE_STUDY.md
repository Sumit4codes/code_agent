# Case Study: On-Device Build Toolchain Bootstrap Failure (2026-12-13)

## Baseline

- Date of incident: 2026-12-12 15:05 → 2026-12-13 11:28 (session still running at time of writing)
- Device: physical Android phone, MediaTek Helio G96, ~3720 MB RAM visible to PRoot (4 GB class)
- Environment: freshly re-bootstrapped Ubuntu 24.04 PRoot rootfs (base OS only)
- Session: `pull the repo origin` (`d83de54c-0d89-4961-89fb-ac64acd16f72`), 173 messages
  (8 user / 86 assistant / 79 tool), 80 tool calls — 68 `execute_command`, 8 `manage_task`
- Source of evidence: app Room DB (`kodadev.db`) copied read-only via ADB on 2026-12-13 11:29,
  plus live UI screenshot at 11:28

## Summary

| ID | Finding | Severity | Area |
|---|---|---|---|
| CS-001 | Build toolchain (JDK 21, Android SDK, unzip) not provisioned by the app; fresh rootfs has none of it | S1 | `core/terminal` bootstrap |
| CS-002 | cmdline-tools extracted to wrong layout (`latest/cmdline-tools/bin/`) → repeated "Could not determine SDK root" | S2 | Agent improvisation |
| CS-003 | sdkmanager license prompt stalls background task; `yes \|` dropped between attempts | S2 | `core/agent` task management |
| CS-004 | Same failing operation retried 4× in 12 s with superficial variations; no anti-repetition guard | S2 | `core/agent` orchestrator |
| CS-005 | Repeated piping of installers to `tail`, blinding stall detection (against explicit prompt rules) | S3 | `core/agent` orchestrator |
| CS-006 | `check-env.sh` diagnoses but cannot remediate; hints assume sdkmanager already exists | S2 | `scripts/check-env.sh` |
| CS-007 | Environment state (`sdk.dir`, `JAVA_HOME`/`ANDROID_HOME`) neither persisted nor self-healed | S3 | `build.sh`, terminal sessions |

---

## Timeline (from session messages)

| Time | Event |
|---|---|
| 12-12 15:05 | User: "pull the repo origin". Agent apt-installs git (dpkg lock contention retries), pulls `4740441 → 6e22713` |
| 12-13 07:21 | User: "pull the repo again" → fast-forward to `1500f53` (v1.2.0). Untracked files removed after one Kilo API error |
| 12-13 07:23 | User asks for build requirements list; agent answers from `check-env.sh`/`build.sh` (JDK 21, SDK API 37.2, …) |
| 12-13 07:49 | `bash scripts/check-env.sh` → JDK 21 missing, SDK not found, AAPT2 lacks +x, RAM warning |
| 12-13 11:04 | User: `/goal install the requirements` → Kilo connection error; "continue" at 11:06 |
| 12-13 11:04–11:16 | `apt-get install openjdk-21-jdk-headless` succeeds; JDK 21 detected |
| 12-13 11:16–11:21 | SDK install attempts fail repeatedly (see CS-002/CS-003): wrong zip layout, sdkmanager not on PATH, `unzip` missing, 4× SDK-root errors |
| 12-13 11:21–11:26 | `--sdk_root` flag finally works, but command piped to `tail` (no output for 307 s) → killed; re-run without pipe |
| 12-13 11:28 | Live UI: task_47 progressing ("Computing updates… 10%") then waiting at `License android-sdk-license:` — flagged STALLED (94 s silent) |

## CS-001: Toolchain not provisioned by the app

- Severity: S1
- Area: `core/terminal` Ubuntu bootstrap

The Ubuntu bootstrap installs a bare OS. Its success message (`PosixTerminalExecutor.kt:221`)
merely *lists* optional `apt install` commands (git, build-essential, python3, openjdk-21,
nodejs, rustc, golang). There is no Android SDK path at all, and not even `unzip` (the agent hit
`/bin/bash: unzip: command not found` mid-flow and apt-installed it ad hoc).

This worked in November only because that long-lived rootfs had JDK 21 + an SDK at `/root/Android`
installed manually months earlier. Any fresh install, reinstall, or rootfs reset silently loses
the entire build capability, and the agent must re-derive provisioning from scratch.

### Expected

A first-class, scripted toolchain setup shipped with the app (see improvement plan Phase 1):
one deterministic, idempotent command that installs JDK 21 + cmdline-tools (correct layout) +
`platforms;android-37.2`, accepts licenses non-interactively, and persists env/state.

## CS-002: cmdline-tools extracted to the wrong layout

- Severity: S2
- Area: agent command generation (no product guidance exists)

The official `commandlinetools-*-latest.zip` contains a top-level `cmdline-tools/` directory.
The agent unzipped it *inside* `cmdline-tools/latest/`, producing
`/opt/android-sdk/cmdline-tools/latest/cmdline-tools/bin/sdkmanager`. sdkmanager then refuses to
run ("Could not determine SDK root… move this package into `<sdk>/cmdline-tools/latest/`")
because it validates its own location. Four consecutive failures followed, varying only the
(environment-variable) guess: `ANDROID_HOME`, the nonexistent `ANDROID_ROOT`, `ANDROID_SDK_ROOT`,
`SDK_ROOT` — until `--sdk_root=/opt/android-sdk` was tried. The correct fix (move contents up one
level) was never attempted.

### Expected

The setup script extracts to a temp dir and moves `cmdline-tools` → `cmdline-tools/latest`, then
asserts `[ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]` before invoking anything.

## CS-003: License prompt stalls the background task

- Severity: S2
- Area: `core/agent` task management + orchestrator prompt

sdkmanager without pre-accepted licenses prompts interactively. Two attempts correctly used
`yes | sdkmanager …`, but the attempts that finally got past SDK-root detection dropped the
`yes |` prefix (one piped to `tail`, one bare). Result: 307 s of silence, a stall warning, a
kill, and a re-run that stalls again at `License android-sdk-license:`.

The capability to answer exists — `manage_task(action="send_input")` writes to task stdin
(`ToolRegistry.kt:161`, `ToolExecutor.kt:835`) — but the orchestrator's task rules
(`AgentOrchestrator.kt`, TASK MANAGEMENT) only teach *killing* stdin-stalled tasks. They never
teach "answer the prompt (`y` via send_input) first." The task-row UI likewise offers only kill.

### Expected

1. Installers are always run license-non-interactively (`yes | sdkmanager --licenses` first,
   exactly as CI does in `.github/workflows/build.yml:31-33`).
2. If a prompt still appears, the agent tries `send_input("y")` before killing.

## CS-004: No anti-repetition guard for failing commands

- Severity: S2
- Area: `core/agent` orchestrator / `ToolExecutor`

An anti-*polling* guard exists for `manage_task(status)` loops (`AgentOrchestrator.kt`:
"Anti-polling guard active"), but nothing detects *semantic* repetition: the same sdkmanager
operation failing 4 times in 12 seconds with cosmetic variations. Similar `.tail`-piped apt
retries occurred for git/dpkg-lock contention on 12-12. Each retry costs a model turn, context,
and user-visible churn.

### Expected

Normalize (command, error) pairs; on the 2nd identical failure, inject a system observation:
"Same operation failed twice — change approach (different command/flag/path) before retrying."

## CS-005: Installers piped to `tail`/`head`

- Severity: S3
- Area: `core/agent` orchestrator prompt adherence

Orchestrator rule 4 explicitly forbids piping builds/tests to `tail`/`head` because output is
buffered until EOF, defeating streaming and stall detection. The agent violated it repeatedly
(`… apt-get install … | tail -5`, `sdkmanager … | tail -30`), producing the 307 s blind stall in
CS-003. The system stall warning correctly diagnosed this after the fact.

### Expected

Prompt already exists; reinforce in the Android-build prompt section (plan Phase 0) and consider
detecting `| tail`/`| head` in `execute_command` for long-running installs and warning inline.

## CS-006: `check-env.sh` cannot remediate

- Severity: S2
- Area: `scripts/check-env.sh`

The script is diagnostic-only. Worse, its SDK remediation hint assumes the tool whose absence is
the problem:
`→ Install via: sdkmanager "platforms;android-37.2"` — printed precisely when sdkmanager does
not exist. For AAPT2, `check-env.sh` only warns to `chmod +x` manually (note: `build.sh` *does*
self-heal the bundled candidate in its candidate loop, but silently ignores custom
`--aapt2`/`AAPT2_OVERRIDE` paths that lack +x — and an agent that never reaches `build.sh`
stalls here regardless).

### Expected

`check-env.sh --fix` (or the shared setup script) performs the installs it currently only
describes; `build.sh` chmods the bundled aapt2 if needed.

## CS-007: State is neither persistent nor self-healing

- Severity: S3
- Area: terminal sessions, `build.sh`

- `local.properties` already contained `sdk.dir=/opt/android-sdk` pointing at an *empty*
  directory — found by the agent only after several probing commands.
- Env vars (`ANDROID_HOME`, …) set in one `execute_command` do not persist to the next (fresh
  shell per call), forcing inline repetition and inviting the wrong-variable-name failures in CS-002.
- `build.sh` *does* generate `local.properties` when it finds an SDK via `ANDROID_HOME`
  (`build.sh:221`) — but on-device nobody had set `ANDROID_HOME` in a persistent profile.

### Expected

Setup persists `JAVA_HOME`/`ANDROID_HOME` into the shell profile (guarded block), writes verified
`sdk.dir`, and every subsequent agent/UI shell inherits them.

## What went well

- `check-env.sh` diagnosis was accurate on every point (JDK, SDK, AAPT2 +x, RAM).
- JDK 21 installation via apt succeeded first try once attempted.
- Stall detection + kill flow worked; the agent recovered via `--sdk_root` and re-ran unpiped.
- `build.sh`'s on-device path (JDK auto-detection, SDK resolution, ARM64 AAPT2 override,
  `--no-daemon`/max-workers=2 LMK protection) is already solid — proven by the November
  self-build on this same device. **The compile step was never the problem; provisioning was.**

## Impact metrics (this session)

- 80 tool calls; 68 `execute_command`
- "Could not determine SDK root" errors: **4** (all within 11:21:34–11:21:46)
- `command not found` errors: **3** (`unzip`, `sdkmanager` ×2)
- Stall warnings issued: **3**; tasks killed after stalls: **3**
- Elapsed user-facing time from "run check env" (07:49) to still-installing-SDK (11:28):
  ~3.5 h wall clock (includes user idle time; active failure window 11:04–11:28 ≈ 24 min)

## Root cause (summary)

Koda Dev can *build itself* but cannot *provision the ability to build itself*. Provisioning
knowledge lives in CI YAML and in the lead developer's head — not in a shipped script, not in
the agent's prompt, and not in any app-managed state. The agent therefore re-derives brittle
installer interactions live, under a 300 s tool timeout, on a 4 GB device. The fix is to move
provisioning from model improvisation to deterministic product code, and to give the agent a
structured way to ask the user when a human decision (license acceptance, SDK location,
build variant) is genuinely required.

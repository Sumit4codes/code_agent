# Improvement Plan: On-Device Build Experience & Structured Agent Questions

Companion to [`ON_DEVICE_BUILD_CASE_STUDY.md`](ON_DEVICE_BUILD_CASE_STUDY.md) (2026-12-13
toolchain bootstrap failure). This plan turns every finding (CS-001…CS-007) into shipped work,
and adds a new agent capability the incident motivates: **structured questions** — the agent
pauses, presents a few tappable options (plus a free-text "type your answer" choice), and
resumes with the user's decision instead of stalling or guessing.

## Goals

1. A fresh Koda Dev install can build Koda Dev with **one command** and no model improvisation.
2. The agent never burns turns re-deriving installer quirks that CI already solved.
3. When a genuine human decision is needed (license acceptance, SDK location, build variant,
   ambiguous requirements), the agent **asks with options** instead of stalling, guessing, or
   dumping a wall of text into the steer box.
4. No behavior regressions: 370+ unit tests green, builds verified on device.

## Non-goals

- Changing `build.sh`'s existing on-device compile path (it works — see case study).
- Bundling JDK/SDK binaries inside the APK (download-at-setup instead; Phase 4 revisits).
- Replacing the free-text steer box — structured questions complement it.

---

## Phase 0 — Quick wins (prompt & guardrails, no new infra)

### 0.1 Android-build prompt section for the agent
Add an "ANDROID ON-DEVICE BUILDS" block to the orchestrator system prompt
(`core/agent/.../AgentOrchestrator.kt`) encoding what CI already knows
(`.github/workflows/build.yml:25-33`):

- Toolchain setup is a script, not improvisation: run the setup script (Phase 1), never
  hand-roll sdkmanager downloads.
- Always `yes | sdkmanager --licenses` before installs; never run bare interactive sdkmanager.
- Verify layout before use: `[ -x "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" ]`.
- Never pipe apt/sdkmanager/gradle to `tail`/`head` (already rule 4 — restate for installers).
- Persist env inline per command (`export JAVA_HOME=… ANDROID_HOME=… && …`) until Phase 1's
  profile persistence lands.

Acceptance: prompt unit test asserts the key strings; manual check that a fresh-session agent
runs the setup path instead of inventing extraction commands. *(CS-002, CS-003, CS-005)*

### 0.2 send_input before kill
Amend TASK MANAGEMENT rule 2: *"If a task waits on stdin (license prompt, `(y/N)`, password
retry), first try `manage_task(action="send_input", input="y")` once; kill only if it stays
silent."* Optionally add a "Send input" affordance to the background-task row UI.

Acceptance: prompt test; device check answering a real license prompt. *(CS-003)*

### 0.3 Anti-repetition guard in `ToolExecutor`
Track normalized (tool, command, error-signature) repeats per session turn-chain. On the 2nd
identical failure, append a system observation to the tool result: *"Same operation failed
twice with the same error. Do not retry variations of the same command — change the approach
(different flag/path/tool) or ask the user."* Mirror the existing anti-polling guard
(`AgentOrchestrator.kt` manage_task guard).

Acceptance: unit test — two identical failing `execute_command` results produce the notice on
the 2nd; distinct commands unaffected. *(CS-004)*

### 0.4 Self-heal executable bits in `build.sh`
`setup_aapt2()` already self-heals the *bundled* candidate (`chmod +x` in its candidate loop);
extend the same treatment to custom `--aapt2`/`AAPT2_OVERRIDE` paths, which are currently
silently ignored unless already executable.

Acceptance: `HAND_AAPT2=/tmp/aapt2-copy ./build.sh --aapt2 /tmp/aapt2-copy` proceeds past aapt2
setup even when the copy lacks +x. *(CS-006, CS-007)*

---

## Phase 1 — Deterministic toolchain setup (`scripts/setup-toolchain.sh`)

One script, used by the agent, the Terminal UI, and humans. Idempotent: every step checks
before acting; safe to re-run after interruption (downloads are the expensive part).

### Steps

1. **Preflight** — run `check-env.sh` logic; print plan; verify ≥3 GB free disk (warn below).
2. **System packages** — `apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y
   unzip ca-certificates openjdk-21-jdk-headless` (skip already-installed).
3. **cmdline-tools (correct layout)** — download pinned zip to `$SDK/.tmp`, unzip there,
   `mv cmdline-tools $SDK/cmdline-tools/latest`, assert
   `[ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]`. Default `SDK=$HOME/Android/Sdk`
   (respect existing `ANDROID_HOME`/`sdk.dir` if valid).
4. **Licenses** — `yes | sdkmanager --sdk_root=$SDK --licenses` (idempotent).
5. **Packages** — `yes | sdkmanager --sdk_root=$SDK "platforms;android-37.2" "build-tools;36.0.0"`.
6. **State** — write `sdk.dir` to `local.properties`; `chmod +x` bundled aapt2; persist
   `JAVA_HOME` (detected JDK 21 path) + `ANDROID_HOME` into `~/.bashrc` inside a guarded
   `# >>> koda-dev toolchain >>>` block.
7. **Verify** — re-run `check-env.sh`; exit non-zero if any FAIL remains. Emit progress markers
   (`SETUP_STEP <n>/7 <name>`) so the Terminal UI / agent can surface progress.

`scripts/check-env.sh --fix` becomes a thin wrapper: run checks, then delegate to
`setup-toolchain.sh`, then re-check. *(CS-001, CS-002, CS-006, CS-007)*

### Agent flow after Phase 1

`check-env` fails → agent runs `bash scripts/setup-toolchain.sh` (background, **unpiped**) →
`check-env` passes → `bash build.sh`. No extraction paths, license prompts, or env guessing.

### Acceptance

- In a rootfs with JDK/SDK removed (rename both dirs aside): one script run from clean state
  ends with `check-env` PASSED; `bash build.sh` (debug) succeeds on device.
- Re-running the script is a no-op success.
- Unit/integration: script is shellcheck-clean; CI's existing sdkmanager step stays as-is
  (host path), script is device/bash-only.

Effort: M (script + docs + device verification). Risk: download sizes (JDK ≈200 MB, SDK
platform+build-tools ≈300 MB) — mitigated by step 1's disk preflight and resumable re-runs.

---

## Phase 2 — Structured agent questions (`ask_user` tool)

### Motivation

Free-text steering exists, but it is unstructured: the user must type prose (often a command or
a tool-call fragment), the agent may misread it, and on a phone typing is slow. Meanwhile the
agent hits genuine decision points it currently handles badly — stalling on prompts (CS-003),
guessing env paths (CS-002), or silently choosing among destructive/expensive options
(delete files, pick SDK root, accept licenses, choose build variant). A structured question
makes the decision **tappable, unambiguous, and recorded** in the conversation.

### Tool schema (v1)

```json
{
  "name": "ask_user",
  "description": "Pause and ask the user a structured question with tappable options. Use for genuine decisions: license/permission acceptance, ambiguous requirements, destructive or expensive choices, missing info. Do NOT use for trivial defaults you can decide yourself, and never ask for secrets/passwords/API keys.",
  "parameters": {
    "question": "string — the question, one or two sentences",
    "options": [
      {"id": "accept", "label": "Accept & continue", "description": "optional one-liner"}
    ],
    "allow_custom": true,
    "multi_select": false
  }
}
```

Rules: 2–4 options; every question implicitly includes the custom-answer row when
`allow_custom` (default true); `multi_select` ships in v1 as single-select only (see Future).

### UX

- Chat shows a ModalBottomSheet (M3 Expressive) above the composer:
  **title = question**, option rows (radio behavior, ≥48dp touch targets), a final
  **"Type your answer"** row that expands a text field + Send button.
- While pending: streaming indicator changes to "Waiting for your answer", composer steer box
  is disabled (the sheet *is* the input channel), background tasks keep running visibly.
- Answer submits → sheet dismisses → tool result returns to the agent:
  `{"choice":"accept","label":"Accept & continue"}` or
  `{"choice":"custom","text":"Use /storage/emulated/0/Android/Sdk instead"}`.
- Dismiss/back-press = `{"choice":"dismissed"}` so the agent can proceed with its recommended
  default or stop gracefully — never a silent hang.

### Execution flow

1. `ToolRegistry`: register `ask_user` (single/multi-select, allow_custom).
2. `ToolExecutor`: special-case — register a `CompletableDeferred<JsonObject>` in a per-session
   pending-question store, emit a `PendingQuestion` state event, **suspend** until resolved
   (the orchestrator loop naturally pauses; no polling).
3. `ChatViewModel`: expose `pendingQuestion: StateFlow<PendingQuestion?>`; `answerQuestion()`
   completes the deferred. (Pattern follows the existing pending-changes flow.)
4. `feature/chat` UI: `AskUserSheet` composable in `core/ui` (reusable), wired in `ChatScreen`.
5. `AgentOrchestrator` prompt: *"Use ask_user when: a license/permission must be accepted, a
   destructive or costly choice exists, requirements are ambiguous and guessing risks rework,
   or you are blocked on missing info. Prefer it over stalling or guessing. Never ask for
   secrets."*

### Persistence (v1) & limits

- In-memory per session; if the process dies while pending, the session resumes and the agent
  may re-ask (acceptable v1). Persisting the pending question in Room is a fast follow.
- One pending question at a time; a second `ask_user` call while one is pending returns an
  error telling the model to wait.
- No timeout (user may be away; tasks continue in background). Optional future: configurable
  timeout with a declared default choice.
- Custom text capped (e.g. 2,000 chars), trimmed; secrets warning in UI copy
  ("Don't paste passwords or API keys here").

### Worked examples (from the case study)

| Situation today | With `ask_user` |
|---|---|
| sdkmanager stalls at license prompt (CS-003) | "Accept the Android SDK license to install platform 37.2?" → `[Accept & continue] [Show license first] [Abort install]` — and `show` surfaces the license text, then re-asks |
| Empty `$SDK` dir; agent guesses paths (CS-002) | "Where should I install the Android SDK?" → `[Use /opt/android-sdk (recommended)] [Use ~/Android/Sdk] [Custom…]` |
| Untracked-file cleanup ambiguity | "Remove these 3 untracked paths permanently?" → `[Remove all] [Keep them] [List them first]` |
| Build target choice | "Build release APK+AAB (slower, ~6 min) or debug APK?" → tappable instead of a paragraph |

### Acceptance

- Unit: ToolExecutor resolves `ask_user` via deferred on option pick, custom text, and dismiss;
  second concurrent question rejected; orchestrator prompt contains the guidance.
- Device: trigger each worked example; sheet renders above composer, tasks keep running,
  answer returns correctly, conversation log shows the Q&A pair; process death mid-question
  does not corrupt the session.
- Regression: full `./test.sh` green; normal runs without questions unaffected.

Effort: L (tool + state + sheet UI + tests), mostly `core/agent` + `feature/chat` + `core/ui`.
This is the natural **D30** decision-log entry when implemented.

---

## Phase 3 — Stall intelligence (small, high leverage)

- **Prompt detection**: when a background task's recent output matches license/confirmation
  patterns (`License .*:$`, `\(y/N\)`, `Do you accept`), ToolExecutor appends to the status
  result: *"This task appears to wait for input. Answer with
  `manage_task(action='send_input', input='y')` or ask the user via `ask_user`."*
- **Installer pipe detection**: `execute_command` warns inline if a long-running command is
  piped to `tail`/`head` (pattern already banned in prompt; make it mechanical).

Acceptance: unit tests for both detectors. *(CS-003, CS-005)*

Effort: S.

---

## Phase 4 — Toolchain pack in-app (optional, after Phase 1 proves out)

A **"Install Android build toolchain"** card in Terminal/Settings setup: downloads JDK+SDK as a
managed pack (checksums, disk-space preflight, resumable, progress %) instead of apt/sdkmanager
shell flows. Replaces Phase 1's script internals for UI users; the script remains the agent path.

Effort: L. Defer until Phase 1 script is battle-tested. *(CS-001)*

---

## Sequencing & verification

| Phase | Contents | Effort | Depends on |
|---|---|---|---|
| 0 | Prompt section, send_input rule, anti-repetition, aapt2 self-heal | S | — |
| 1 | `setup-toolchain.sh` + `check-env --fix` | M | 0.1 (agent guidance) |
| 2 | `ask_user` tool + sheet UI | L | — (parallelizable with 1) |
| 3 | Stall/prompt detection hints | S | 2 (ask_user-aware hints) |
| 4 | In-app toolchain pack UI | L | 1 |

Verification for every phase: `./test.sh` full pass; affected module tests
(`./test.sh -m core:agent` etc.); device E2E per acceptance criteria above,
including a **clean-rootfs simulation** (JDK/SDK dirs moved aside) for Phase 1.

## Risks & trade-offs

- **Download weight**: JDK+sdk ≈500 MB on a device that may have ~5 GB free — preflight +
  per-step resumability are mandatory; never delete user data to make room.
- **License acceptance**: having the *agent* auto-accept via `yes |` is what CI does, but
  on-device the user is present — Phase 2's `ask_user` makes acceptance an explicit user
  decision. Preferred order: ask first, script second.
- **Prompt bloat**: Phase 0/2 additions are small, targeted blocks; keep them procedural
  ("run X, verify Y") not explanatory essays.
- **Question fatigue**: guardrail in prompt — ask_user only for genuine decisions; default
  and proceed otherwise. Track abuse via conversation logs during dogfooding.

# Plan: Device Resource Monitoring (RAM, CPU, Thermal, Storage, Process Memory)

Status: **Proposed** (2026-12-13). Motivated by `ON_DEVICE_BUILD_CASE_STUDY.md` and the
2026-12-13 build session, where neither the user nor the agent could see live resource state.

## Why (evidence from real sessions)

1. **Blind stall diagnosis** — 2026-12-13 12:29: the agent killed a healthy Gradle build after
   56 s of silence, guessing "memory constraints." It had no data: silence during a long
   `:core:terminal:compileDebugKotlin` task is normal; actual free RAM / task CPU activity
   would have told it "compiling, leave it alone" vs. "LMK pressure, back off."
2. **Invisible disk exhaustion** — `df -h` during the build retry showed **49 G total, 2.6 G
   free (95% used)**. Toolchain downloads + build outputs silently compete for that space;
   neither user nor agent knew until setup preflight mattered.
3. **Static-only checks** — `scripts/check-env.sh` prints RAM/swap once at start. Builds run
   20+ minutes; pressure, thermal throttling, and battery drain evolve during the run.
   `TaskSummary` tracks runtime/silence per task but **no memory or CPU per process**.

## Metrics catalog

| Metric | Source (Android / proc) | Rate | Why it matters here |
|---|---|---|---|
| RAM total / available / threshold, `lowMemory` flag | `ActivityManager.MemoryInfo` | 2 s | LMK risk; the single most important build signal |
| Swap total / free | `/proc/meminfo` (`SwapTotal`, `SwapFree`) | 2 s | Swap saturation precedes LMK kills and thrashing |
| App process PSS | `ActivityManager.getProcessMemoryInfo(myPid)` | 5 s | Is the app itself the hog? (Chat + terminal sessions + browser) |
| Background-task RSS (per task, top-N) | `/proc/<pid>/status` `VmRSS` for ManagedTaskManager children | 2 s | Which build/daemon is eating RAM; Gradle/Kotlin workers |
| CPU % (system) + load average | `/proc/stat` deltas, `/proc/loadavg` | 2 s | Distinguishes "compiling hard" from "deadlocked" during silence |
| Thermal status / headroom | `PowerManager.currentThermalStatus`, `getThermalHeadroom()` (API 31+) | 5 s | Long builds throttle; warn before the SoC cooks |
| Battery % / charging / temperature / drain rate | `BatteryManager`, `ACTION_BATTERY_CHANGED` | event + 5 s | 21-min builds on battery; low battery + hot = risky |
| Storage free (internal + shared) | `StatFs` (files dir, `/sdcard`) | 10 s | Toolchain/build space guardrail (today: 2.6 GB free) |
| LMK risk (composite) | derived: free-RAM ratio vs threshold, swap %, children RSS sum | 2 s | One-glance Low / Moderate / High with reasons |
| Token context usage | **already exists** (composer chip + ContextUsageDialog) | — | Referenced, not duplicated |

All local-only. No network, no new permissions (`/proc` reads of own/child processes are
available to the app's UID; system-wide aggregates come from framework APIs).

## Collection architecture

New `DeviceMetricsCollector` — put it in **`core/terminal`** (the process/device-runtime
domain; `core/agent` and features already depend on it), models in `core/model`:

```
core/model      DeviceMetricsSnapshot (data class: timestamp, ramTotal/Avail/Threshold,
                lowMemory, swapTotal/Free, appPssMb, cpuPercent, loadAvg1m,
                thermalStatus, batteryPercent/Charging/TempC, storageFreeInternal,
                storageFreeShared, lmkRisk, riskFactors: List<String>,
                topProcesses: List<ProcessMemoryEntry(pid/taskId, name, rssMb)>)
core/terminal   DeviceMetricsCollector (@Singleton)
                  ├─ sampler loop (2 s tick, lifecycle/refcount-gated — see below)
                  ├─ parsers: /proc/stat delta → CPU%, /proc/meminfo, /proc/<pid>/status
                  │           (pure functions, unit-tested)
                  ├─ framework readers: ActivityManager, PowerManager, BatteryManager, StatFs
                  └─ ring buffer: last 150 samples (~5 min @2 s) for sparklines
                                  StateFlow<DeviceMetricsSnapshot?> latest
                                  StateFlow<List<…>> history (for the sheet sparkline)
```

- **Sampling lifecycle:** collector starts when the first consumer registers (Terminal screen,
  Chat with active agent run, health sheet open) and stops 30 s after the last one leaves.
  A build running in background keeps sampling (that's exactly when it matters) via the
  existing agent-work lifecycle hook; idle app = zero cost.
- **Per-task RSS:** `ManagedTaskManager` already owns child PIDs — expose `pid` on
  `TaskSummary` (additive field), collector reads their `/proc` status and merges by taskId.
- **Risk score (rule-based, explainable):** start from free-RAM ratio vs
  `MemoryInfo.threshold`; escalate for swap >80% used, children RSS >40% of total RAM, or
  `lowMemory == true`. Every band ships with human-readable factor strings for the sheet and
  for agent consumption — no black-box number.

## UX design — where the user sees it

Three layers, from glanceable to detail. Nothing new is permanent in the Chat composer.

### Layer 1 — Ambient chips (glanceable)

- **Terminal header chip** (always in Terminal, subtle): `RAM 58%` with a tiny memory icon,
  color-coded (default tint → amber ≤25% free → red ≤12%). Tap opens the health sheet.
  Sits next to the existing keyboard/overflow actions; terminal is where builds run.
- **Chat risk chip** (conditional): appears in the composer row **only when LMK risk is
  Moderate+**, next to the existing token-usage chip: `RAM 18%`. Amber/red styling; tap opens
  the same sheet. Normal chats stay uncluttered.
- **Task rows**: `ActiveTasksStrip` rows gain `· 412 MB` next to runtime/silence when the
  task's RSS is known. A stalled label next to a high-CPU, high-RSS task reads very
  differently from one next to a zero-CPU task — that's the point.

### Layer 2 — Device Health sheet (the detail view)

Shared `DeviceHealthSheet` in **`core/ui`** (same precedent as `SkillManagerDialog`),
opened from any chip. Fully expanded + scrollable bottom sheet:

```
┌─────────────────────────────────────────────┐
│  ⚠ LMK risk: HIGH                           │  ← banner + factor bullets
│  Free RAM 12% · Swap 91% used               │    ("Close a background build",
│  Build tasks using 1.6 GB                   │     suggested actions)
├─────────────────────────────────────────────┤
│  RAM        [██████████░░░░] 1.9 / 3.7 GB   │  bar with threshold tick
│  Swap       [████████████░░] 2.3 / 2.5 GB   │
│  Storage    [█████████████░] 2.6 GB free    │
│  free RAM last 5 min  ╭─╮                   │  sparkline + threshold line
│                      ╰─╯  (dip = build peak)│
├─────────────────────────────────────────────┤
│  Processes                                  │
│  This app (PSS)              412 MB          │
│  task_1  gradle (RSS)        1.1 GB  ▓▓▓▓▓▓  │
│  task_3  kotlin-daemon       486 MB  ▓▓▓     │
├─────────────────────────────────────────────┤
│  CPU 34% · Load 2.1 · Thermal MODERATE      │
│  Battery 33% · 38.2°C · discharging −9%/h   │
└─────────────────────────────────────────────┘
```

### Layer 3 — Terminal status line (opt-in)

Settings → Terminal → **"Show resource status line"** (default ON in Terminal, since builds
are the norm there): a one-line monospace strip above the accessory dock, updated every 2 s:

```
RAM 1.9/3.7G · SWAP 0.8/2.5G · CPU 34% · THERMAL MODERATE · DISK 2.6G FREE
```

### Agent-visible (no extra user effort)

- **Stall warnings become evidence-based**: task status appends a metrics line, e.g.
  *"Silence 56s, but task CPU active and free RAM 31% — likely a long compile step; do not
  kill yet"* or *"free RAM 8%, swap 95% — LMK risk HIGH; consider killing smaller tasks."*
  (Directly fixes the misdiagnosis in CS-003/Build #1 of the 2026-12-13 session.)
- **New read-only tool `get_device_metrics`** — agent checks RAM/storage/thermal before
  builds and downloads instead of guessing; also feeds the Phase-1 setup preflight.
- `check-env.sh` output stays as the static, script-level counterpart.

## Settings & toggles

In existing Terminal preferences (`terminal_preferences`): status line on/off, Chat risk chip
on/off, alert threshold (free RAM 15% / 25% / 35%). No new permission prompts. No persistent
notification in v1 (battery/annoyance cost); revisit only if a persistent agent-run
notification already exists to piggyback on.

## Phased implementation

| Phase | Contents | Effort |
|---|---|---|
| 1 | Models + `DeviceMetricsCollector` + `/proc` parsers + unit tests (stat-delta CPU math, meminfo parsing, risk bands) | M |
| 2 | Terminal header chip + status line + `DeviceHealthSheet` (gauges, processes, sparkline) | M |
| 3 | Chat risk chip + per-task RSS in `ActiveTasksStrip` (add `pid` to `TaskSummary`) | S |
| 4 | Agent integration: metrics in stall warnings + `get_device_metrics` tool + prompt rule ("check metrics before builds/downloads") | S |
| 5 | Settings toggles/thresholds, risk-factor copy polish, optional history persistence | S |

## Acceptance & device QA

- Collector unit tests: CPU% from synthetic `/proc/stat` pairs; meminfo parsing; risk-band
  boundaries (free-RAM vs threshold, swap escalation).
- On device during a real build: chip/sheet values match `adb shell dumpsys meminfo
  com.koda.dev`, `cat /proc/meminfo`, and `scripts/check-env.sh` at the same instant;
  sparkline visibly dips as Gradle workers start; thermal label changes under sustained load.
- Overhead check: sampling on/off — no perceptible battery/thermal delta over a 10-min idle
  watch; sampler provably stops when no consumer is registered.
- Agent: stall warning includes the metrics line; agent calls `get_device_metrics` before a
  build in a fresh session without being told the tool name in the prompt.

## Alternatives considered

- **External `top`/`free` in Terminal only** — invisible in Chat, useless to the agent.
- **Persistent notification with RAM%** — always-on cost and notification clutter; in-app
  chips cover the moments that matter (building/chatting).
- **WorkManager-periodic sampling** — 15-min granularity misses build-time dynamics entirely.
- **Sampling from the agent tools only** — no ambient user visibility between runs.

## Open questions

1. Should the Chat risk chip show by default at Moderate, or only High? (Proposal: Moderate+,
   tunable in Settings.)
2. Thermal labels: map `PowerManager` thermal status ints to user words
   (NONE/LIGHT/MODERATE/SEVERE/CRITICAL) — confirm wording during implementation.
3. Persist history across process death (Room) for post-mortem "what happened during that
   build?" — defer to Phase 5; in-memory 5-min ring buffer covers live diagnosis.

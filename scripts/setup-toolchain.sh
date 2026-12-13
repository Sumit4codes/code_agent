#!/usr/bin/env bash
#
# setup-toolchain.sh
#
# Idempotent Android build toolchain provisioning for Koda Dev:
# JDK 21 + Android SDK cmdline-tools (correct layout) + platform 37.2 + build-tools,
# with licenses accepted non-interactively, local.properties written, env persisted.
#
# Designed to be run by the on-device agent OR a human in Terminal:
#   bash scripts/setup-toolchain.sh            # provision (skips anything already present)
#   bash scripts/setup-toolchain.sh --dry-run  # print planned commands, mutate nothing
#   bash scripts/setup-toolchain.sh --sdk=/path/to/sdk
#
# Companion diagnostic: scripts/check-env.sh (use --fix to run this script then re-check).
# Background: docs/ON_DEVICE_BUILD_CASE_STUDY.md (CS-001/CS-002/CS-006/CS-007).

set -u
set -o pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

DRY_RUN=0
SDK_OVERRIDE=""
for arg in "$@"; do
    case "$arg" in
        --dry-run) DRY_RUN=1 ;;
        --sdk=*) SDK_OVERRIDE="${arg#--sdk=}" ;;
        -h|--help)
            echo "Usage: $0 [--dry-run] [--sdk=/path/to/sdk]"
            exit 0
            ;;
        *) echo "Unknown argument: $arg" >&2; exit 2 ;;
    esac
done

PLATFORM="android-37.2"
BUILD_TOOLS="36.0.0"
CMDLINE_TOOLS_BUILD="11076708"
TOTAL_STEPS=7

log() { echo "[setup-toolchain] $*"; }
step() { echo "SETUP_STEP $1/$2 $3"; }
die() { echo "[setup-toolchain] ERROR: $*" >&2; exit 1; }

# Run a command, or only print it in dry-run mode.
run() {
    if [ "$DRY_RUN" = 1 ]; then
        echo "[dry-run] $*"
    else
        log "+ $*"
        "$@"
    fi
}

# Run a shell pipeline string (for `yes | sdkmanager ...`), honoring dry-run.
run_shell() {
    if [ "$DRY_RUN" = 1 ]; then
        echo "[dry-run] $1"
    else
        log "+ $1"
        bash -c "$1"
    fi
}

java_major() {
    local java_bin="$1"
    [ -x "$java_bin" ] || return 1
    local v major
    v="$("$java_bin" -version 2>&1 | awk -F '"' '/version/ {print $2}')"
    major="$(echo "$v" | cut -d'.' -f1)"
    [ "$major" = "1" ] && major="$(echo "$v" | cut -d'.' -f2)"
    echo "$major"
}

find_jdk21() {
    local candidates=()
    [ -n "${JAVA_HOME:-}" ] && candidates+=("$JAVA_HOME")
    command -v java >/dev/null 2>&1 && candidates+=("$(dirname "$(dirname "$(command -v java)")")")
    candidates+=("$HOME/.local/opt/jdk-21" "/opt/jdk-21" "/usr/lib/jvm/java-21-openjdk-arm64" "/usr/lib/jvm/java-21-openjdk-amd64" "/usr/lib/jvm/java-21-openjdk")
    local cand
    for cand in "${candidates[@]}"; do
        if [ -n "$cand" ] && [ "$(java_major "$cand/bin/java" 2>/dev/null || true)" = "21" ]; then
            echo "$cand"
            return 0
        fi
    done
    return 1
}

resolve_sdk_dir() {
    if [ -n "$SDK_OVERRIDE" ]; then echo "$SDK_OVERRIDE"; return; fi
    if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then echo "$ANDROID_HOME"; return; fi
    if [ -n "${ANDROID_SDK_ROOT:-}" ] && [ -d "$ANDROID_SDK_ROOT" ]; then echo "$ANDROID_SDK_ROOT"; return; fi
    if [ -f "$REPO_ROOT/local.properties" ]; then
        local existing
        existing="$(grep -E '^\s*sdk\.dir\s*=' "$REPO_ROOT/local.properties" 2>/dev/null | cut -d'=' -f2- | tr -d ' \r\t' || true)"
        # Only trust sdk.dir if it looks like a real SDK (guards against empty/stale dirs, CS-007).
        if [ -n "$existing" ] && { [ -d "$existing/cmdline-tools" ] || [ -d "$existing/platforms" ]; }; then
            echo "$existing"; return
        fi
        log "Ignoring stale sdk.dir in local.properties: ${existing:-<empty>}"
    fi
    echo "$HOME/Android/Sdk"
}

detect_apt() {
    command -v apt-get >/dev/null 2>&1
}

# ---------------------------------------------------------------------------
step 1 $TOTAL_STEPS "Preflight (arch, disk, existing toolchain)"
ARCH="$(uname -m)"
OS="$(uname -s)"
log "Host: $OS $ARCH (script dir: $SCRIPT_DIR)"
[ "$OS" = "Linux" ] || die "setup-toolchain.sh targets Linux (on-device PRoot Ubuntu or desktop Linux); got $OS."

SDK_DIR="$(resolve_sdk_dir)"
export ANDROID_HOME="$SDK_DIR"
log "Android SDK root: $SDK_DIR"

AVAIL_KB="$(df -P "$HOME" 2>/dev/null | awk 'NR==2 {print $4}' || true)"
if [ -n "${AVAIL_KB:-}" ] && [ "$AVAIL_KB" -lt 3000000 ] 2>/dev/null; then
    log "WARNING: only ~$((AVAIL_KB / 1024)) MB free in $HOME; JDK+SDK downloads need roughly 1-2 GB."
fi

JDK21_DIR="$(find_jdk21 || true)"
if [ -n "$JDK21_DIR" ]; then
    export JAVA_HOME="$JDK21_DIR"
    export PATH="$JAVA_HOME/bin:$PATH"
    log "JDK 21 already present: $JDK21_DIR"
else
    log "JDK 21 not found yet (step 2 will install it)."
fi

# ---------------------------------------------------------------------------
step 2 $TOTAL_STEPS "System packages (unzip, JDK 21)"
NEED_APT=0
command -v unzip >/dev/null 2>&1 || NEED_APT=1
[ -n "$JDK21_DIR" ] || NEED_APT=1
if [ "$NEED_APT" = 1 ]; then
    detect_apt || die "apt-get not found and tools are missing (unzip/JDK 21). Install manually: unzip + openjdk-21-jdk-headless."
    PKGS=""
    command -v unzip >/dev/null 2>&1 || PKGS="$PKGS unzip"
    [ -n "$JDK21_DIR" ] || PKGS="$PKGS openjdk-21-jdk-headless"
    run_shell "export DEBIAN_FRONTEND=noninteractive; apt-get update -y && apt-get install -y $PKGS"
    if [ "$DRY_RUN" = 0 ]; then
        JDK21_DIR="$(find_jdk21 || true)"
        [ -n "$JDK21_DIR" ] || die "JDK 21 still not found after apt install. Check: apt-get install -y openjdk-21-jdk-headless"
        export JAVA_HOME="$JDK21_DIR"
        export PATH="$JAVA_HOME/bin:$PATH"
    fi
fi
run_shell "true # JDK 21 ready at ${JDK21_DIR:-<after install>}"

# ---------------------------------------------------------------------------
step 3 $TOTAL_STEPS "Android cmdline-tools (correct latest/ layout)"
SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"
if [ -x "$SDKMANAGER" ]; then
    log "cmdline-tools already present: $SDKMANAGER"
elif [ -x "$SDK_DIR/cmdline-tools/latest/cmdline-tools/bin/sdkmanager" ]; then
    # Repair the bad-extraction layout from CS-002: latest/cmdline-tools/bin/... -> latest/bin/...
    log "Repairing nested cmdline-tools layout (latest/cmdline-tools -> latest)"
    if [ "$DRY_RUN" = 1 ]; then
        echo "[dry-run] mv $SDK_DIR/cmdline-tools/latest/cmdline-tools/* $SDK_DIR/cmdline-tools/latest/"
    else
        cp -r "$SDK_DIR/cmdline-tools/latest/cmdline-tools/." "$SDK_DIR/cmdline-tools/latest/"
        rm -rf "$SDK_DIR/cmdline-tools/latest/cmdline-tools"
    fi
else
    ZIP_URL="https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_BUILD}_latest.zip"
    TMP_DIR="$(mktemp -d)"
    run_shell "mkdir -p '$SDK_DIR/cmdline-tools'"
    if [ "$DRY_RUN" = 0 ]; then
        if command -v curl >/dev/null 2>&1; then
            curl -fL "$ZIP_URL" -o "$TMP_DIR/cmdline-tools.zip" || die "cmdline-tools download failed: $ZIP_URL"
        elif command -v wget >/dev/null 2>&1; then
            wget -O "$TMP_DIR/cmdline-tools.zip" "$ZIP_URL" || die "cmdline-tools download failed: $ZIP_URL"
        else
            die "Neither curl nor wget found; cannot download cmdline-tools."
        fi
        # The zip contains a top-level cmdline-tools/ dir. Extract to temp, then MOVE it
        # to cmdline-tools/latest (never unzip inside latest/ — see CS-002).
        unzip -q "$TMP_DIR/cmdline-tools.zip" -d "$TMP_DIR/extract" || die "unzip failed (is unzip installed?)"
        [ -x "$TMP_DIR/extract/cmdline-tools/bin/sdkmanager" ] || die "Unexpected zip layout: no cmdline-tools/bin/sdkmanager in download."
        rm -rf "$SDK_DIR/cmdline-tools/latest"
        mv "$TMP_DIR/extract/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"
        rm -rf "$TMP_DIR"
    else
        echo "[dry-run] download $ZIP_URL; unzip to temp; mv cmdline-tools -> $SDK_DIR/cmdline-tools/latest"
    fi
fi
if [ "$DRY_RUN" = 0 ]; then
    [ -x "$SDKMANAGER" ] || die "sdkmanager missing after cmdline-tools setup: $SDKMANAGER"
    run_shell "chmod +x '$SDKMANAGER'"
fi
run_shell "true # sdkmanager ready at $SDKMANAGER"

# ---------------------------------------------------------------------------
step 4 $TOTAL_STEPS "Accept SDK licenses"
if [ "$DRY_RUN" = 0 ] && [ -f "$SDK_DIR/licenses/android-sdk-license" ]; then
    log "SDK license already accepted."
else
    # `yes |` so sdkmanager can never stall on an interactive prompt (CS-003).
    run_shell "yes | '$SDKMANAGER' --sdk_root='$SDK_DIR' --licenses >/dev/null 2>&1 || true"
fi

# ---------------------------------------------------------------------------
step 5 $TOTAL_STEPS "Install platform + build-tools"
if [ "$DRY_RUN" = 0 ] && [ -f "$SDK_DIR/platforms/$PLATFORM/android.jar" ]; then
    log "Platform $PLATFORM already installed."
else
    run_shell "yes | '$SDKMANAGER' --sdk_root='$SDK_DIR' 'platforms;$PLATFORM' || true"
fi
if [ "$DRY_RUN" = 0 ] && [ -f "$SDK_DIR/build-tools/$BUILD_TOOLS/aapt2" ]; then
    log "build-tools $BUILD_TOOLS already installed."
else
    # License prompts are pre-accepted in step 4 (and `yes |` guards anyway); output is
    # deliberately NOT piped to tail so progress streams live and stalls are detectable.
    run_shell "yes | '$SDKMANAGER' --sdk_root='$SDK_DIR' 'build-tools;$BUILD_TOOLS' || true"
fi
if [ "$DRY_RUN" = 0 ]; then
    [ -f "$SDK_DIR/platforms/$PLATFORM/android.jar" ] || die "Platform $PLATFORM missing after sdkmanager install."
fi

# ---------------------------------------------------------------------------
step 6 $TOTAL_STEPS "Persist state (local.properties, aapt2 +x, shell profile)"
LOCAL_PROPS="$REPO_ROOT/local.properties"
if [ "$DRY_RUN" = 1 ]; then
    echo "[dry-run] write sdk.dir=$SDK_DIR to $LOCAL_PROPS; chmod +x bundled aapt2; persist JAVA_HOME/ANDROID_HOME in ~/.bashrc"
else
    if [ -f "$LOCAL_PROPS" ]; then
        TMP_PROPS="$(mktemp)"
        grep -v '^[[:space:]]*sdk\.dir[[:space:]]*=' "$LOCAL_PROPS" > "$TMP_PROPS" || true
        echo "sdk.dir=$SDK_DIR" >> "$TMP_PROPS"
        mv "$TMP_PROPS" "$LOCAL_PROPS"
    else
        echo "sdk.dir=$SDK_DIR" > "$LOCAL_PROPS"
    fi
    log "Wrote sdk.dir=$SDK_DIR to local.properties"

    if [ -f "$REPO_ROOT/tools/bin/arm64-v8a/aapt2" ]; then
        chmod +x "$REPO_ROOT/tools/bin/arm64-v8a/aapt2" 2>/dev/null || true
        log "Ensured bundled ARM64 aapt2 is executable."
    fi

    # Persist env for future shells (guarded block; safe to re-run).
    touch "$HOME/.bashrc"
    TMP_RC="$(mktemp)"
    sed '/# >>> koda-dev toolchain >>>/,/# <<< koda-dev toolchain <<</d' "$HOME/.bashrc" > "$TMP_RC" || true
    {
        echo "# >>> koda-dev toolchain >>>"
        echo "export JAVA_HOME=${JAVA_HOME:-$JDK21_DIR}"
        echo "export ANDROID_HOME=$SDK_DIR"
        echo "# <<< koda-dev toolchain <<<"
    } >> "$TMP_RC"
    mv "$TMP_RC" "$HOME/.bashrc"
    log "Persisted JAVA_HOME/ANDROID_HOME in ~/.bashrc"
fi

# ---------------------------------------------------------------------------
step 7 $TOTAL_STEPS "Verify (check-env.sh)"
if [ "$DRY_RUN" = 1 ]; then
    echo "[dry-run] would run: bash $REPO_ROOT/scripts/check-env.sh"
    log "Dry run complete; nothing was modified."
    exit 0
fi
if [ -f "$REPO_ROOT/scripts/check-env.sh" ]; then
    bash "$REPO_ROOT/scripts/check-env.sh" || die "check-env.sh still failing after toolchain setup (see output above)."
else
    log "check-env.sh not found at $REPO_ROOT/scripts/ — skipping verification."
fi
log "Toolchain setup complete. JAVA_HOME=${JAVA_HOME:-} ANDROID_HOME=$SDK_DIR"
echo "SETUP_TOOLCHAIN_DONE sdk=$SDK_DIR java_home=${JAVA_HOME:-}"

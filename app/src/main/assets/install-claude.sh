# Claudedroid: installs Claude Code in the background. The install screen
# (ClaudedroidInstaller.java) runs it with "bash -l", which also runs the second
# stage of the Termux bootstrap. The app reads this output for the progress bar.

# Pinned installer commit: what runs does not change unless we update it.
INSTALLER_URL="https://raw.githubusercontent.com/ferrumclaudepilgrim/claude-code-android/ac6a960f0fea00f09c011c63f2f3ce82742f9edd/install.sh"
STATE_DIR="$HOME/.claudedroid"

mkdir -p "$STATE_DIR"
rm -f "$STATE_DIR/installed"

# Same as the Termux login script: termux-exec fixes shebangs (#!/usr/bin/env ...).
if [ -f "$PREFIX/lib/libtermux-exec-ld-preload.so" ]; then
    export LD_PRELOAD="$PREFIX/lib/libtermux-exec-ld-preload.so"
elif [ -f "$PREFIX/lib/libtermux-exec.so" ]; then
    export LD_PRELOAD="$PREFIX/lib/libtermux-exec.so"
fi

# An installation cancelled in the middle can leave packages half configured: apt refuses to go on.
dpkg --force-confnew --configure -a </dev/null >/dev/null 2>&1

echo "[claudedroid] downloading the installer"
command -v curl >/dev/null 2>&1 || apt-get install -y curl || exit 1
curl -fsSL --retry 3 "$INSTALLER_URL" -o "$STATE_DIR/install.sh" || exit 1

# Answer "no" to both optional extras: install only what is needed.
printf 'n\nn\n' | bash "$STATE_DIR/install.sh" || exit $?

touch "$STATE_DIR/installed"
echo "[claudedroid] done"

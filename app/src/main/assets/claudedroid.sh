# Claudedroid: opens Claude Code as soon as a session starts.
# The app rewrites this file on every start ($PREFIX/etc/profile.d/claudedroid.sh).
# Installation is done by the app's entry screen (assets/install-claude.sh).
#
# - When you exit claude (/exit) you get a regular shell.
# - To stop opening claude automatically:  touch ~/.claudedroid/no-autostart
# - New sessions start in the folder of the project open in the chat
#   (~/.claudedroid/current-dir, written by the app).

# Only in interactive sessions, and only once (CLAUDEDROID_ACTIVE keeps the
# shells that claude opens from launching it again).
if [ -z "$CLAUDEDROID_ACTIVE" ] && [ -t 0 ] && [ -t 1 ]; then
    if [ -f "$HOME/.claudedroid/current-dir" ]; then
        claudedroid_dir=$(cat "$HOME/.claudedroid/current-dir")
        case "$claudedroid_dir" in "~"*) claudedroid_dir="$HOME${claudedroid_dir#\~}" ;; esac
        [ -d "$claudedroid_dir" ] && cd "$claudedroid_dir"
        unset claudedroid_dir
    fi
fi
if [ -z "$CLAUDEDROID_ACTIVE" ] && [ -t 0 ] && [ -t 1 ] \
    && [ ! -f "$HOME/.claudedroid/no-autostart" ]; then
    export CLAUDEDROID_ACTIVE=1
    if command -v claude >/dev/null 2>&1; then
        # Clean screen (scrollback included): show only Claude.
        printf '\033[H\033[2J\033[3J'
        claude
    else
        echo "Claude Code is not installed. Claudedroid's chat offers to install it: tap Install Claude Code there."
    fi
fi

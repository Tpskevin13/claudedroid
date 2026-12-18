# Claudedroid: abre Claude Code apenas se inicia una sesión.
# La app reescribe este archivo en cada arranque ($PREFIX/etc/profile.d/claudedroid.sh).
# La instalación la hace la pantalla de inicio de la app (assets/install-claude.sh).
#
# - Al salir de claude (/exit) quedás en una terminal normal.
# - Para no abrir claude automáticamente:  touch ~/.claudedroid/no-autostart

# Solo en sesiones interactivas y una vez (CLAUDEDROID_ACTIVE evita que los
# shells que abre claude vuelvan a lanzarlo).
if [ -z "$CLAUDEDROID_ACTIVE" ] && [ -t 0 ] && [ -t 1 ] \
    && [ ! -f "$HOME/.claudedroid/no-autostart" ]; then
    export CLAUDEDROID_ACTIVE=1
    if command -v claude >/dev/null 2>&1; then
        # Pantalla limpia (incluido el historial): que se vea solo Claude.
        printf '\033[H\033[2J\033[3J'
        claude
    else
        echo "Claude Code no está instalado. Cerrá Claudedroid y volvé a abrirlo para instalarlo."
    fi
fi

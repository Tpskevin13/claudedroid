# Claudedroid: abre Claude Code apenas se inicia una sesión.
# La app reescribe este archivo en cada arranque ($PREFIX/etc/profile.d/claudedroid.sh).
#
# - Primera vez: instala Claude Code con el instalador de
#   https://github.com/ferrumclaudepilgrim/claude-code-android (solo lo mínimo:
#   responde "no" a las herramientas de desarrollo y a Termux:API).
# - Al salir de claude (/exit) quedás en una terminal normal.
# - Para no abrir claude automáticamente:  touch ~/.claudedroid/no-autostart

# Commit fijo del instalador: lo que se ejecuta no cambia sin que lo actualicemos.
CLAUDEDROID_INSTALLER_URL="https://raw.githubusercontent.com/ferrumclaudepilgrim/claude-code-android/ac6a960f0fea00f09c011c63f2f3ce82742f9edd/install.sh"

claudedroid_install() {
    mkdir -p "$HOME/.claudedroid"
    echo "Claudedroid: primera vez. Instalando Claude Code (5-10 minutos)..."
    command -v curl >/dev/null 2>&1 || apt-get install -y curl
    if curl -fsSL "$CLAUDEDROID_INSTALLER_URL" -o "$HOME/.claudedroid/install.sh" \
        && printf 'n\nn\n' | bash "$HOME/.claudedroid/install.sh"; then
        hash -r
        return 0
    fi
    echo
    echo "Claudedroid: la instalación falló. Revisá tu conexión y reintentá con:"
    echo "  claudedroid_install"
    return 1
}

# Solo en sesiones interactivas y una vez (CLAUDEDROID_ACTIVE evita que los
# shells que abre claude vuelvan a lanzarlo).
if [ -z "$CLAUDEDROID_ACTIVE" ] && [ -t 0 ] && [ -t 1 ] \
    && [ ! -f "$HOME/.claudedroid/no-autostart" ]; then
    export CLAUDEDROID_ACTIVE=1
    if command -v claude >/dev/null 2>&1 || claudedroid_install; then
        claude
    fi
fi

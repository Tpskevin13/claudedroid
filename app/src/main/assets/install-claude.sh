# Claudedroid: instala Claude Code en segundo plano. Lo ejecuta la pantalla de
# instalación (ClaudedroidInstaller.java) con "bash -l", que también corre la
# segunda etapa del bootstrap de Termux. La app lee esta salida para la barra de progreso.

# Commit fijo del instalador: lo que se ejecuta no cambia sin que lo actualicemos.
INSTALLER_URL="https://raw.githubusercontent.com/ferrumclaudepilgrim/claude-code-android/ac6a960f0fea00f09c011c63f2f3ce82742f9edd/install.sh"
STATE_DIR="$HOME/.claudedroid"

mkdir -p "$STATE_DIR"
rm -f "$STATE_DIR/installed"

# Igual que el script login de Termux: termux-exec arregla los shebangs (#!/usr/bin/env ...).
if [ -f "$PREFIX/lib/libtermux-exec-ld-preload.so" ]; then
    export LD_PRELOAD="$PREFIX/lib/libtermux-exec-ld-preload.so"
elif [ -f "$PREFIX/lib/libtermux-exec.so" ]; then
    export LD_PRELOAD="$PREFIX/lib/libtermux-exec.so"
fi

echo "[claudedroid] descargando el instalador"
command -v curl >/dev/null 2>&1 || apt-get install -y curl || exit 1
curl -fsSL --retry 3 "$INSTALLER_URL" -o "$STATE_DIR/install.sh" || exit 1

# Responde "no" a los dos extras opcionales: solo se instala lo necesario.
printf 'n\nn\n' | bash "$STATE_DIR/install.sh" || exit $?

touch "$STATE_DIR/installed"
echo "[claudedroid] listo"

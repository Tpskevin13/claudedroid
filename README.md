<p align="center">
  <img src="art/logo.png" alt="Logo de Claudedroid" width="120">
</p>

<h1 align="center">Claudedroid</h1>

<p align="center">Una app Android que abre directo en <strong>Claude Code</strong>: sin entrar a una terminal, sin comandos.</p>

## Qué es

Claudedroid es un fork de [Termux](https://github.com/termux/termux-app) con otro nombre, otro ícono y
**su propio id (`com.claudedroid`)**: podés tenerlo instalado junto a Termux. Al abrir la app:

1. **Pide permisos**: almacenamiento (crea `~/storage`), micrófono (modo voz de Claude) y quitar la
   optimización de batería (para que Android no corte sesiones largas).
2. **La primera vez** muestra el logo y una barra de porcentaje mientras instala Claude Code por detrás, con el instalador de
   [ferrumclaudepilgrim/claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (Path A, nativo).
   Instala **solo lo necesario**: responde "no" a las herramientas de desarrollo opcionales y a Termux:API.
3. **Siempre** arranca con la pantalla limpia y solo `claude`. Al salir (`/exit`) quedás en una terminal normal.

## Requisitos

- Teléfono de 64 bits (`aarch64`) con Android 8 o superior.
- Cuenta de Claude (suscripción o Console/API): la primera vez `claude` te pide iniciar sesión.
- Si instalaste la v0.1.0, desinstalala: usaba el id `com.termux` (Termux en sí no hace falta tocarlo).

## Cómo convive con Termux

Los paquetes de Termux traen la ruta `/data/data/com.termux` grabada adentro. Claudedroid guarda todo en
`/data/data/com.claudedroid` y abre cada sesión dentro de [proot](https://github.com/termux/proot), que hace ver
esa carpeta en la ruta que esperan los paquetes. Así `pkg`, `apt` y el instalador funcionan sin recompilar nada.
El costo es algo de lentitud extra en comandos que hacen muchas llamadas al sistema.

proot y sus dos librerías salen del repo oficial de Termux (`scripts/fetch_proot.py` los baja y verifica el SHA256).

## Instalar

Descargá el APK de la pestaña **Actions** (último build → artefacto `claudedroid_...`) o compilalo:

```bash
./gradlew assembleDebug
# APK en app/build/outputs/apk/debug/
```

Hace falta JDK 17+, el Android SDK (API 36) y el NDK que pide `gradle.properties`.

## Qué cambia respecto a Termux

| Archivo | Cambio |
| --- | --- |
| `ClaudedroidInstallActivity.java`, `ClaudedroidInstaller.java` | Pantalla de entrada: instala con barra de progreso y abre la terminal |
| `app/src/main/assets/install-claude.sh` | Instala Claude Code en segundo plano (log en `~/.claudedroid/install.log`) |
| `app/src/main/assets/claudedroid.sh` | Limpia la pantalla y abre Claude Code en cada sesión |
| `app/src/main/java/com/termux/app/ClaudedroidSetup.java` | Copia ese script a `$PREFIX/etc/profile.d/` e instala proot desde `assets/proot/` |
| `termux-shared/.../shell/ClaudedroidProot.java` | Envuelve cada sesión en proot |
| `app/src/main/java/com/termux/app/ClaudedroidPermissions.java` | Pide los permisos al abrir la app |
| `TermuxConstants.java`, `app/build.gradle` | Id `com.claudedroid`, solo arm64 |
| `app/src/main/java/com/termux/app/TermuxInstaller.java` | Llama a `ClaudedroidSetup` cuando el sistema base está listo |
| `res/drawable/ic_foreground.xml`, `mipmap-*` | Logo naranja (`scripts/make_icons.py` regenera los PNG) |
| `strings.xml`, `app/build.gradle` | Nombre de la app: Claudedroid |

## Uso

- **No abrir Claude automáticamente:** `touch ~/.claudedroid/no-autostart` (borralo para volver).
- **Reintentar la instalación** si falló (por ejemplo, sin internet): tocá **Reintentar** en la pantalla de instalación. El detalle queda en `~/.claudedroid/install.log`.
- **Actualizar Claude Code:** el launcher del instalador lo revisa una vez por día; para forzarlo, `claude --update-now`.

## Seguridad

Claude Code es un agente que ejecuta comandos en tu teléfono. Leé la
[sección de seguridad](https://github.com/ferrumclaudepilgrim/claude-code-android#security-on-a-personal-phone)
del proyecto original antes de darle más permisos (almacenamiento, Termux:API, ADB).

## Licencia y créditos

- Basado en [termux-app](https://github.com/termux/termux-app), licencia GPLv3: ver [LICENSE.md](LICENSE.md)
  y el README original en [README-termux.md](README-termux.md).
- Instalador de Claude Code: [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (MIT).
- Proyecto no oficial: no está afiliado a Anthropic ni a Termux. Claude y Claude Code son marcas de Anthropic.

<p align="center">
  <img src="art/logo.png" alt="Logo de Claudedroid" width="120">
</p>

<h1 align="center">Claudedroid</h1>

<p align="center">Una app Android que abre directo en <strong>Claude Code</strong>: sin entrar a una terminal, sin comandos.</p>

## Qué es

Claudedroid es un fork de [Termux](https://github.com/termux/termux-app) con otro nombre y otro ícono. Al abrir la app:

1. **La primera vez** instala Claude Code solo, con el instalador de
   [ferrumclaudepilgrim/claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (Path A, nativo).
   Instala **solo lo necesario**: responde "no" a las herramientas de desarrollo opcionales y a Termux:API.
2. **Siempre** arranca dentro de `claude`. Al salir (`/exit`) quedás en una terminal normal.

## Requisitos

- Teléfono de 64 bits (`aarch64`) con Android 8 o superior.
- Cuenta de Claude (suscripción o Console/API): la primera vez `claude` te pide iniciar sesión.
- **Desinstalar Termux antes**: Claudedroid usa el mismo id interno (`com.termux`), porque todos los
  paquetes de Termux están compilados para la ruta `/data/data/com.termux`. Por eso no pueden convivir.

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
| `app/src/main/assets/claudedroid.sh` | Script que instala y abre Claude Code en cada sesión |
| `app/src/main/java/com/termux/app/ClaudedroidSetup.java` | Copia ese script a `$PREFIX/etc/profile.d/` al arrancar |
| `app/src/main/java/com/termux/app/TermuxInstaller.java` | Llama a `ClaudedroidSetup` cuando el sistema base está listo |
| `res/drawable/ic_foreground.xml`, `mipmap-*` | Logo naranja (`scripts/make_icons.py` regenera los PNG) |
| `strings.xml`, `app/build.gradle` | Nombre de la app: Claudedroid |

## Uso

- **No abrir Claude automáticamente:** `touch ~/.claudedroid/no-autostart` (borralo para volver).
- **Reintentar la instalación** si falló (por ejemplo, sin internet): cerrá y abrí la app, o ejecutá `claudedroid_install`.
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

[English](../../ARCHITECTURE.md) · **Español** · [中文](../zh/ARCHITECTURE.md)

# Cómo funciona Claudedroid

Claudedroid es un fork de [Termux](https://github.com/termux/termux-app). Lo que agrega está en
`app/src/main/java/com/termux/app/`, en las clases cuyo nombre empieza con `Claudedroid`. Cada una empieza con un
comentario (en inglés) que la explica con más detalle que esta página.

## Desde abrir la app hasta una respuesta

1. `ClaudedroidInstallActivity` es la pantalla de entrada. La primera vez abre la configuración inicial, y cuando todo está listo, el chat.
2. `ClaudedroidChat` inicia Claude Code con `claude -p` en modo stream-json, el protocolo del Claude Agent SDK, y convierte
   cada línea JSON en algo para mostrar: texto, una llamada a una herramienta, un resultado.
3. Cuando Claude necesita permiso, llega un pedido `can_use_tool`. Espera un **Permitir** o un **Rechazar**, desde el chat, la
   notificación o el widget.
4. `ClaudedroidChatService` mantiene viva la app hasta que termina la respuesta, también con la pantalla apagada.

## Al lado de Termux

Los paquetes de Termux llevan incorporada la ruta `/data/data/com.termux`. Claudedroid guarda todo en
`/data/data/com.claudedroid` e inicia cada sesión dentro de [proot](https://github.com/termux/proot), que muestra
esa carpeta en la ruta que esperan los paquetes. Así `pkg`, `apt` y el instalador funcionan sin recompilar nada.
El costo es algo de lentitud extra en los comandos que hacen muchas llamadas al sistema.

proot y sus dos bibliotecas vienen de los paquetes oficiales de Termux. No se guardan en este repositorio: la compilación
los descarga (tarea de Gradle `downloadProot`), compara cada uno con un SHA-256 fijo y los pone en el APK.
`scripts/fetch_proot.py` muestra las versiones y los SHA-256 actuales para actualizar esa lista.

## Clases

Los nombres van sin el prefijo `Claudedroid`: `Chat` es `ClaudedroidChat.java`.

### Instalación y primer uso

| Clase | Qué hace |
| --- | --- |
| `InstallActivity` | Pantalla de entrada, con la barra de progreso mientras se instala Claude Code |
| `Installer`, `InstallService` | Instalan el sistema base y Claude Code, también cuando el usuario sale de la app |
| `Setup` | Copia lo que necesita cada sesión: los scripts de `assets/` y proot |
| `SetupActivity` | Pasos del primer uso: tema, inicio de sesión y herramientas |
| `Login` | Inicia sesión con `claude auth login` en segundo plano, o con una API key |
| `Tools` | Herramientas opcionales (Git, Python, Node.js…), instaladas con `apt-get` |
| `Permissions` | Pide los permisos de almacenamiento, micrófono y batería |
| `Tutorial`, `News` | El recorrido de la primera vez, y las novedades después de una actualización |

### Chat

| Clase | Qué hace |
| --- | --- |
| `Chat` | La conversación con Claude Code. La que está en pantalla, y hasta dos más que siguen solas, cada una con su propio proceso |
| `Chats` | Los chats guardados en archivos: el abierto en `~/.claudedroid/chat.json`, los anteriores y archivados en `~/.claudedroid/history` |
| `Ready`, `InstallProblem` | Si Claude Code se puede instalar en este celular, y por qué falló una instalación, en palabras simples |
| `ChatItems` | Cómo se escriben los mensajes de un chat en su archivo, y cómo se vuelven a leer |
| `Todos` | La lista de tareas de Claude en un chat |
| `Models`, `ModelSheets` | Los modelos, niveles de esfuerzo y comandos que ofrece Claude Code, y los paneles para elegir. Cada chat guarda los suyos; los de Configuración son para los chats nuevos |
| `Agents`, `AgentsPanel` | Los agentes que trabajan para un chat (los mensajes `task_…` de Claude Code, también el equipo de un flujo de Ultracode), y el panel que los muestra |
| `Improve` | «Mejorar mi mensaje»: el modelo más chico lo escribe de nuevo, aparte del chat y sin herramientas |
| `Plan` | Cuánto se usó de los límites de 5 horas y semanal del plan, según lo dice Claude Code con cada respuesta |
| `ChatActivity` | La pantalla del chat. Sus partes son las cinco siguientes, que comparten `ChatPart` |
| `ChatMessages` | Los mensajes, las tarjetas de permisos y preguntas, y el menú de cada mensaje |
| `ChatMenu` | El menú lateral: proyectos, archivos y todos los chats con su buscador, también por proyecto y por fecha |
| `ChatPanel` | El panel de la sesión: carpeta, Git, instrucciones, servidores MCP, enlaces y control del celular |
| `ChatStatus` | Lo que está encima del cuadro de mensaje: tareas, mensajes en cola, contexto, límites del plan, agentes y comandos en segundo plano |
| `ChatAttachments`, `ChatCommands` | Lo que va con el mensaje o dentro de su cuadro: imágenes y archivos, mensajes guardados y comandos con barra |
| `ChatShare` | Lo que comparte otra app, con qué hacer con eso: resumir, traducir, explicar o guardar |
| `ChatExport` | Un chat como documento Markdown |
| `ToolText`, `ToolDetail`, `TaskOutput` | Qué hace una herramienta en pocas palabras, qué hizo (ediciones como diff, comandos con su salida) y la salida en vivo de un comando en ejecución |
| `ChatSearch` | Busca palabras en el chat abierto |
| `Changes` | Los archivos que Claude creó o editó en un chat, según lo que dicen sus herramientas |
| `Skills` | Las skills y los agentes de Claude Code: sus archivos, y la pantalla para verlos, crearlos y borrarlos |
| `Snippets` | Mensajes guardados, con espacios para completar |
| `FileLinks` | Nombres de archivo en los mensajes que se abren con un toque |
| `Images` | Imágenes de la cámara, la galería u otra app, reducidas en `~/.claudedroid/attachments` |
| `VoiceInput`, `Speech`, `HandsFree` | Dictado, respuestas leídas en voz alta, y las dos cosas juntas como conversación por voz |
| `Options` | Tamaño del texto, Enter para enviar y otras opciones |
| `Instructions`, `Profile` | El `CLAUDE.md` del proyecto, y el perfil que Claude lee en todos los chats |
| `Mcp` | Servidores MCP agregados por el usuario |
| `Sheet`, `Dots`, `ScrollView` | Piezas de la pantalla: el panel que sale de abajo, los puntos de "escribiendo" y la lista de mensajes |

### Proyectos y archivos

| Clase | Qué hace |
| --- | --- |
| `Projects` | Una carpeta y sus propios chats para cada proyecto |
| `Templates`, `Clone` | Proyectos nuevos con sus primeros archivos (`assets/templates`), o desde un repositorio de GitHub |
| `Files` | Explorador de los archivos del proyecto |
| `EditorActivity`, `Code` | Editor de esos archivos, y los colores del código |
| `Git`, `GitActivity` | Git sin la terminal: cambios, commit, push, pull, ramas e historial |
| `Issues`, `IssuesActivity` | Pull requests e issues del repositorio del proyecto, mediante `gh` |
| `WebActivity` | Las páginas y los servidores locales que hace Claude, dentro de la app. También la vista previa de archivos |
| `Pdf`, `Csv` | En esa vista previa: las páginas de un PDF, y una tabla guardada como texto (`.csv`, `.tsv`) |
| `Rules` | Modo seguro: lo que Claude no puede hacer nunca en un proyecto, como reglas `deny` para Claude Code (`--settings`, donde también va Ultracode) |
| `Storage` | La carpeta "Claudedroid" en el almacenamiento compartido del celular |
| `GitHub` | Inicio de sesión de GitHub para `git` y `gh` |

### Fuera de la app

| Clase | Qué hace |
| --- | --- |
| `ChatService` | Mantiene a Claude trabajando en segundo plano |
| `Notifications`, `ChatReceiver` | Las notificaciones, y sus botones para permitir, denegar o responder |
| `Widget`, `QuickAskActivity` | El widget de la pantalla de inicio, y su panel para preguntar sin abrir la app |
| `AskActivity` | "Preguntar a Claude" en el menú del texto seleccionado, y el asistente del celular |
| `TileService` | Botón de los ajustes rápidos que abre un chat nuevo |
| `Shortcuts` | Íconos en la pantalla de inicio que abren un proyecto o un chat |
| `Schedule`, `ScheduleSheet` | Las tareas programadas: la lista con su alarma, y cómo se ve en Configuración |
| `ScheduleService`, `ScheduleReceiver` | Ejecutar una tarea, y volver a poner la alarma después de un reinicio |
| `Triggers`, `TriggerJob` | Tareas que esperan el cargador, el Wi-Fi o un archivo nuevo en lugar de una hora |

### Otros dispositivos

| Clase | Qué hace |
| --- | --- |
| `WebLink`, `WebState` | Los chats en cualquier navegador, mediante un túnel de Cloudflare, y el chat tal como lo lee esa página. La página es `assets/claudedroid_web.html` |
| `Remote`, `RemoteChats` | El Remote Control de Claude Code, y sus conversaciones como chats de la app |
| `Pc`, `PcActivity` | "Usar desde la compu": el celular como servidor MCP para el Claude de la computadora |

### Control del celular y comandos del sistema

| Clase | Qué hace |
| --- | --- |
| `Phone`, `PhoneService` | Herramientas para ver la pantalla, tocar y escribir: el servidor MCP local, y el servicio de accesibilidad que lo hace |
| `Device` | Lo que hace el mismo servidor sin la pantalla: batería, portapapeles, compartir un archivo y poner una alarma |
| `Power`, `PowerService` | Comandos con root o Shizuku. El usuario aprueba cada uno |

### Copias

| Clase | Qué hace |
| --- | --- |
| `Drive`, `DriveApi`, `DrivePage` | Copia de todo en la carpeta oculta de la app en el Google Drive del usuario |
| `DriveJob`, `DriveService` | La copia diaria, y el servicio que guarda o recupera una copia |
| `Vault` | Cierra una copia con contraseña (AES-256, HMAC-SHA256, PBKDF2) |
| `Backup`, `BackupPage` | Copia en un archivo, sin sesiones ni claves: un `.zip`, o un `.cdvault` cerrado por `Vault` |

### Configuración

| Clase | Qué hace |
| --- | --- |
| `SettingsActivity` | La pantalla de configuración |
| `Theme`, `Style` | Los ocho temas, también en la terminal y en Claude Code, y los colores propios del usuario (`~/.claudedroid/style.json`) |
| `Locale` | El idioma: inglés, español, portugués o chino simplificado. Su comentario dice qué tocar para agregar uno |
| `Usage`, `UsageActivity`, `UsageChart` | Tokens y costo por día y por proyecto, guardados en `~/.claudedroid/usage.json`, y el límite diario |
| `Limits` | Cuánta RAM y CPU puede usar Claude Code |
| `Security`, `LockActivity` | Bloqueo con la huella o el PIN del celular, y opciones de privacidad |
| `ClaudeSettings` | Editor de `~/.claude/settings.json` |
| `Updater`, `UpdateJob` | Actualizaciones de la app desde GitHub, comprobadas con SHA-256 |
| `Diagnostics`, `DiagnosticsActivity` | Comprueba lo que necesita Claude, y dice por qué se cortó una respuesta |
| `Report` | Reporte de un problema para GitHub, sin los datos privados |

### Videos, sonidos e imágenes

| Clase | Qué hace |
| --- | --- |
| `VideoActivity` | "¿Qué video querés?": manda el pedido a un chat nuevo, y muestra los videos ya hechos |
| `Video` | Instala la skill `claudedroid-video` y los paquetes que necesita (FFmpeg, Python, NumPy, Pillow) |
| `MediaActivity`, `ZoomView` | El reproductor |
| `MediaCard` | La tarjeta de un video, un sonido o una imagen en un mensaje |
| `QuickEdit` | Cambios hechos con FFmpeg, sin Claude |
| `MediaTools` | El servidor MCP `media`: Claude mira un video, mide un archivo o convierte texto en voz |
| `Voices` | Las voces del celular para la narración, y la que eligió el usuario escuchándolas |
| `Media` | Lo que comparten las demás: tipos de archivo, fotogramas, portadas, la lista de videos recientes |

### Usadas por las demás

| Clase | Qué hace |
| --- | --- |
| `Process` | Inicia un programa de Termux sin terminal, dentro de proot |
| `Text` | Busca sin distinguir mayúsculas ni acentos |
| `Screen`, `Views` | Base de las pantallas hechas en código (Git, editor, uso), y las piezas chicas que comparten |

## Otros archivos

| Archivo | Qué es |
| --- | --- |
| `app/src/main/assets/install-claude.sh` | Instala Claude Code con [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android). Su registro es `~/.claudedroid/install.log`. Para usar uno más nuevo, cambiá el commit acá y `INSTALLER_VERSION` en `ClaudedroidInstaller`: la app se lo ofrece a quienes tienen uno anterior |
| `app/src/main/assets/video/` | La skill que le enseña a Claude a hacer videos, y su programa `video.py`, que los hace a partir de un archivo JSON |
| `app/src/main/assets/claudedroid.sh` | Abre Claude Code en cada sesión de la terminal |
| `app/src/main/res/values*/claudedroid_strings.xml` | Los textos de la app en inglés, español (`values-es`), portugués (`values-pt`) y chino (`values-zh`). `ClaudedroidLocaleTest` comprueba que no falte ninguno, y `ClaudedroidScreensTest` abre las pantallas en cada idioma y en cada tema |
| `app/src/main/res/values/claudedroid_styles.xml` | Los temas |
| `termux-shared/src/main/java/com/termux/shared/termux/shell/ClaudedroidProot.java` | Pone cada sesión dentro de proot, sin `ANDROID_ROOT` (Claude Code se cierra con ella) |
| `scripts/make_icons.py` | Hace los PNG del ícono |

Cambiado en los archivos propios de Termux: `TermuxConstants.java` y `app/build.gradle` (el id `com.claudedroid`, solo arm64, nombres
de versión cortos), y `TermuxInstaller.java` (informa su progreso y llama a `ClaudedroidSetup`).

## Página web

`docs/` es la [página web](https://tpskevin13.github.io/claudedroid/es/): HTML simple sin paso de compilación, publicada con GitHub Pages.
Cada página existe en inglés (`docs/`), español (`docs/es/`), portugués (`docs/pt/`) y chino (`docs/zh/`), así que un cambio va
en las cuatro. Las páginas en inglés abren la del idioma del navegador, y quedan en inglés para cualquier otro idioma. Cada una
nombra los botones como los muestra la app en ese idioma (`claudedroid_strings.xml`). Las capturas están en inglés y español.
El estilo, el script y las imágenes son compartidos, en `docs/assets/`. La versión, el tamaño y el SHA-256 salen de la última
versión publicada en GitHub.
`wiki.html` explica cada parte de la app en una sola página, y enlaza a las guías paso a paso de la
[wiki de GitHub](https://github.com/Tpskevin13/claudedroid/wiki/Inicio).
`art/card.html` hace la imagen que se ve al compartir un enlace a la página.

## Traducciones

`translations/` tiene este documento, el README, CONTRIBUTING y SECURITY en español (`es/`) y chino (`zh/`). Los originales en inglés
están en la raíz, y un cambio en uno va también en sus traducciones. En portugués (`pt/`) está
solo el README.

<p align="center">
  <img src="art/logo.png" alt="Claudedroid logo" width="120">
</p>

<h1 align="center">Claudedroid</h1>

<p align="center">An Android app that opens straight into <strong>Claude Code</strong>: no terminal setup, no commands.</p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://img.shields.io/github/v/release/Tpskevin13/claudedroid?color=D97757&label=release" alt="Latest release"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/releases"><img src="https://img.shields.io/github/downloads/Tpskevin13/claudedroid/total?color=D97757" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white" alt="Android 8+">
  <a href="LICENSE.md"><img src="https://img.shields.io/badge/license-GPLv3-blue" alt="License GPLv3"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/stargazers"><img src="https://img.shields.io/github/stars/Tpskevin13/claudedroid?style=flat&color=yellow" alt="Stars"></a>
  <a href="https://ko-fi.com/kevindibella"><img src="https://img.shields.io/badge/Ko--fi-support-FF5E5B?logo=ko-fi&logoColor=white" alt="Support on Ko-fi"></a>
</p>

<p align="center"><a href="https://tpskevin13.github.io/claudedroid/"><strong>Installation guide</strong></a> · <a href="../../releases/latest">Download</a></p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80"></a>
  <a href="https://f-droid.org/packages/com.claudedroid/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="80"></a>
</p>
<p align="center"><sub>F-Droid: submitted, waiting for review. The link works once it is accepted.</sub></p>

> **Coming from v2.1 or older?** Uninstall it first. From v2.2 the app is signed with its own key, and Android
> does not install it over the old one. Uninstalling deletes your chats, your login and the files in Claudedroid's
> home folder (projects in shared storage stay), so export or copy what you want to keep before.

## What it is

Claudedroid is a fork of [Termux](https://github.com/termux/termux-app) with its own name, icon and
**its own app id (`com.claudedroid`)**, so it can be installed next to Termux. When you open it:

1. **The first time**, a short setup: pick the language (English or Spanish), choose whether to install Claude Code (nothing is downloaded before you say yes; you can cancel the download, or choose **Not now**, and use the rest of the app; the chat then offers to install it), pick a theme (Dark, Black, Light, Midnight, or the gradient themes Nebula, Aurora, Sunset and Ocean), log in
   (Claude subscription, Anthropic Console or API key, without touching the terminal) and choose
   optional tools to install (Git, ripgrep, GitHub CLI, Python, Node.js…).
2. **Meanwhile**, once you chose to install it, it installs Claude Code in the background, with a progress bar,
   using the installer from [ferrumclaudepilgrim/claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (Path A, native).
   It installs **only what is needed**: it answers "no" to the optional developer tools and Termux:API.
   You can leave the app: the installation continues and a notification tells you when it is done.
3. **Every time**, it opens a **chat screen** with Claude Code: message bubbles, a normal text box
   (autocorrect, dictation, paste) and **Allow / Deny** buttons when Claude wants to run a command or edit a file.
   The button above the message box cycles the permission mode (Ask first → Auto-edit → Plan).
4. **The terminal is one tap away** (in the side menu): it opens the full Claude Code on a clean screen,
   and a regular shell when you exit (`/exit`).

The app is in English, and in Spanish when the phone is set to Spanish.

## Requirements

- A 64-bit (`aarch64`) phone with Android 8 or newer.
- A Claude account: subscription (Pro/Max), Anthropic Console or an API key. The setup logs you in.
- If you installed v0.1, uninstall it first: it used the `com.termux` id (Termux itself does not need to be touched).

## Install

Follow the [installation guide](https://tpskevin13.github.io/claudedroid/) (requirements, permissions, troubleshooting).

- **From GitHub:** download `claudedroid-vX.Y-arm64.apk` from [Releases](../../releases/latest). The app can update
  itself from GitHub (Settings > About).
- **From F-Droid:** submitted, waiting for F-Droid's review. If it is accepted, Claudedroid will be on F-Droid and
  get its updates there. F-Droid builds are signed by F-Droid, so you cannot switch between a GitHub and an
  F-Droid install without uninstalling first.

Or build it yourself:

```bash
./gradlew assembleDebug
# APK in app/build/outputs/apk/debug/
```

You need JDK 17+, the Android SDK (API 36) and the NDK version listed in `gradle.properties`.

## How it lives next to Termux

Termux packages have the path `/data/data/com.termux` built into them. Claudedroid keeps everything in
`/data/data/com.claudedroid` and starts every session inside [proot](https://github.com/termux/proot), which shows
that folder at the path the packages expect. This way `pkg`, `apt` and the installer work without rebuilding anything.
The cost is some extra slowness in commands that make many system calls.

proot and its two libraries come from the official Termux packages. They are not kept in this repository: the build
downloads them (Gradle task `downloadProot`), checks each one against a pinned SHA256 and puts them in the APK.
`scripts/fetch_proot.py` prints the current versions and SHA256 to update that list.

## Changes from Termux

| File | Change |
| --- | --- |
| `ClaudedroidInstallActivity.java`, `ClaudedroidInstaller.java` | Entry screen: installs with a progress bar, then opens the chat |
| `ClaudedroidChatActivity.java`, `ClaudedroidChat.java` | Chat screen: runs `claude -p` in stream-json mode, saves the chat in `~/.claudedroid/chat.json` and earlier chats in `~/.claudedroid/history` |
| `ClaudedroidImages.java` | Pictures for the chat (camera, gallery, Share): scaled to 1568 px in `~/.claudedroid/attachments` |
| `ClaudedroidToolDetail.java` | What a tool call did: edits as a diff, commands with their output |
| `ClaudedroidProcess.java` | Starts Termux programs without a terminal, inside proot |
| `ClaudedroidSetupActivity.java` | First-run setup: theme, login, tools (also from the chat menu) |
| `ClaudedroidTheme.java`, `res/values/claudedroid_styles.xml` | The eight themes (four with a gradient background), also applied to the terminal and Claude Code |
| `ClaudedroidStyle.java` | Code injection: reads `~/.claudedroid/style.json` and recolors the app's screens |
| `ClaudedroidSchedule.java`, `ClaudedroidScheduleService.java` | Scheduled tasks: an alarm runs `claude -p` in the project and keeps the answer as a chat |
| `ClaudedroidWebActivity.java` | View the web: finds the servers Claude started and the project's `index.html` pages, and opens them in the app |
| `ClaudedroidAskActivity.java` | "Ask Claude" in the text selection menu and the phone assistant, opening the floating panel |
| `ClaudedroidUpdater.java`, `ClaudedroidUpdateJob.java` | App updates: download checked with SHA-256, optional automatic check on Wi-Fi |
| `ClaudedroidLogin.java` | Login with `claude auth login` in the background, or an API key (`apiKeyHelper`) |
| `ClaudedroidTools.java` | Optional tools installed with `apt-get` |
| `ClaudedroidSettingsActivity.java` | Settings screen |
| `ClaudedroidLocale.java` | App language (English / Spanish) |
| `ClaudedroidProjects.java` | Projects: a folder and a chat each |
| `ClaudedroidVoiceInput.java` | Voice input with Android speech recognition |
| `res/xml/shortcuts.xml` | App icon shortcuts: New chat, Settings, Terminal |
| `ClaudedroidChatService.java`, `ClaudedroidChatReceiver.java` | Keeps Claude working in the background; Allow / Deny from the notification |
| `ClaudedroidInstallService.java`, `ClaudedroidNotifications.java` | Keeps the installation running in the background, with notifications |
| `app/src/main/assets/install-claude.sh` | Installs Claude Code (log in `~/.claudedroid/install.log`) |
| `app/src/main/assets/claudedroid.sh` | Clears the screen and opens Claude Code in every session |
| `ClaudedroidSetup.java` | Copies those scripts and installs proot from `assets/proot/` (added at build time) |
| `termux-shared/.../shell/ClaudedroidProot.java` | Wraps every session in proot |
| `ClaudedroidPermissions.java` | Asks for permissions (storage, microphone, battery) the first time the chat opens |
| `TermuxConstants.java`, `app/build.gradle` | `com.claudedroid` id, arm64 only, short version names |
| `TermuxInstaller.java` | Reports bootstrap progress and calls `ClaudedroidSetup` |
| `res/drawable/ic_foreground.xml`, `mipmap-*` | Orange logo (`scripts/make_icons.py` regenerates the PNGs) |
| `res/values*/claudedroid_strings.xml` | App texts in English and Spanish |

## Usage

- **Side menu:** the menu button at the top left (or a swipe from the left edge): search and open your chats
  (each result shows the text where your words appear, and opening it goes to that message),
  grouped under General and each project (long-press to rename or delete), new chat, projects, project files, export, terminal and settings.
- **Settings** (at the bottom of the side menu): account and log out, theme, language, projects, tools, terminal, about.
- **Projects:** tap the project name at the top. Each project is a folder with its own chat; Claude works inside it.
- **Voice:** the microphone in the message box.
- **Shortcuts:** long-press the app icon for New chat, Settings and Terminal.
- **Notifications:** while you are in another app, Claude notifies its replies and asks for permissions
  with **Allow / Deny** buttons in the notification. It keeps working with the screen off.
- **New chat and history:** the pencil button at the top; the old chat is kept in the side menu, which also
  exports the current one as Markdown. The chat continues where you left it when you reopen the app.
- **Model and effort:** the model button in the message box opens the same list as `/model` in Claude Code, with the exact versions (Opus 5.5, Sonnet 5.5, Haiku 5.5...) and older ones under **More models**, plus how much Claude thinks (effort).
- **Lock:** Settings → Security locks the app with the phone's fingerprint or PIN, and has privacy options
  (hide the screen, notification buttons, private notifications, delete all chats).
- **Pictures and files:** the **+** in the message box sends a photo from the camera or the gallery, or a file (PDF, text, code); the ✕ removes it before sending.
- **Quick commands:** **+** → **Quick commands**, or type `/` in the empty box: Claude Code's commands and your saved texts.
- **Edit and resend:** long-press one of your messages.
- **Undo changes:** long-press one of your messages → **Undo changes from here** puts the files Claude edited back
  as they were before that message (it shows which files first). Works for messages sent from v2.8.
- **Live task list:** the steps Claude plans appear above the message box and get checked off while it works.
- **Thinking:** Claude's reasoning shows in a folded block you can open.
- **Always allow:** a third button on a permission request, when Claude Code offers it, so it stops asking for that
  command or tool.
- **Context and limits:** a ring shows how full the chat is; tap it for the details, your plan's 5-hour and weekly
  limits with their reset time, and **Compact**. A warning appears near the plan's limit.
- **Agents and background:** a subagent's line shows what it is doing (tap it for every tool it used), and commands
  left running show as "1 in background", where you can see their output or stop them.
- **Project files:** tap the chat title → **Project files** to open or share a file of the project.
- **Widget and tile:** an animated home screen widget that follows the chat: suggestions that change by themselves,
  a turning ring and what Claude is doing while it works, **Allow** / **Deny** when it asks, **Stop**, and its last reply.
  **Ask** and the microphone open a floating panel over the home screen, without opening the whole app; the rest of the screen stays clear. It also comes
  in a one-row size. Plus a quick settings tile for a new chat.
- **Backup:** Settings → Storage → **Make a backup**: chats (with attachments), projects list, profile, Claude's
  instructions and settings, and the app's settings in a .zip, optionally with the projects' files; **Restore a backup**
  on this or another phone. Sign-ins, keys, MCP servers and the lock are never in it, and the parts of `settings.json`
  that run commands (hooks, env...) are left out.
- **Questions and plans:** answer Claude's questions with options, and approve its plan in Plan mode, right in the chat.
- **Tool details:** tap a tool line to see the change (red and green) or the command's output.
- **Copy and share:** long-press a message. From other apps, **Share → Claudedroid** sends text or a picture to the chat.
- **Terminal:** opens in the current project's folder.
- **Updates:** Settings says when there is a new Claudedroid and installs it from the app (the download is
  checked against GitHub's SHA-256), and updates Claude Code with one tap. **Automatic update** (Settings → About,
  off until you turn it on) checks every 12 hours on Wi-Fi, downloads the new version and notifies you to install it;
  Android still asks you to confirm the install.
- **Code injection:** Settings → Appearance → **Code injection** changes how the app looks with a style file,
  `~/.claudedroid/style.json` (background, gradient, cards, text, accent color, chat bubbles, a background picture).
  **Ask Claude** opens a chat that writes it for you from what you describe, or edit it yourself. The app only reads
  colors and a picture path from it; it never runs code from the file.
- **Ask Claude from any app:** select text in any app → **Ask Claude** opens the floating panel with the text quoted.
  Claudedroid can also be the phone's assistant (Settings → Chat → **Phone assistant**).
- **Scheduled tasks:** Settings → Work → **Scheduled tasks**: Claude does something every day, or once, at a time you
  pick, in the current project, and notifies you with the answer, which is also kept as a chat. Nobody is there to
  allow tools, so it uses your default mode.
- **View the web:** the session panel and the side menu open the page Claude made (a server it started or an
  `index.html` in the project) inside the app, with reload and open in the browser.
- **Chat usage:** Settings → Appearance can show the chat's tokens and cost under the project name.
- **Tour and ideas:** the first time, a short guide shows what each button of the chat does (see it again in
  Settings → About), and an empty chat suggests messages to send with one tap.
- **Read aloud and share:** hold an answer to hear it with the phone's voice (or have every answer read in
  Settings → Chat), and share a chat as a Markdown file from the session panel or the side menu.
- **Phone control (optional):** from the chat's session panel, Claude can see the screen, tap, swipe, type and
  open apps when you ask (Android accessibility; each action asks first, nothing while the phone is locked).
- **Advanced access (optional):** in Settings, let Claude run system commands: as root on rooted phones (`su`), or
  with adb's permissions through [Shizuku](https://shizuku.rikka.app/), without root. Both are off by default, and
  each command is shown whole and waits for your OK in the chat.
- **Web link (optional):** from the session panel, a link that opens your chats in any browser, through a
  Cloudflare tunnel: projects and chats in a side bar, full Markdown, pictures and files, mode and model, tool
  details, notifications, and install as an app. A new key each time, 20 wrong keys stop it, and a notification
  with Stop stays while it is on.
- **Remote Control:** use this phone's Claude Code from claude.ai/code or the Claude app (Pro or Max). Those conversations also show in the project's chats on the phone.
- **MCP servers and instructions:** add MCP servers (address and token) and write the project's `CLAUDE.md`
  from the session panel.
- **GitHub, replies and saved messages:** connect GitHub in Settings → Account, reply from the notification
  when Claude answers, and keep messages you send often (+ → Saved messages).
- **Use from computer (MCP):** Settings → Account (or, at the first start, **No account** instead of logging in).
  The phone becomes an MCP server that Claude on your computer controls, with no Claude account on the phone:
  terminal commands, files and, with accessibility on, the screen. It works over the same Wi-Fi or through an https
  link (Cloudflare) that can be added to claude.ai as a custom connector. **Prompt for your AI** copies a message
  that makes Claude Code, Claude Desktop or another AI connect by itself. Each address has a key; **New key** makes
  the old ones stop working.
- **Claudedroid folder:** new projects, exported chats and attachments go to `Claudedroid` in the phone's storage
  (`/storage/emulated/0/Claudedroid`), so you can find them with any file manager. Projects that use npm links
  (`node_modules`) work better in an internal folder.
- **RAM and CPU limit:** Settings → Work. **Recommended** gives Claude Code half the RAM (up to 4 GB) and a lower
  priority so the phone stays smooth; **Saver** uses a quarter of the RAM and half the cores; **No limit**.
- **Claude settings and your profile:** Settings → Account: model and effort, the mode of new chats, **Your profile
  (.md)** (who you are and how to answer; Claudedroid adds your projects and phone, and Claude reads it in every chat)
  and an editor for Claude Code's `~/.claude/settings.json`.
- **Session panel:** the working folder (files, copy path) and its Git branch, next to New chat.
- **More settings:** text size, send with Enter, keep the screen on while Claude works, vibrate when it ends,
  and free the space used by attachments.
- **Stop an answer:** the send button turns into a stop button while Claude is working.
- **Do not open Claude automatically:** `touch ~/.claudedroid/no-autostart` (delete it to go back).
- **Retry the installation** if it failed (for example, no internet): tap **Try again** on the install screen
  or in the notification. The full log is in `~/.claudedroid/install.log`.
- **Update Claude Code:** the installer's launcher checks once a day; to force it, run `claude --update-now`.

## Security

Claude Code is an agent that runs commands on your phone. Read the original project's
[security section](https://github.com/ferrumclaudepilgrim/claude-code-android#security-on-a-personal-phone)
before giving it more access (storage, Termux:API, ADB).

**Signing.** From v2.2, every APK is signed with Claudedroid's own key and is not debuggable, so other apps
cannot pose as an update and a computer with USB or Wi-Fi debugging cannot read the app's files.
The signing certificate's SHA-256 is `52fb349f9418a98439e7f719fa8a9de9090b14035366bb541f2943976340e9be`
(check it with `apksigner verify --print-certs`).

**Virus scan.** Every APK is checked before release. Latest, v3.2
(`claudedroid-v3.2-arm64.apk`, SHA-256 `23890533e9a5c42af5cf26f7a95c57d98b89fdef88b4c5b17bc1113b365749cc`):

- **Windows Defender:** no threats.
- **VirusTotal:** 1 of 58 antivirus engines flag it ([full report](https://www.virustotal.com/gui/file/23890533e9a5c42af5cf26f7a95c57d98b89fdef88b4c5b17bc1113b365749cc)).

**About that one detection.** Dr.Web names it `Tool.Linux.Proot.1`, a "tool" (hacktool) label, not a virus or malware.
It is [proot](https://github.com/termux/proot), the open-source program from Termux that Claudedroid includes
(`assets/proot/` in the APK) to run Claude Code in a Linux environment without root. Some antivirus engines list
proot as a tool that could be misused, because it lets programs act as if they were root inside their own folder;
it does not give real root access, change the phone's system or reach other apps' data. The other 57 engines
find nothing, and neither does Windows Defender. You can check that the file is the same one by comparing its SHA-256.

## Support

If Claudedroid saved you the hassle of setting up Claude Code on your phone, consider buying me a coffee:

[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/kevindibella)

You can also support the project for free by giving it a **star** on GitHub: [github.com/Tpskevin13/claudedroid](https://github.com/Tpskevin13/claudedroid). It helps other people find it.

## License and credits

- Based on [termux-app](https://github.com/termux/termux-app), GPLv3 license: see [LICENSE.md](LICENSE.md)
  and the original README in [README-termux.md](README-termux.md).
- Shizuku access: [Shizuku-API](https://github.com/RikkaApps/Shizuku-API) (MIT).
- Claude Code installer: [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (MIT).
- Unofficial project: not affiliated with Anthropic or Termux. Claude and Claude Code are trademarks of Anthropic.

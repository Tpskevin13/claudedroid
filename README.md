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
</p>

<p align="center"><a href="https://tpskevin13.github.io/claudedroid/"><strong>Installation guide</strong></a> · <a href="https://github.com/Tpskevin13/claudedroid/wiki">Wiki</a> · <a href="https://github.com/Tpskevin13/claudedroid/wiki/Inicio">Wiki en español</a> · <a href="../../releases/latest">Download</a></p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80"></a>
</p>

> [!IMPORTANT]
> **Coming from v2.1 or older?** Uninstall it first. From v2.2 the app is signed with its own key, and Android
> does not install it over the old one. Uninstalling deletes your chats, your login and the files in Claudedroid's
> home folder (projects in shared storage stay), so export or copy what you want to keep before.

> [!TIP]
> **Need a hand?** Start with [Troubleshooting](https://github.com/Tpskevin13/claudedroid/wiki/Troubleshooting), or the [FAQ](https://github.com/Tpskevin13/claudedroid/wiki/FAQ) for common questions.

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

> [!NOTE]
> If you installed v0.1, uninstall it first: it used the `com.termux` id (Termux itself does not need to be touched).

## Install

Follow the [installation guide](https://tpskevin13.github.io/claudedroid/) (requirements, permissions, troubleshooting).

- **From GitHub:** download `claudedroid-vX.Y-arm64.apk` from [Releases](../../releases/latest). The app can update
  itself from GitHub (Settings > About).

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
| `ClaudedroidTaskOutput.java` | Live output of a command that is running |
| `ClaudedroidFileLinks.java` | File names in the chat that open with a tap |
| `ClaudedroidProcess.java` | Starts Termux programs without a terminal, inside proot |
| `ClaudedroidSetupActivity.java` | First-run setup: theme, login, tools (also from the chat menu) |
| `ClaudedroidTheme.java`, `res/values/claudedroid_styles.xml` | The eight themes (four with a gradient background), also applied to the terminal and Claude Code |
| `ClaudedroidStyle.java` | Code injection: reads `~/.claudedroid/style.json` and recolors the app's screens |
| `ClaudedroidSchedule.java`, `ClaudedroidScheduleService.java` | Scheduled tasks: an alarm runs `claude -p` in the project and keeps the answer as a chat |
| `ClaudedroidWebActivity.java` | View the web: finds the servers Claude started and the project's `index.html` pages, and opens them in the app; also the preview of files |
| `ClaudedroidAskActivity.java` | "Ask Claude" in the text selection menu and the phone assistant, opening the floating panel |
| `ClaudedroidUpdater.java`, `ClaudedroidUpdateJob.java` | App updates: download checked with SHA-256, optional automatic check on Wi-Fi |
| `ClaudedroidLogin.java` | Login with `claude auth login` in the background, or an API key (`apiKeyHelper`) |
| `ClaudedroidTools.java` | Optional tools installed with `apt-get` |
| `ClaudedroidSettingsActivity.java` | Settings screen |
| `ClaudedroidDiagnosticsActivity.java`, `ClaudedroidDiagnostics.java` | Diagnostics screen, and why an answer was cut off |
| `ClaudedroidReport.java` | Problem report for GitHub, with private data taken out |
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

The **[wiki](https://github.com/Tpskevin13/claudedroid/wiki)** explains every feature step by step, in [English](https://github.com/Tpskevin13/claudedroid/wiki) and [Spanish](https://github.com/Tpskevin13/claudedroid/wiki/Inicio).

- **[Chat](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat):** Allow / Deny, three modes (Ask first, Auto-edit, Plan), models, voice, pictures and files,
  undo changes, notifications, home screen widget and "Ask Claude" from any app. Commands keep running in the background
  with live output, files open with a tap, and messages can wait in a queue.
- **[Projects and files](https://github.com/Tpskevin13/claudedroid/wiki/Projects-and-Files):** a folder with its own chats for each thing, and a view of the web pages Claude makes.
- **From other devices:** a [web link](https://github.com/Tpskevin13/claudedroid/wiki/Web-Link) with the same chats in any browser,
  [Remote Control](https://github.com/Tpskevin13/claudedroid/wiki/Remote-Control) from claude.ai/code, or [your computer's Claude](https://github.com/Tpskevin13/claudedroid/wiki/Use-from-Computer)
  controlling the phone (MCP), with no account on it.
- **[Scheduled tasks](https://github.com/Tpskevin13/claudedroid/wiki/Scheduled-Tasks):** Claude does something every day at a set time.
- **[Phone control](https://github.com/Tpskevin13/claudedroid/wiki/Phone-Control):** Claude sees the screen, taps and types. Optional, off by default.
- **[MCP servers and GitHub](https://github.com/Tpskevin13/claudedroid/wiki/MCP-and-GitHub):** more tools for Claude, and your repositories.
- **[Customization](https://github.com/Tpskevin13/claudedroid/wiki/Customization):** themes, your own colors, your profile, RAM and CPU limit.
- **[Google Drive and backups](https://github.com/Tpskevin13/claudedroid/wiki/Backups):** sign in with Google and everything (accounts, chats, projects) is saved
  each day in a hidden folder of your own Drive, to get it back on any phone. Or keep a copy in a file.
- **[Root and Shizuku](https://github.com/Tpskevin13/claudedroid/wiki/Root-and-Shizuku):** system commands, each one with your OK. Optional, off by default.
- **Diagnostics:** Settings checks Claude Code, your account, the connection, the battery and more, with a button to fix
  what fails, and prepares a problem report without your private data.

Something does not work? Start with **Settings → Diagnostics**, then see [Troubleshooting](https://github.com/Tpskevin13/claudedroid/wiki/Troubleshooting).

## Security

> [!WARNING]
> Claude Code is an agent that runs commands on your phone. Read the original project's
> [security section](https://github.com/ferrumclaudepilgrim/claude-code-android#security-on-a-personal-phone)
> before giving it more access (storage, Termux:API, ADB).

**Signing.** From v2.2, every APK is signed with Claudedroid's own key and is not debuggable, so other apps
cannot pose as an update and a computer with USB or Wi-Fi debugging cannot read the app's files.
The signing certificate's SHA-256 is `52fb349f9418a98439e7f719fa8a9de9090b14035366bb541f2943976340e9be`
(check it with `apksigner verify --print-certs`).

**Virus scan.** Every APK is checked before release. Latest, v3.6
(`claudedroid-v3.6-arm64.apk`, SHA-256 `2b67a20b340ad05167e472a176426989dfae3a88b306d2661b6b05e9d1665086`):

- **Windows Defender:** no threats.
- **VirusTotal:** 1 of 66 antivirus engines flag it ([full report](https://www.virustotal.com/gui/file/2b67a20b340ad05167e472a176426989dfae3a88b306d2661b6b05e9d1665086)).

**About that one detection.** Dr.Web names it `Tool.Linux.Proot.1`, a "tool" (hacktool) label, not a virus or malware.
It is [proot](https://github.com/termux/proot), the open-source program from Termux that Claudedroid includes
(`assets/proot/` in the APK) to run Claude Code in a Linux environment without root. Some antivirus engines list
proot as a tool that could be misused, because it lets programs act as if they were root inside their own folder;
it does not give real root access, change the phone's system or reach other apps' data. The other 65 engines
find nothing, and neither does Windows Defender. You can check that the file is the same one by comparing its SHA-256.

## Support

If Claudedroid saved you the hassle of setting up Claude Code on your phone, consider buying me a coffee on
[Ko-fi](https://ko-fi.com/kevindibella). A **star** on [GitHub](https://github.com/Tpskevin13/claudedroid) or a follow on
[TikTok](https://www.tiktok.com/@claudroid6) is free, and helps other people find the project.

## License and credits

- Based on [termux-app](https://github.com/termux/termux-app), GPLv3 license: see [LICENSE.md](LICENSE.md).
- Shizuku access: [Shizuku-API](https://github.com/RikkaApps/Shizuku-API) (MIT).
- Claude Code installer: [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) (MIT).

> [!NOTE]
> Unofficial project: not affiliated with Anthropic or Termux. Claude and Claude Code are trademarks of Anthropic.

<p align="center">
  <a href="https://www.tiktok.com/@claudroid6"><img src="art/social/tiktok.png" alt="TikTok: @claudroid6" width="270"></a>
  <a href="https://ko-fi.com/kevindibella"><img src="art/social/kofi.png" alt="Ko-fi: buy me a coffee" width="270"></a>
  <a href="https://github.com/Tpskevin13/claudedroid"><img src="art/social/github.png" alt="GitHub: leave a star" width="270"></a>
</p>

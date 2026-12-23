# How Claudedroid works

Claudedroid is a fork of [Termux](https://github.com/termux/termux-app). What it adds is in
`app/src/main/java/com/termux/app/`, in the classes whose name starts with `Claudedroid`. Each one begins with a
comment that explains it in more detail than this page.

## From opening the app to an answer

1. `ClaudedroidInstallActivity` is the entry screen. It opens the setup the first time, and the chat once everything is ready.
2. `ClaudedroidChat` starts Claude Code with `claude -p` in stream-json mode, the protocol of the Claude Agent SDK, and turns
   each JSON line into something to show: text, a tool call, a result.
3. When Claude needs permission, a `can_use_tool` request arrives. It waits for **Allow** or **Deny**, from the chat, the
   notification or the widget.
4. `ClaudedroidChatService` keeps the app alive until the answer ends, also with the screen off.

## Next to Termux

Termux packages have the path `/data/data/com.termux` built into them. Claudedroid keeps everything in
`/data/data/com.claudedroid` and starts every session inside [proot](https://github.com/termux/proot), which shows
that folder at the path the packages expect. This way `pkg`, `apt` and the installer work without rebuilding anything.
The cost is some extra slowness in commands that make many system calls.

proot and its two libraries come from the official Termux packages. They are not kept in this repository: the build
downloads them (Gradle task `downloadProot`), checks each one against a pinned SHA-256 and puts them in the APK.
`scripts/fetch_proot.py` prints the current versions and SHA-256 to update that list.

## Classes

Names go without their `Claudedroid` prefix: `Chat` is `ClaudedroidChat.java`.

### Installation and first run

| Class | What it does |
| --- | --- |
| `InstallActivity` | Entry screen, with the progress bar while Claude Code installs |
| `Installer`, `InstallService` | Install the base system and Claude Code, also when the user leaves the app |
| `Setup` | Copies what every session needs: the scripts of `assets/` and proot |
| `SetupActivity` | First-run steps: theme, login and tools |
| `Login` | Logs in with `claude auth login` in the background, or with an API key |
| `Tools` | Optional tools (Git, Python, Node.js…), installed with `apt-get` |
| `Permissions` | Asks for storage, microphone and battery permissions |
| `Tutorial`, `News` | The first-time tour, and what is new after an update |

### Chat

| Class | What it does |
| --- | --- |
| `Chat` | The conversation with Claude Code. Saved in `~/.claudedroid/chat.json`, earlier ones in `~/.claudedroid/history` |
| `ChatActivity` | The chat's screen |
| `ToolDetail`, `TaskOutput` | What a tool call did (edits as a diff, commands with their output), and the live output of a running command |
| `FileLinks` | File names in the messages that open with a tap |
| `Images` | Pictures from the camera, the gallery or another app, scaled down to `~/.claudedroid/attachments` |
| `VoiceInput`, `Speech` | Dictation, and answers read aloud |
| `Options` | Text size, Enter to send and other options |
| `Instructions`, `Profile` | The project's `CLAUDE.md`, and the profile Claude reads in every chat |
| `Mcp` | MCP servers added by the user |
| `Sheet`, `Dots`, `ScrollView` | Pieces of the screen: the panel from the bottom, the "typing" dots and the list of messages |

### Projects and files

| Class | What it does |
| --- | --- |
| `Projects` | A folder and its own chats for each project |
| `Files` | Browser of the project's files |
| `WebActivity` | The pages and local servers Claude makes, inside the app. Also the preview of files |
| `Storage` | The "Claudedroid" folder in the phone's shared storage |
| `GitHub` | GitHub login for `git` and `gh` |

### Outside the app

| Class | What it does |
| --- | --- |
| `ChatService` | Keeps Claude working in the background |
| `Notifications`, `ChatReceiver` | Notifications, and their buttons to allow, deny or reply |
| `Widget`, `QuickAskActivity` | Home screen widget, and its panel to ask without opening the app |
| `AskActivity` | "Ask Claude" in the menu of selected text, and the phone's assistant |
| `TileService` | Quick settings tile that opens a new chat |
| `Schedule`, `ScheduleService`, `ScheduleReceiver` | Scheduled tasks: the list and its alarm, running them, and setting the alarm again after a restart |

### Other devices

| Class | What it does |
| --- | --- |
| `WebLink` | The chats in any browser, through a Cloudflare tunnel. The page is `assets/claudedroid_web.html` |
| `Remote`, `RemoteChats` | Claude Code's Remote Control, and its conversations as chats of the app |
| `Pc`, `PcActivity` | "Use from computer": the phone as an MCP server for the computer's Claude |

### Phone control and system commands

| Class | What it does |
| --- | --- |
| `Phone`, `PhoneService` | Tools to see the screen, tap and type: the local MCP server, and the accessibility service that does it |
| `Power`, `PowerService` | Commands with root or Shizuku. The user approves each one |

### Copies

| Class | What it does |
| --- | --- |
| `Drive`, `DriveApi`, `DrivePage` | Copy of everything in the app's hidden folder of the user's Google Drive |
| `DriveJob`, `DriveService` | The daily copy, and the service that saves or brings back a copy |
| `Vault` | Closes a copy with a password (AES-256, HMAC-SHA256, PBKDF2) |
| `Backup` | Copy in a `.zip` file, without sign-ins or keys |

### Settings

| Class | What it does |
| --- | --- |
| `SettingsActivity` | The settings screen |
| `Theme`, `Style` | The eight themes, also in the terminal and Claude Code, and the user's own colors (`~/.claudedroid/style.json`) |
| `Locale` | English or Spanish |
| `Limits` | How much RAM and CPU Claude Code may use |
| `Security`, `LockActivity` | Lock with the phone's fingerprint or PIN, and privacy options |
| `ClaudeSettings` | Editor of `~/.claude/settings.json` |
| `Updater`, `UpdateJob` | App updates from GitHub, checked with SHA-256 |
| `Diagnostics`, `DiagnosticsActivity` | Checks what Claude needs, and says why an answer was cut off |
| `Report` | Problem report for GitHub, with private data taken out |

### Used by the others

| Class | What it does |
| --- | --- |
| `Process` | Starts a Termux program without a terminal, inside proot |
| `Text` | Searches without minding capitals or accents |

## Other files

| File | What it is |
| --- | --- |
| `app/src/main/assets/install-claude.sh` | Installs Claude Code with [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android). Its log is `~/.claudedroid/install.log` |
| `app/src/main/assets/claudedroid.sh` | Opens Claude Code in every terminal session |
| `app/src/main/res/values*/claudedroid_strings.xml` | The app's texts in English and Spanish |
| `app/src/main/res/values/claudedroid_styles.xml` | The themes |
| `termux-shared/src/main/java/com/termux/shared/termux/shell/ClaudedroidProot.java` | Puts every session inside proot |
| `scripts/make_icons.py` | Makes the PNGs of the icon |

Changed in Termux's own files: `TermuxConstants.java` and `app/build.gradle` (the `com.claudedroid` id, arm64 only, short
version names), and `TermuxInstaller.java` (reports its progress and calls `ClaudedroidSetup`).

## Website

`docs/` is the [website](https://tpskevin13.github.io/claudedroid/): plain HTML with no build step, published by GitHub Pages.
Each page exists in English (`docs/`), Spanish (`docs/es/`) and Chinese (`docs/zh/`), so a change goes in the three. The app
itself is in English and Spanish, so the Chinese pages give the name of each button in English, as the app shows it.
The style, the script and the pictures are shared, in `docs/assets/`. The version, size and SHA-256 come from the latest
release on GitHub.
`wiki.html` explains every part of the app on one page, and links to the step-by-step guides of the
[GitHub wiki](https://github.com/Tpskevin13/claudedroid/wiki).
`art/card.html` makes the picture shown when a link to the site is shared.

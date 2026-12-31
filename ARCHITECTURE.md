**English** · [Español](translations/es/ARCHITECTURE.md) · [中文](translations/zh/ARCHITECTURE.md)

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
| `Chat` | The conversation with Claude Code. The one on screen, and up to two more that go on by themselves, each with its own process |
| `Chats` | The chats kept in files: the open one in `~/.claudedroid/chat.json`, earlier and archived ones in `~/.claudedroid/history` |
| `Ready`, `InstallProblem` | Whether Claude Code can be installed on this phone, and why an installation failed, in plain words |
| `ChatItems` | How the messages of a chat are written in its file, and read back |
| `Todos` | Claude's task list in a chat |
| `Models`, `ModelSheets` | The models, effort levels and commands Claude Code offers, and the panels to choose one. Each chat keeps its own; the ones in Settings are for the new chats |
| `Agents`, `AgentsPanel` | The agents that work for a chat (the `task_…` messages of Claude Code, also the team of an Ultracode workflow), and the panel that shows them |
| `Improve` | "Improve my message": the smallest model writes it again, apart from the chat and without tools |
| `Plan` | How much of the plan's 5-hour and weekly limits is used, as Claude Code tells it with each answer |
| `ChatActivity` | The chat's screen. Its parts are the next five, which share `ChatPart` |
| `ChatMessages` | The messages, the permission and question cards, and the menu of each message |
| `ChatMenu` | The side menu: projects, files, and every chat with its search, also by project and by date |
| `ChatPanel` | The session panel: folder, Git, instructions, MCP servers, links and phone control |
| `ChatStatus` | What is above the message box: tasks, queued messages, context, plan limits, agents and background commands |
| `ChatAttachments`, `ChatCommands` | What goes with the message or into its box: pictures and files, saved messages and slash commands |
| `ChatShare` | What another app shares, with what to do with it: summarize, translate, explain or save |
| `ChatExport` | A chat as a Markdown document |
| `ToolText`, `ToolDetail`, `TaskOutput` | What a tool does in a few words, what it did (edits as a diff, commands with their output), and the live output of a running command |
| `ChatSearch` | Looks for words in the open chat |
| `Changes` | The files Claude created or edited in a chat, from what its tools say they did |
| `Skills` | Claude Code's skills and agents: their files, and the screen to see, make and delete them |
| `Snippets` | Saved messages, with blanks to fill in |
| `FileLinks` | File names in the messages that open with a tap |
| `Images` | Pictures from the camera, the gallery or another app, scaled down to `~/.claudedroid/attachments` |
| `VoiceInput`, `Speech`, `HandsFree` | Dictation, answers read aloud, and both together as a conversation by voice |
| `Options` | Text size, Enter to send and other options |
| `Instructions`, `Profile` | The project's `CLAUDE.md`, and the profile Claude reads in every chat |
| `Mcp` | MCP servers added by the user |
| `Sheet`, `Dots`, `ScrollView` | Pieces of the screen: the panel from the bottom, the "typing" dots and the list of messages |

### Projects and files

| Class | What it does |
| --- | --- |
| `Projects` | A folder and its own chats for each project |
| `Templates`, `Clone` | New projects with their first files (`assets/templates`), or from a GitHub repository |
| `Files` | Browser of the project's files |
| `EditorActivity`, `Code` | Editor for those files, and the colors of the code |
| `Git`, `GitActivity` | Git without the terminal: changes, commit, push, pull, branches and history |
| `Issues`, `IssuesActivity` | Pull requests and issues of the project's repository, through `gh` |
| `WebActivity` | The pages and local servers Claude makes, inside the app. Also the preview of files |
| `Pdf`, `Csv` | In that preview: the pages of a PDF, and a table saved as text (`.csv`, `.tsv`) |
| `Rules` | Safe mode: what Claude may never do in a project, as `deny` rules for Claude Code (`--settings`, where Ultracode goes too) |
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
| `Shortcuts` | Icons on the home screen that open a project or a chat |
| `Schedule`, `ScheduleSheet` | Scheduled tasks: the list with its alarm, and how it looks in Settings |
| `ScheduleService`, `ScheduleReceiver` | Running a task, and setting the alarm again after a restart |
| `Triggers`, `TriggerJob` | Tasks that wait for the charger, the Wi-Fi or a new file instead of a time |

### Other devices

| Class | What it does |
| --- | --- |
| `WebLink`, `WebState` | The chats in any browser, through a Cloudflare tunnel, and the chat as that page reads it. The page is `assets/claudedroid_web.html` |
| `Remote`, `RemoteChats` | Claude Code's Remote Control, and its conversations as chats of the app |
| `Pc`, `PcActivity` | "Use from computer": the phone as an MCP server for the computer's Claude |

### Phone control and system commands

| Class | What it does |
| --- | --- |
| `Phone`, `PhoneService` | Tools to see the screen, tap and type: the local MCP server, and the accessibility service that does it |
| `Device` | What the same server does without the screen: battery, clipboard, sharing a file and setting an alarm |
| `Power`, `PowerService` | Commands with root or Shizuku. The user approves each one |

### Copies

| Class | What it does |
| --- | --- |
| `Drive`, `DriveApi`, `DrivePage` | Copy of everything in the app's hidden folder of the user's Google Drive |
| `DriveJob`, `DriveService` | The daily copy, and the service that saves or brings back a copy |
| `Vault` | Closes a copy with a password (AES-256, HMAC-SHA256, PBKDF2) |
| `Backup`, `BackupPage` | Copy in a file, without sign-ins or keys: a `.zip`, or a `.cdvault` closed by `Vault` |

### Settings

| Class | What it does |
| --- | --- |
| `SettingsActivity` | The settings screen |
| `Theme`, `Style` | The eight themes, also in the terminal and Claude Code, and the user's own colors (`~/.claudedroid/style.json`) |
| `Locale` | The language: English, Spanish, Portuguese or simplified Chinese. Its comment says what to touch to add one |
| `Usage`, `UsageActivity`, `UsageChart` | Tokens and cost by day and by project, kept in `~/.claudedroid/usage.json`, and the daily limit |
| `Limits` | How much RAM and CPU Claude Code may use |
| `Security`, `LockActivity` | Lock with the phone's fingerprint or PIN, and privacy options |
| `ClaudeSettings` | Editor of `~/.claude/settings.json` |
| `Updater`, `UpdateJob` | App updates from GitHub, checked with SHA-256 |
| `Diagnostics`, `DiagnosticsActivity` | Checks what Claude needs, and says why an answer was cut off |
| `Report` | Problem report for GitHub, with private data taken out |

### Videos, sounds and pictures

| Class | What it does |
| --- | --- |
| `VideoActivity` | "What video do you want?": sends the request to a new chat, and shows the videos already made |
| `Video` | Installs the `claudedroid-video` skill and the packages it needs (FFmpeg, Python, NumPy, Pillow) |
| `MediaActivity`, `ZoomView` | The player |
| `MediaCard` | The card of a video, a sound or a picture in a message |
| `QuickEdit` | Changes made with FFmpeg, without Claude |
| `MediaTools` | The MCP server `media`: Claude looks at a video, measures a file, or turns text into speech |
| `Voices` | The phone's voices for the narration, and the one the user chose by hearing them |
| `Media` | What the others share: kinds of file, frames, covers, the list of recent videos |

### Used by the others

| Class | What it does |
| --- | --- |
| `Process` | Starts a Termux program without a terminal, inside proot |
| `Text` | Searches without minding capitals or accents |
| `Screen`, `Views` | Base of the screens made in code (Git, editor, usage), and the small pieces they share |

## Other files

| File | What it is |
| --- | --- |
| `app/src/main/assets/install-claude.sh` | Installs Claude Code with [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android). Its log is `~/.claudedroid/install.log`. To use a newer one, change the commit here and `INSTALLER_VERSION` in `ClaudedroidInstaller`: the app offers it to those who have an older one |
| `app/src/main/assets/video/` | The skill that teaches Claude to make videos, and its program `video.py`, which makes them from a JSON file |
| `app/src/main/assets/claudedroid.sh` | Opens Claude Code in every terminal session |
| `app/src/main/res/values*/claudedroid_strings.xml` | The app's texts in English, Spanish (`values-es`), Portuguese (`values-pt`) and Chinese (`values-zh`). `ClaudedroidLocaleTest` checks that none is missing, and `ClaudedroidScreensTest` opens the screens in each language and in each theme |
| `app/src/main/res/values/claudedroid_styles.xml` | The themes |
| `termux-shared/src/main/java/com/termux/shared/termux/shell/ClaudedroidProot.java` | Puts every session inside proot, without `ANDROID_ROOT` (Claude Code crashes with it) |
| `scripts/make_icons.py` | Makes the PNGs of the icon |

Changed in Termux's own files: `TermuxConstants.java` and `app/build.gradle` (the `com.claudedroid` id, arm64 only, short
version names), and `TermuxInstaller.java` (reports its progress and calls `ClaudedroidSetup`).

## Website

`docs/` is the [website](https://tpskevin13.github.io/claudedroid/): plain HTML with no build step, published by GitHub Pages.
Each page exists in English (`docs/`), Spanish (`docs/es/`), Portuguese (`docs/pt/`) and Chinese (`docs/zh/`), so a change goes
in the four. The English pages open the one in the language of the browser, and stay in English for any other language. Each one
names the buttons as the app shows them in that language (`claudedroid_strings.xml`). The screenshots are in English and Spanish.
The style, the script and the pictures are shared, in `docs/assets/`. The version, size and SHA-256 come from the latest
release on GitHub.
`wiki.html` explains every part of the app on one page, and links to the step-by-step guides of the
[GitHub wiki](https://github.com/Tpskevin13/claudedroid/wiki).
`art/card.html` makes the picture shown when a link to the site is shared.

## Translations

`translations/` has this document, the README, CONTRIBUTING and SECURITY in Spanish (`es/`) and Chinese (`zh/`). The English
originals are in the root folder, and a change in one goes in its translations too. Portuguese (`pt/`) has only
the README.

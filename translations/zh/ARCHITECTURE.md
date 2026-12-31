[English](../../ARCHITECTURE.md) · [Español](../es/ARCHITECTURE.md) · **中文**

# Claudedroid 的工作原理

Claudedroid 是 [Termux](https://github.com/termux/termux-app) 的一个分支（fork）。它新增的内容位于
`app/src/main/java/com/termux/app/`，在名称以 `Claudedroid` 开头的类中。每个类的开头都有一段（英文）注释，
比本页解释得更详细。

## 从打开应用到得到回答

1. `ClaudedroidInstallActivity` 是入口界面。首次打开时进入初始设置，一切就绪后进入聊天。
2. `ClaudedroidChat` 用 `claude -p` 以 stream-json 模式（Claude Agent SDK 的协议）启动 Claude Code，
   并把每一行 JSON 变成可显示的内容：文字、工具调用、结果。
3. 当 Claude 需要权限时，会收到 `can_use_tool` 请求。它会等待你在聊天、通知或小组件中选择**允许**或**拒绝**。
4. `ClaudedroidChatService` 让应用保持运行，直到回答结束，熄屏时也一样。

## 与 Termux 并存

Termux 软件包中内置了路径 `/data/data/com.termux`。Claudedroid 把所有内容保存在 `/data/data/com.claudedroid`，
并在 [proot](https://github.com/termux/proot) 中启动每个会话，由它把该文件夹显示在软件包所期望的路径上。
这样 `pkg`、`apt` 和安装程序无需重新编译就能使用。代价是进行大量系统调用的命令会稍慢一些。

proot 及其两个库来自 Termux 官方软件包。它们不保存在本仓库中：构建时会下载它们（Gradle 任务 `downloadProot`），
将每个文件与固定的 SHA-256 进行比对，然后放入 APK。
`scripts/fetch_proot.py` 会输出当前的版本和 SHA-256，用于更新该列表。

## 类

名称省略了 `Claudedroid` 前缀：`Chat` 就是 `ClaudedroidChat.java`。

### 安装与首次使用

| 类 | 作用 |
| --- | --- |
| `InstallActivity` | 入口界面，安装 Claude Code 时显示进度条 |
| `Installer`, `InstallService` | 安装基础系统和 Claude Code，用户离开应用时也会继续 |
| `Setup` | 复制每个会话所需的内容：`assets/` 中的脚本和 proot |
| `SetupActivity` | 首次使用的步骤：主题、登录和工具 |
| `Login` | 在后台用 `claude auth login` 登录，或使用 API 密钥 |
| `Tools` | 可选工具（Git、Python、Node.js 等），用 `apt-get` 安装 |
| `Permissions` | 请求存储、麦克风和电池权限 |
| `Tutorial`, `News` | 首次使用的引导，以及更新后的新功能介绍 |

### 聊天

| 类 | 作用 |
| --- | --- |
| `Chat` | 与 Claude Code 的对话。包括屏幕上的一个，以及最多两个自行继续的对话，各有自己的进程 |
| `Chats` | 保存在文件中的对话：打开的在 `~/.claudedroid/chat.json`，以前的和已归档的在 `~/.claudedroid/history` |
| `Ready`, `InstallProblem` | 这部手机能否安装 Claude Code，以及安装失败的原因（用通俗的话说明） |
| `ChatItems` | 对话消息如何写入文件，以及如何读回 |
| `Todos` | Claude 在对话中的任务列表 |
| `Models`、`ModelSheets` | Claude Code 提供的模型、思考强度级别和命令，以及用来选择的面板。每个对话保存自己的选择；“设置”中的选择用于新对话 |
| `Agents`、`AgentsPanel` | 为某个对话工作的智能体（Claude Code 的 `task_…` 消息，也包括 Ultracode 工作流的团队），以及显示它们的面板 |
| `Improve` | “改进我的消息”：由最小的模型重写，与对话分开进行，不使用工具 |
| `Plan` | 套餐的 5 小时限额和每周限额用了多少，由 Claude Code 随每次回答告知 |
| `ChatActivity` | 聊天界面。它由接下来的五个部分组成，它们共用 `ChatPart` |
| `ChatMessages` | 消息、权限和提问卡片，以及每条消息的菜单 |
| `ChatMenu` | 侧边菜单：项目、文件，以及所有对话及其搜索，也可按项目和日期查找 |
| `ChatPanel` | 会话面板：文件夹、Git、指令、MCP 服务器、链接和手机控制 |
| `ChatStatus` | 输入框上方的内容：任务、排队的消息、上下文、订阅限额、智能体和后台命令 |
| `ChatAttachments`, `ChatCommands` | 随消息发送或填入输入框的内容：图片和文件、已保存的消息和斜杠命令 |
| `ChatShare` | 其他应用分享来的内容，以及如何处理：总结、翻译、解释或保存 |
| `ChatExport` | 把对话导出为 Markdown 文档 |
| `ToolText`, `ToolDetail`, `TaskOutput` | 用几个字说明工具要做什么、它做了什么（编辑显示为 diff，命令附带输出），以及正在运行的命令的实时输出 |
| `ChatSearch` | 在打开的对话中搜索文字 |
| `Changes` | Claude 在对话中创建或编辑的文件，依据其工具报告的内容 |
| `Skills` | Claude Code 的技能和智能体：它们的文件，以及查看、创建和删除它们的界面 |
| `Snippets` | 已保存的消息，带有可填写的空白 |
| `FileLinks` | 消息中点按即可打开的文件名 |
| `Images` | 来自相机、相册或其他应用的图片，缩小后保存到 `~/.claudedroid/attachments` |
| `VoiceInput`, `Speech`, `HandsFree` | 语音输入、朗读回答，以及两者结合的语音对话 |
| `Options` | 文字大小、按 Enter 发送和其他选项 |
| `Instructions`, `Profile` | 项目的 `CLAUDE.md`，以及 Claude 在每次对话中都会读取的个人资料 |
| `Mcp` | 用户添加的 MCP 服务器 |
| `Sheet`, `Dots`, `ScrollView` | 界面组件：底部弹出的面板、“正在输入”的圆点和消息列表 |

### 项目与文件

| 类 | 作用 |
| --- | --- |
| `Projects` | 每个项目有自己的文件夹和对话 |
| `Templates`, `Clone` | 新建项目及其初始文件（`assets/templates`），或从 GitHub 仓库创建 |
| `Files` | 项目文件浏览器 |
| `EditorActivity`, `Code` | 这些文件的编辑器，以及代码高亮 |
| `Git`, `GitActivity` | 无需终端的 Git：更改、提交、推送、拉取、分支和历史 |
| `Issues`, `IssuesActivity` | 项目仓库的拉取请求和议题，通过 `gh` 实现 |
| `WebActivity` | 在应用内显示 Claude 制作的网页和本地服务器，也用于预览文件 |
| `Pdf`, `Csv` | 用于上述预览：PDF 的页面，以及以文本保存的表格（`.csv`、`.tsv`） |
| `Rules` | 安全模式：Claude 在某个项目中绝不能做的事，作为 Claude Code 的 `deny` 规则（`--settings`，Ultracode 也写在其中） |
| `Storage` | 手机共享存储中的“Claudedroid”文件夹 |
| `GitHub` | 供 `git` 和 `gh` 使用的 GitHub 登录 |

### 应用之外

| 类 | 作用 |
| --- | --- |
| `ChatService` | 让 Claude 在后台继续工作 |
| `Notifications`, `ChatReceiver` | 通知，以及其中用于允许、拒绝或回复的按钮 |
| `Widget`, `QuickAskActivity` | 桌面小组件，以及无需打开应用即可提问的面板 |
| `AskActivity` | 选中文字菜单中的“询问 Claude”，以及手机的助理应用 |
| `TileService` | 打开新对话的快捷设置图块 |
| `Shortcuts` | 桌面上用于打开项目或对话的图标 |
| `Schedule`, `ScheduleSheet` | 定时任务：带闹钟的列表，以及它在设置中的显示方式 |
| `ScheduleService`, `ScheduleReceiver` | 运行任务，并在重启后重新设置闹钟 |
| `Triggers`, `TriggerJob` | 等待充电器、Wi-Fi 或新文件而不是某个时间的任务 |

### 其他设备

| 类 | 作用 |
| --- | --- |
| `WebLink`, `WebState` | 通过 Cloudflare 隧道在任意浏览器中使用对话，以及该网页读取对话的形式。网页是 `assets/claudedroid_web.html` |
| `Remote`, `RemoteChats` | Claude Code 的 Remote Control，并把其中的会话显示为应用的对话 |
| `Pc`, `PcActivity` | “从电脑使用”：手机作为电脑上 Claude 的 MCP 服务器 |

### 手机控制与系统命令

| 类 | 作用 |
| --- | --- |
| `Phone`, `PhoneService` | 查看屏幕、点按和输入文字的工具：本地 MCP 服务器，以及执行操作的无障碍服务 |
| `Device` | 同一服务器无需屏幕即可完成的事：电池、剪贴板、分享文件和设置闹钟 |
| `Power`, `PowerService` | 使用 root 或 Shizuku 的命令。每条命令都由用户批准 |

### 备份

| 类 | 作用 |
| --- | --- |
| `Drive`, `DriveApi`, `DrivePage` | 把所有内容备份到用户 Google Drive 中应用的隐藏文件夹 |
| `DriveJob`, `DriveService` | 每日备份，以及保存或恢复备份的服务 |
| `Vault` | 用密码加密备份（AES-256、HMAC-SHA256、PBKDF2） |
| `Backup`, `BackupPage` | 备份到文件，不含登录信息和密钥：`.zip`，或由 `Vault` 加密的 `.cdvault` |

### 设置

| 类 | 作用 |
| --- | --- |
| `SettingsActivity` | 设置界面 |
| `Theme`, `Style` | 八个主题（也用于终端和 Claude Code），以及用户自定义的配色（`~/.claudedroid/style.json`） |
| `Locale` | 语言：英文、西班牙文、葡萄牙文或简体中文。其注释说明了添加语言需要修改哪些地方 |
| `Usage`, `UsageActivity`, `UsageChart` | 按天和按项目统计的 token 和费用，保存在 `~/.claudedroid/usage.json`，以及每日限额 |
| `Limits` | Claude Code 可以使用多少内存和 CPU |
| `Security`, `LockActivity` | 用手机的指纹或 PIN 码锁定，以及隐私选项 |
| `ClaudeSettings` | `~/.claude/settings.json` 的编辑器 |
| `Updater`, `UpdateJob` | 从 GitHub 更新应用，并用 SHA-256 校验 |
| `Diagnostics`, `DiagnosticsActivity` | 检查 Claude 所需的条件，并说明回答为何中断 |
| `Report` | 用于 GitHub 的问题报告，已去除隐私数据 |

### 视频、声音和图片

| 类 | 作用 |
| --- | --- |
| `VideoActivity` | “你想做什么视频？”：把请求发送到新对话，并显示已制作的视频 |
| `Video` | 安装 `claudedroid-video` 技能及其所需的软件包（FFmpeg、Python、NumPy、Pillow） |
| `MediaActivity`, `ZoomView` | 播放器 |
| `MediaCard` | 消息中的视频、声音或图片卡片 |
| `QuickEdit` | 用 FFmpeg 完成的修改，不使用 Claude |
| `MediaTools` | MCP 服务器 `media`：Claude 查看视频、测量文件，或把文字转成语音 |
| `Voices` | 手机上可用于旁白的语音，以及用户试听后选择的那一个 |
| `Media` | 其他类共用的内容：文件类型、画面帧、封面、最近视频列表 |

### 供其他类使用

| 类 | 作用 |
| --- | --- |
| `Process` | 在 proot 中启动 Termux 程序，无需终端 |
| `Text` | 不区分大小写和重音符号的搜索 |
| `Screen`, `Views` | 用代码编写的界面（Git、编辑器、用量）的基础，以及它们共用的小组件 |

## 其他文件

| 文件 | 说明 |
| --- | --- |
| `app/src/main/assets/install-claude.sh` | 用 [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android) 安装 Claude Code。日志在 `~/.claudedroid/install.log`。要使用更新的版本，请修改此处的 commit 和 `ClaudedroidInstaller` 中的 `INSTALLER_VERSION`：应用会向使用旧版本的用户提供更新 |
| `app/src/main/assets/video/` | 教 Claude 制作视频的技能，以及它的程序 `video.py`，它根据 JSON 文件制作视频 |
| `app/src/main/assets/claudedroid.sh` | 在每个终端会话中打开 Claude Code |
| `app/src/main/res/values*/claudedroid_strings.xml` | 应用的英文、西班牙文（`values-es`）、葡萄牙文（`values-pt`）和中文（`values-zh`）文字。`ClaudedroidLocaleTest` 检查是否有遗漏，`ClaudedroidScreensTest` 用每种语言和每个主题打开各个界面 |
| `app/src/main/res/values/claudedroid_styles.xml` | 主题 |
| `termux-shared/src/main/java/com/termux/shared/termux/shell/ClaudedroidProot.java` | 让每个会话在 proot 中运行，并去掉 `ANDROID_ROOT`（有它时 Claude Code 会崩溃） |
| `scripts/make_icons.py` | 生成图标的 PNG 文件 |

对 Termux 自身文件的修改：`TermuxConstants.java` 和 `app/build.gradle`（ID `com.claudedroid`、仅支持 arm64、简短的版本名），
以及 `TermuxInstaller.java`（报告进度并调用 `ClaudedroidSetup`）。

## 网站

`docs/` 是[网站](https://tpskevin13.github.io/claudedroid/zh/)：纯 HTML，没有构建步骤，由 GitHub Pages 发布。
每个页面都有英文（`docs/`）、西班牙文（`docs/es/`）、葡萄牙文（`docs/pt/`）和中文（`docs/zh/`）版本，所以改动要同时写入四个版本。
英文页面会自动打开与浏览器语言对应的版本，其他语言则保持英文。
每个版本中的按钮名称都与应用在该语言中显示的一致（`claudedroid_strings.xml`）。截图为英文和西班牙文界面。
样式、脚本和图片是共用的，位于 `docs/assets/`。版本、大小和 SHA-256 取自 GitHub 上的最新版本。
`wiki.html` 用一页介绍应用的全部内容，并链接到 [GitHub Wiki](https://github.com/Tpskevin13/claudedroid/wiki/首页) 的分步指南。
`art/card.html` 用于生成分享网站链接时显示的图片。

## 译文

`translations/` 中有本文档、README、CONTRIBUTING 和 SECURITY 的西班牙文（`es/`）和中文（`zh/`）版本。英文原文在根目录，
修改原文时也要修改对应的译文。葡萄牙文（`pt/`）只有 README。

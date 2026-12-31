<p align="center">
  <img src="../../art/logo.png" alt="" width="112">
</p>

<h1 align="center">Claudedroid</h1>

<p align="center">
  <strong>在安卓手机上用 Claude Code。</strong><br>
  打开应用，直接与 Claude 对话：它写代码、运行命令、编辑文件，而且会先征求你的同意。
</p>

<p align="center">
  <a href="../../README.md">English</a> · <a href="../es/README.md">Español</a> · <a href="../pt/README.md">Português</a> · <strong>中文</strong>
</p>

<p align="center">
  <a href="https://tpskevin13.github.io/claudedroid/zh/">网站</a>
  &nbsp;·&nbsp;
  <a href="https://tpskevin13.github.io/claudedroid/zh/wiki.html">Wiki</a>
</p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD-APK-D97757?style=for-the-badge&logo=android&logoColor=white" alt="下载 APK"></a>
</p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://img.shields.io/github/v/release/Tpskevin13/claudedroid?color=D97757&label=%E7%89%88%E6%9C%AC" alt="最新版本"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/releases"><img src="https://img.shields.io/github/downloads/Tpskevin13/claudedroid/total?color=D97757&label=%E4%B8%8B%E8%BD%BD%E9%87%8F" alt="下载量"></a>
  <img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white" alt="Android 8+">
  <a href="../../LICENSE.md"><img src="https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-GPLv3-blue" alt="GPLv3 许可证"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/stargazers"><img src="https://img.shields.io/github/stars/Tpskevin13/claudedroid?style=flat&color=yellow&label=%E6%98%9F%E6%A0%87" alt="星标数"></a>
</p>

<p align="center">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Claude 编写脚本、请求权限并运行" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="删除文件之前 Claude 会询问：始终允许、拒绝或允许" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="应用的主题" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" alt="设置：项目、内存和 CPU 限制、定时任务、工具和终端" width="23%">
</p>

<p align="center"><em>非官方项目：并非由 Anthropic 开发，也与其没有关联。截图为英文界面，应用支持简体中文。</em></p>

## 功能

- **[用聊天代替敲命令](https://github.com/Tpskevin13/claudedroid/wiki/聊天)。** 打字、口述、[免提](https://github.com/Tpskevin13/claudedroid/wiki/聊天#免提模式)对话，或发送照片和文件。最多三个对话可以同时工作。点一下就能打开完整的 Linux 终端。
- **[大任务由多个智能体完成](https://github.com/Tpskevin13/claudedroid/wiki/聊天#模型思考强度与-ultracode)。** 每个对话都有自己的模型和思考强度。开启 Ultracode 后，Claude 会把工作分给多个智能体，面板会显示每个智能体在做什么。
- **[视频](https://github.com/Tpskevin13/claudedroid/wiki/视频)。** 说出你想要的视频，添加片段和照片，手机就能制作：标题、音乐、旁白。还有播放器，以及不使用 Claude 的快速编辑。
- **[由你决定](https://github.com/Tpskevin13/claudedroid/wiki/聊天#权限)。** Claude 会显示命令或改动，等你同意。你还可以撤销它的编辑，或设定它在某个项目中绝不能做的事。
- **[持续工作](https://github.com/Tpskevin13/claudedroid/wiki/聊天#应用之外)。** 熄屏后也会继续。在通知或桌面小组件上就能答复。
- **[项目](https://github.com/Tpskevin13/claudedroid/wiki/项目与文件)。** 每个项目都有自己的文件夹和对话。可以从模板或 GitHub 开始，编辑文件，提交和推送，查看和新建拉取请求与议题，打开 Claude 制作的网页，全部在应用内完成。
- **在电脑上：** 用[私密链接](https://github.com/Tpskevin13/claudedroid/wiki/网页链接)在任意浏览器中打开同样的对话，从 claude.ai/code 使用 [Remote Control](https://github.com/Tpskevin13/claudedroid/wiki/使用-Remote-Control)，或[让电脑上的 Claude 操作手机](https://github.com/Tpskevin13/claudedroid/wiki/从电脑使用)。
- **[定时任务](https://github.com/Tpskevin13/claudedroid/wiki/定时任务)。** 在设定的时间执行，也可以在接通充电器、连接 Wi-Fi 或出现新文件时执行。
- **[手机控制](https://github.com/Tpskevin13/claudedroid/wiki/手机控制)。** Claude 可以查看屏幕、点按和输入文字，或分享文件、设置闹钟。默认关闭。
- **[保存到你自己的 Google Drive](https://github.com/Tpskevin13/claudedroid/wiki/备份)。** 备份你的账号、对话和项目，换手机后可以接着用。
- **还有更多：** [GitHub 和 MCP 服务器](https://github.com/Tpskevin13/claudedroid/wiki/MCP-与-GitHub)，[主题、自定义配色、每日用量、内存和 CPU 限制](https://github.com/Tpskevin13/claudedroid/wiki/个性化)，[root 和 Shizuku](https://github.com/Tpskevin13/claudedroid/wiki/Root-与-Shizuku)，支持英文、西班牙文、葡萄牙文和简体中文。

以上链接都是分步指南。[Wiki](https://tpskevin13.github.io/claudedroid/zh/wiki.html) 用一页介绍应用的全部内容。

## 安装

你需要一部 64 位（`arm64`）手机，Android 8 或更高版本，约 1.3 GB 可用空间，以及 Claude Pro 或 Max 订阅或 API 额度。

1. 从 [Releases](https://github.com/Tpskevin13/claudedroid/releases/latest) 下载 `claudedroid-vX.Y-arm64.apk`，在手机上打开。
2. 选择语言，点按**安装 Claude Code**。大小约 350 MB，在此之前不会下载任何内容。
3. 登录 Claude，发送第一条消息。

> [!NOTE]
> Claude 只在 [Anthropic 支持的国家和地区](https://www.anthropic.com/legal/supported-regions)提供服务，中国大陆、香港和澳门目前不在其中。

[安装指南](https://tpskevin13.github.io/claudedroid/zh/wiki.html#install)说明了安装过程中 Android 会询问什么。
如果出了问题，请看应用中的**设置 → 诊断**和[故障排除](https://github.com/Tpskevin13/claudedroid/wiki/故障排除)。
要更新，请前往**设置 → 关于**。

> [!IMPORTANT]
> **正在使用 v2.1 或更早版本？** 请先卸载。从 v2.2 起，应用使用自己的密钥签名，Android 不允许覆盖安装旧版本。
> 卸载会删除你的对话、登录信息和 Claudedroid 主文件夹中的文件（共享存储中的项目会保留），请先导出或复制想保留的内容。

## 安全

> [!WARNING]
> Claude Code 是一个智能体（agent），会在你的手机上运行命令。在授予它更多权限（存储、手机控制、root）之前，
> 请先阅读其安装项目的[安全建议](https://github.com/ferrumclaudepilgrim/claude-code-android#security-on-a-personal-phone)（英文）。

**隐私。** 应用没有自己的服务器，没有广告，也没有统计分析。你写的内容和 Claude 读取的文件会发送给 Anthropic，
以便获得回答。参见[隐私政策](https://tpskevin13.github.io/claudedroid/zh/privacy.html)。

**病毒扫描。** 每个 APK 发布前都会用 Windows Defender 和 VirusTotal 检查。最新版本的结果和 SHA-256
见[英文 README](../../README.md#security)。

**为什么 Dr.Web 会报警。** Dr.Web 将其命名为 `Tool.Linux.Proot.1`，这是“工具”（hacktool）类标签，不是病毒或恶意软件。
它指的是 [proot](https://github.com/termux/proot)，来自 Termux 的开源程序；Claudedroid 自带它（APK 中的 `assets/proot/`），
用来在 Linux 环境中运行 Claude Code，无需 root。有些杀毒引擎把 proot 列为可能被滥用的工具，因为它让程序在自己的文件夹内
表现得像拥有 root 一样；它不会提供真正的 root 权限，不会修改手机系统，也无法访问其他应用的数据。

**签名。** 从 v2.2 起，每个 APK 都使用 Claudedroid 自己的密钥签名，其他应用无法冒充更新。
证书的 SHA-256 是 `52fb349f9418a98439e7f719fa8a9de9090b14035366bb541f2943976340e9be`
（可用 `apksigner verify --print-certs` 校验）。

发现了漏洞？请看 [SECURITY.md](SECURITY.md)。

## 工作原理

Claudedroid 是 [Termux](https://github.com/termux/termux-app) 的一个分支（fork），有自己的应用 ID（`com.claudedroid`），所以两者可以同时安装。
聊天在后台运行 Claude Code，在 [proot](https://github.com/termux/proot) 中进行，无需 root。
[ARCHITECTURE.md](ARCHITECTURE.md) 介绍了原理和每个类的作用。

构建需要 JDK 17 或更高版本、Android SDK（API 36），以及 `gradle.properties` 中列出的 NDK 版本：

```bash
./gradlew assembleDebug
# APK 位于 app/build/outputs/apk/debug/
```

想帮忙？[CONTRIBUTING.md](CONTRIBUTING.md) 说明了如何报告问题、翻译、测试和提交改动。

## 支持项目

Claudedroid 是免费的。如果它帮你省去了在手机上配置 Claude Code 的麻烦，可以在
[Ko-fi](https://ko-fi.com/kevindibella) 上请我喝杯咖啡，或[不花钱也能支持](https://tpskevin13.github.io/claudedroid/zh/support.html)：
在这里点个 Star、分享，或告诉我哪里有问题。

<p align="center">
  <a href="https://www.tiktok.com/@claudroid6"><img src="../../art/social/tiktok.png" alt="TikTok：@claudroid6" width="270"></a>
  <a href="https://ko-fi.com/kevindibella"><img src="../../art/social/kofi.png" alt="Ko-fi：请我喝杯咖啡" width="270"></a>
  <a href="https://github.com/Tpskevin13/claudedroid"><img src="../../art/social/github.png" alt="GitHub：点个 Star" width="270"></a>
</p>

## 许可证与致谢

- 基于 [termux-app](https://github.com/termux/termux-app)，GPLv3 许可证：参见 [LICENSE.md](../../LICENSE.md)（英文）。
- Claude Code 安装程序：[claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android)（MIT）。
- Shizuku 访问：[Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）。
- 视频字体：Poppins、EB Garamond 和 JetBrains Mono（[SIL Open Font License](../../app/src/main/assets/video/fonts/OFL.txt)）。

与 Anthropic、Google 或 Termux 没有关联。Claude 和 Claude Code 是 Anthropic 的商标。

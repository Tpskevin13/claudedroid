[English](../../CONTRIBUTING.md) · [Español](../es/CONTRIBUTING.md) · **中文**

# 为 Claudedroid 做贡献

感谢你的帮助。不一定要写代码：一份清楚的问题报告或更好的翻译同样有用。

## 报告问题或提出建议

提交一个[议题（issue）](https://github.com/Tpskevin13/claudedroid/issues)，并说明：

- 你做了什么、预期结果是什么、实际发生了什么；
- 你的手机型号、Android 版本和 Claudedroid 版本；
- **设置 → 诊断**中的报告（发布前请先看一遍，删除你不想公开的内容）。

切勿公开 API 密钥、登录验证码或“从电脑使用”的链接。

发现了安全问题？请不要提交议题，按照 [SECURITY.md](SECURITY.md) 操作。

## 构建

你需要：

- JDK 17 或更高版本
- 带 API 36 的 Android SDK
- `gradle.properties` 中列出的 NDK 版本（`ndkVersion`）

```bash
./gradlew assembleDebug
# APK 位于 app/build/outputs/apk/debug/
```

调试版 APK 使用另一个密钥签名，因此 Android 不会把它覆盖安装到已发布的应用上。卸载已发布的应用会删除其中的对话：
请先备份，或使用另一部手机或模拟器。

[ARCHITECTURE.md](ARCHITECTURE.md) 介绍了应用的工作原理和每个类的作用。Claudedroid 自己的代码在以 `Claudedroid` 开头的类中
（`app/src/main/java/com/termux/app/`）；其余几乎都来自 Termux，最好保持原样，以便继续合并 Termux 的更新。

## 测试

```bash
# Linux 和 macOS，只需一次：测试会把文件保存到应用所用的位置，而只有 root 能创建 /data
sudo install -d -o "$(id -un)" /data/data/com.claudedroid

./gradlew test
./gradlew :app:lintDebug
```

请在电脑上运行测试，**切勿在手机上的 Claudedroid 中运行**：测试会在应用的文件夹中写入和删除文件，会删掉你自己的对话和设置。

只要可以测试，每个修复的问题都要附带一个在修复前会失败的测试。GitHub 会对每个拉取请求运行同样的测试。

## 编写代码

- Java 8（应用可在 Android 5 及更高版本上运行：请检查所用功能的 API 级别）。
- 保持简单，除非别无他法，否则不要添加新的库。
- 主线程上不要做耗时的事：文件、网络和进程放到单独的线程中。
- 注释说明*为什么*，而不是下一行做了什么。注释和提交信息都用英文。
- 界面文字要有四种语言：`values/`、`values-es/`、`values-pt/` 和 `values-zh/claudedroid_strings.xml`。缺少任何一条，测试都会失败。
  如果你不会其中某种语言，请在拉取请求中说明，会有人检查。
- Claudedroid 在对用户的手机或账号进行操作之前会先询问。请不要添加绕过询问的方法。

## 翻译

- **改进某种语言**：编辑它的 `claudedroid_strings.xml`，然后提交拉取请求。
- **添加新语言**：`ClaudedroidLocale.java` 开头的注释列出了所有需要修改的地方。
- **网站**位于 `docs/`（英文）、`docs/es/`（西班牙文）、`docs/pt/`（葡萄牙文）和 `docs/zh/`（中文）。按钮名称必须与应用中的一致。
- **这些文档**位于根目录（英文）、`translations/es/` 和 `translations/zh/`。README 还有葡萄牙文、
  法文、德文和日文版（`pt/`、`fr/`、`de/`、`ja/`）。以英文原文为准：修改其中一份时，
  也请修改它的译文，或在拉取请求中说明译文尚未更新。

## 提交拉取请求

1. Fork 本仓库，并从 `main` 创建一个分支。
2. 每个拉取请求只包含一项改动：小的改动会更快得到审查。
3. 说明对应用使用者来说有什么变化，以及你是如何测试的（手机型号和 Android 版本）。如果外观有变化，请附上截图。
4. 如果新增了类，或某个类的作用有变化，请更新 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

如果是较大的改动，请先提交议题，以免做完后发现不合适而白费功夫。

你的贡献将按照项目的许可证 GPLv3 发布（参见 [LICENSE.md](../../LICENSE.md)，英文）。

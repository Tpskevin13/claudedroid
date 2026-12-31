<p align="center">
  <img src="../../art/logo.png" alt="" width="112">
</p>

<h1 align="center">Claudedroid</h1>

<p align="center">
  <strong>Android スマホで使える Claude Code。</strong><br>
  アプリを開けば、Claude とのチャットが始まります。Claude はコードを書き、コマンドを実行し、ファイルを編集しますが、必ず先に確認します。
</p>

<p align="center">
  <a href="../../README.md">English</a> · <a href="../es/README.md">Español</a> · <a href="../pt/README.md">Português</a> · <a href="../zh/README.md">中文</a> · <a href="../fr/README.md">Français</a> · <a href="../de/README.md">Deutsch</a> · <strong>日本語</strong>
</p>

<p align="center">
  <a href="https://tpskevin13.github.io/claudedroid/">ウェブサイト</a>
  &nbsp;·&nbsp;
  <a href="https://tpskevin13.github.io/claudedroid/wiki.html">Wiki</a>
</p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://img.shields.io/badge/%E3%83%80%E3%82%A6%E3%83%B3%E3%83%AD%E3%83%BC%E3%83%89-APK-D97757?style=for-the-badge&logo=android&logoColor=white" alt="APK をダウンロード"></a>
</p>

<p align="center">
  <a href="https://github.com/Tpskevin13/claudedroid/releases/latest"><img src="https://img.shields.io/github/v/release/Tpskevin13/claudedroid?color=D97757&label=release" alt="最新リリース"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/releases"><img src="https://img.shields.io/github/downloads/Tpskevin13/claudedroid/total?color=D97757" alt="ダウンロード数"></a>
  <img src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white" alt="Android 8+">
  <a href="../../LICENSE.md"><img src="https://img.shields.io/badge/license-GPLv3-blue" alt="GPLv3 ライセンス"></a>
  <a href="https://github.com/Tpskevin13/claudedroid/stargazers"><img src="https://img.shields.io/github/stars/Tpskevin13/claudedroid?style=flat&color=yellow" alt="スター数"></a>
</p>

<p align="center">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Claude がスクリプトを書き、許可を求めてから実行する" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="Claude はファイルを削除する前に確認する: Always allow、Deny、Allow" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="アプリのテーマ" width="23%">
  <img src="../../fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" alt="設定: プロジェクト、RAM と CPU の上限、スケジュールタスク、ツール、ターミナル" width="23%">
</p>

<p align="center"><em>非公式プロジェクトです。Anthropic が作成したものではなく、Anthropic とは提携していません。</em></p>

## 機能

- **[コマンドではなくチャット](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat):** 入力、音声入力、[ハンズフリー](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat#hands-free)で話す、写真やファイルを送る、ができます。最大 3 つのチャットを同時に動かせます。フルの Linux ターミナルもワンタップで開けます。
- **[大きな作業には複数のエージェント](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat#model-effort-and-ultracode):** モデルと思考の深さはチャットごとに選べます。Ultracode を使うと、Claude が作業を複数のエージェントに分担させ、それぞれの作業内容をパネルで確認できます。
- **[動画](https://github.com/Tpskevin13/claudedroid/wiki/Videos):** 作りたい動画を伝え、クリップや写真を追加すると、スマホが動画を作ります。タイトル、音楽、ナレーションも入ります。プレーヤーと、Claude を使わないクイック編集もあります。
- **[決めるのはあなた](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat#permissions):** Claude はコマンドや変更内容を示し、あなたの OK を待ちます。編集を取り消すことも、プロジェクト内で絶対にしてほしくないことを指定することもできます。
- **[画面を消しても動き続けます](https://github.com/Tpskevin13/claudedroid/wiki/The-Chat#outside-the-app):** 通知やホーム画面のウィジェットから返信できます。
- **[プロジェクト](https://github.com/Tpskevin13/claudedroid/wiki/Projects-and-Files):** それぞれに専用のフォルダとチャットがあります。テンプレートや GitHub から始め、ファイルを編集し、commit と push を行い、pull request や issue を読んだり作成したりし、Claude が作った Web ページを開けます。すべてアプリ内で完結します。
- **パソコンから:** 同じチャットを、[プライベートリンク](https://github.com/Tpskevin13/claudedroid/wiki/Web-Link)でどのブラウザからでも、claude.ai/code から [Remote Control](https://github.com/Tpskevin13/claudedroid/wiki/Remote-Control) で、または [パソコンの Claude がスマホを使う](https://github.com/Tpskevin13/claudedroid/wiki/Use-from-Computer)形で利用できます。
- **[スケジュールタスク](https://github.com/Tpskevin13/claudedroid/wiki/Scheduled-Tasks):** 指定した時刻に、または充電器を接続したとき、Wi-Fi に接続したとき、新しいファイルを受け取ったときに実行されます。
- **[スマホの操作](https://github.com/Tpskevin13/claudedroid/wiki/Phone-Control):** Claude は画面を見て、タップや入力を行い、ファイルを共有したり、アラームを設定したりできます。初期状態ではオフです。
- **[Google ドライブへのコピー](https://github.com/Tpskevin13/claudedroid/wiki/Backups):** アカウント、チャット、プロジェクトのコピーを保存し、別のスマホでも続けられます。
- **その他:** [GitHub と MCP サーバー](https://github.com/Tpskevin13/claudedroid/wiki/MCP-and-GitHub)、[テーマ、独自の色、日別の利用状況、RAM と CPU の上限](https://github.com/Tpskevin13/claudedroid/wiki/Customization)、[root と Shizuku](https://github.com/Tpskevin13/claudedroid/wiki/Root-and-Shizuku)。対応言語は英語、スペイン語、ポルトガル語、簡体字中国語です。

上のリンクはすべて手順つきのガイド（英語）です。[Wiki](https://tpskevin13.github.io/claudedroid/wiki.html) では、アプリの各部分を 1 ページで説明しています。

## インストール

64 ビット（`arm64`）のスマホで、Android 8 以降が必要です。空き容量は約 1.3 GB、Claude Pro または Max のプラン、もしくは API クレジットが必要です。

1. [Releases](https://github.com/Tpskevin13/claudedroid/releases/latest) から `claudedroid-vX.Y-arm64.apk` をダウンロードし、スマホで開きます。
2. 言語を選び、**Install Claude Code** をタップします。約 350 MB で、それより前には何もダウンロードされません。
3. Claude にログインして、最初のメッセージを送ります。

Android が途中で何を求めるかは、[インストールガイド](https://tpskevin13.github.io/claudedroid/wiki.html#install)で説明しています。
うまくいかない場合は、アプリの **Settings → Diagnostics** と [Troubleshooting](https://github.com/Tpskevin13/claudedroid/wiki/Troubleshooting) を確認してください。
アップデートは **Settings → About** から行えます。

> [!IMPORTANT]
> **v2.1 以前をお使いですか？** 先にアンインストールしてください。v2.2 以降のアプリは独自の鍵で署名されているため、Android は古いバージョンの上から上書きインストールできません。
> アンインストールすると、チャット、ログイン情報、Claudedroid のホームフォルダ内のファイルが削除されます（共有ストレージのプロジェクトは残ります）。残したいものは、事前にエクスポートまたはコピーしてください。

## セキュリティ

> [!WARNING]
> Claude Code は、スマホ上でコマンドを実行するエージェントです。アクセス権限（ストレージ、スマホの操作、root）を与える前に、
> インストールを行うプロジェクトの [セキュリティに関する注意](https://github.com/ferrumclaudepilgrim/claude-code-android#security-on-a-personal-phone) をお読みください。

**プライバシー。** このアプリには独自のサーバー、広告、アナリティクスはありません。入力した内容と Claude が読むファイルは、回答を得るために Anthropic に送信されます。詳しくは[プライバシーポリシー](https://tpskevin13.github.io/claudedroid/privacy.html)をご覧ください。

**ウイルススキャン。** すべての APK は、公開前に Windows Defender と VirusTotal で検査しています。最新版の結果と SHA-256 は
[英語版の README](../../README.md#security) に記載しています。

**Dr.Web が検出する理由。** Dr.Web は `Tool.Linux.Proot.1` と判定します。これはウイルスやマルウェアではなく、「ツール」（hacktool）というラベルです。
これは [proot](https://github.com/termux/proot) で、Termux のオープンソースプログラムです。Claudedroid は（APK 内の `assets/proot/` に）これを含み、root なしで Linux 環境の中で Claude Code を動かします。一部のウイルス対策ソフトは、proot を悪用されうるツールとして分類します。プログラムが自分のフォルダ内で root のように振る舞えるためです。
ただし、実際の root 権限は得られず、スマホのシステムを変更することも、他のアプリのデータにアクセスすることもありません。

**署名。** v2.2 以降、すべての APK は Claudedroid 独自の鍵で署名されています。そのため、他のアプリが更新を装うことはできません。証明書の SHA-256 は `52fb349f9418a98439e7f719fa8a9de9090b14035366bb541f2943976340e9be` です
（`apksigner verify --print-certs` で確認できます）。

脆弱性を見つけた場合は [SECURITY.md](../../SECURITY.md)（英語）をご覧ください。

## 仕組み

Claudedroid は [Termux](https://github.com/termux/termux-app) をフォークしたもので、独自のアプリ ID（`com.claudedroid`）を持つため、両方を同時にインストールできます。チャットは [proot](https://github.com/termux/proot) の中で、root なしのバックグラウンドで Claude Code を実行します。
[ARCHITECTURE.md](../../ARCHITECTURE.md)（英語）で仕組みと各クラスの役割を説明しています。

ビルドには JDK 17 以上、Android SDK（API 36）、`gradle.properties` に記載された NDK のバージョンが必要です。

```bash
./gradlew assembleDebug
# APK は app/build/outputs/apk/debug/ に出力されます
```

お手伝いいただけますか？ [CONTRIBUTING.md](../../CONTRIBUTING.md)（英語）では、バグの報告、翻訳、テスト、変更の提出方法を説明しています。

## サポート

Claudedroid は無料です。スマホに Claude Code をセットアップする手間が省けたなら、[Ko-fi](https://ko-fi.com/kevindibella) でコーヒーをごちそうしていただけたら嬉しいです。または、[お金をかけずに応援する](https://tpskevin13.github.io/claudedroid/support.html)方法もあります。
ここでスターを付ける、シェアする、動かなかったことを教えてくれる、などです。

<p align="center">
  <a href="https://www.tiktok.com/@claudroid6"><img src="../../art/social/tiktok.png" alt="TikTok: @claudroid6" width="270"></a>
  <a href="https://ko-fi.com/kevindibella"><img src="../../art/social/kofi.png" alt="Ko-fi: コーヒーをおごる" width="270"></a>
  <a href="https://github.com/Tpskevin13/claudedroid"><img src="../../art/social/github.png" alt="GitHub: スターを付ける" width="270"></a>
</p>

## ライセンスとクレジット

- [termux-app](https://github.com/termux/termux-app) をベースにしています。GPLv3 ライセンスです。[LICENSE.md](../../LICENSE.md)（英語）をご覧ください。
- Claude Code インストーラー: [claude-code-android](https://github.com/ferrumclaudepilgrim/claude-code-android)（MIT）。
- Shizuku へのアクセス: [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）。
- 動画のフォント: Poppins、EB Garamond、JetBrains Mono（[SIL Open Font License](../../app/src/main/assets/video/fonts/OFL.txt)）。

Anthropic、Google、Termux とは提携していません。Claude と Claude Code は Anthropic の商標です。

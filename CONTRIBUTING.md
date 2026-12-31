**English** · [Español](translations/es/CONTRIBUTING.md) · [中文](translations/zh/CONTRIBUTING.md)

# Contributing to Claudedroid

Thanks for helping. You do not need to write code: a clear bug report or a better translation helps just as much.

## Report a bug or suggest something

Open an [issue](https://github.com/Tpskevin13/claudedroid/issues) and say:

- what you did, what you expected and what happened;
- your phone, its Android version and the Claudedroid version;
- the report from **Settings › Diagnostics** (read it before you post it: remove anything you do not want to be public).

Never post API keys, sign-in codes or the links of "Use from computer".

Found a security problem? Do not open an issue: follow [SECURITY.md](SECURITY.md).

## Build it

You need:

- JDK 17 or later
- the Android SDK with API 36
- the NDK version listed in `gradle.properties` (`ndkVersion`)

```bash
./gradlew assembleDebug
# APK in app/build/outputs/apk/debug/
```

A debug APK is signed with another key, so Android will not install it over the published app. Uninstalling the
published one deletes its chats: make a backup first, or use another phone or an emulator.

[ARCHITECTURE.md](ARCHITECTURE.md) explains how the app works and what each class does. Claudedroid's own code is in the
classes that start with `Claudedroid` (`app/src/main/java/com/termux/app/`); almost everything else comes from Termux,
and it is better to leave it as it is, so that Termux's updates can still be merged.

## Test it

```bash
# Linux and macOS, only once: the tests save files where the app does, and only root can create /data
sudo install -d -o "$(id -un)" /data/data/com.claudedroid

./gradlew test
./gradlew :app:lintDebug
```

Run the tests on a computer, **never inside Claudedroid on a phone**: they write and delete files in the app's folder,
so they would delete your own chats and settings.

Every bug that is fixed gets a test that failed before the fix, when it can be tested. GitHub runs the same tests on
each pull request.

## Write code

- Java 8 (the app runs on Android 5 and later: check the API level of what you use).
- Keep it simple, without new libraries unless there is no other way.
- Nothing slow on the main thread: files, network and processes go in a thread.
- Comments say *why*, not what the next line does.
- Texts on the screen go in the four languages: `values/`, `values-es/`, `values-pt/` and `values-zh/claudedroid_strings.xml`.
  The tests fail when one is missing. If you do not speak one of them, say so in the pull request and someone will review it.
- Claudedroid asks before doing something on the user's phone or account. Do not add a way around that question.

## Translate

- **Improve a language:** edit its `claudedroid_strings.xml` and open a pull request.
- **Add one:** the comment at the top of `ClaudedroidLocale.java` lists every place to change.
- **The website** is in `docs/` (English), `docs/es/` (Spanish), `docs/pt/` (Portuguese) and `docs/zh/` (Chinese). The names
  of the buttons have to be the same as in the app.
- **These documents** are in the root folder (English), `translations/es/` and `translations/zh/`. The README is also in
  Portuguese, French, German and Japanese (`pt/`, `fr/`, `de/`, `ja/`). The English one is the original:
  if you change one, change its translations too, or say in the pull request that they are missing.

## Send a pull request

1. Fork the repository and make a branch from `main`.
2. One change per pull request: small ones are reviewed sooner.
3. Say what changes for the person who uses the app, and how you tested it (phone and Android version). Add a screenshot
   if something looks different.
4. If a class is new or does something else, update [ARCHITECTURE.md](ARCHITECTURE.md).

For something big, open an issue first, so you do not work for nothing if it does not fit.

Your contribution is published under the project's license, GPLv3 (see [LICENSE.md](LICENSE.md)).

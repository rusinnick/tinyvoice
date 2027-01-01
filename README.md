# Tiny Voice

[![build](https://github.com/rusinnick/tinyvoice/actions/workflows/build.yml/badge.svg)](https://github.com/rusinnick/tinyvoice/actions/workflows/build.yml)

Voice input and voice search in **English and Russian** for an Android TV projector. Speech is recognized on the device
with Telegram's [TinyASR](https://github.com/dkaraush/tinyasr): no cloud service, and audio never leaves the projector.

Made for the XGIMI H6 4K (Android 9, 32-bit ARM).

## Features

- **Voice input in apps:** acts as Android's speech recognition service, so apps' own mic buttons use it. Also answers
  `android.speech.action.RECOGNIZE_SPEECH` with a full-screen listening UI.
- **Voice search from the remote:** hold the mic button anywhere, speak, and pick which app to search.
- **Test screen:** a full-screen app with a sound level meter, the recognized text, language and timing, playback of the
  last recording, and the state of the models. Here you can also set which key is the mic button, if your remote does not send F5.
- **Models on demand:** a small APK; you download and update the models with a button.
- Chooses English or Russian for each phrase, reduces the hiss and boosts the remote's very quiet microphone, and
  reminds you to hold the button.

## Getting started

### 1. Build

On Linux x86_64 with `git`, `curl`, `unzip`, `zip` and `gcc`:

```sh
./setup-tools.sh   # once: JDK 17, Android build tools 34, platform 28, NDK r27d, Rust 1.101, into ../tools
./build.sh         # tinyvoice.apk
```

No Gradle. The first build clones TinyASR, at a pinned commit, into `third_party/`, and creates `signing.keystore`.
**Keep it:** Android accepts an update only if it is signed with the same key.

### 2. Install

With `adb` connected to the projector:

```sh
adb install -r tinyvoice.apk
adb shell pm grant local.tinyvoice android.permission.RECORD_AUDIO
adb shell settings get secure voice_recognition_service    # note the current one, to be able to go back
adb shell settings put secure voice_recognition_service local.tinyvoice/local.tinyvoice.TinyRecognitionService
```

### 3. Download the models

Open **Tiny Voice** on the projector and press **Download models**.

### 4. Turn on the remote's mic button (optional)

Needed only for voice search from the remote. It uses an accessibility service, which sees key presses but not screen
contents.

```sh
adb shell settings put secure enabled_accessibility_services local.tinyvoice/local.tinyvoice.KeyService
adb shell settings put secure accessibility_enabled 1
```

The first command **replaces** the list of enabled accessibility services. If you use others, add them, separated by `:`.
If the older separate Voice Button app is installed, remove it first: `adb uninstall local.voicebutton`.

## Using it

The remote's microphone sends sound only while its mic button has been pressed. Every way of using voice needs you to
**hold that button while you speak**.

| Where | What to do | Result |
|---|---|---|
| In an app | Press the app's mic, then hold the remote's mic button | The text goes into that app |
| Anywhere else | Hold the remote's mic button | Pick an app, and it searches there |
| Tiny Voice's own screen | Hold the remote's mic button | Shows the text, language and timings |

The app list is every installed app that declares Android's search action or opens links from a popular video site.
Declaring it does not guarantee that the app shows results.

## Models

Nothing is downloaded automatically. The **Download models** button fetches about 39 MB (45 MB unpacked) from
[Hugging Face](https://huggingface.co/TelegramMessenger/TinyASR). That is the only use of the internet permission.

Afterwards the button reads **Update models** and fetches whatever has changed. Each file is checked against the SHA-256
that Hugging Face lists, and new models replace the old ones only if the app can load them. The model version is not
pinned, so an update brings whatever is published at that moment, and there is no rollback.

## Status

The test screen, app list, model download, hints and sound level are built but **not yet tried on the projector**.
There, a 5 second phrase took about 1.4 s to recognize.

### Language detection

Tested on a PC with 60 English and 60 Russian read sentences from [FLEURS](https://huggingface.co/datasets/google/fleurs):

| Clip length | English correct | Russian correct |
|---|---|---|
| 1 s | 52 / 60 | 48 / 60 |
| 2 s | 60 / 60 | 52 / 60 |
| 3 s and full | all | all |

Most misses are clips in which no speech was found. This was clean speech, not the projector's remote, and mixed Russian
and English was not tested.

## CI and releases

GitHub Actions builds the APK on every push to `main` and on pull requests, and keeps it as a workflow artifact for
7 days. A release is published only when you push a `v<versionName>` tag, with the APK attached:

```sh
git tag v1.6 && git push origin v1.6
```

For the next release, first raise `versionCode` and `versionName` in `AndroidManifest.xml`.

Releases need your signing key as a repository secret. Without it, the build is signed with a throwaway key, which
cannot update an installed app, and a tag build fails instead of releasing:

```sh
base64 -w0 signing.keystore | gh secret set SIGNING_KEYSTORE_BASE64
```

## Credits

[TinyASR and TinyLID](https://github.com/dkaraush/tinyasr) (Apache 2.0),
[model weights](https://huggingface.co/TelegramMessenger/TinyASR), and Silero VAD, which is published with them.

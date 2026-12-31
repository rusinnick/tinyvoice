# Tiny Voice

Offline voice input in **English and Russian** for an Android TV projector. Speech is recognized on the device with
Telegram's [TinyASR](https://github.com/dkaraush/tinyasr); the app has no internet permission.

Made for the XGIMI H6 4K (Android 9, 32-bit ARM).

## What it does

- Acts as Android's speech recognition service, so apps' own mic buttons can use it.
- Answers `android.speech.action.RECOGNIZE_SPEECH` with a small listening panel.
- Searches an app you pick when you hold the remote's mic button outside an app's voice field.
- Picks English or Russian for each phrase with TinyLID.
- Boosts the remote's very quiet microphone before recognizing.
- Reminds you to hold the remote's mic button, and reports the sound level for apps' mic animations.

## How to use

1. Press the mic button inside an app.
2. **Hold the mic button on the remote** and speak.
3. Release it. The text appears in the app.

The remote's microphone sends sound only while its button has been pressed, so the on-screen button alone is not enough.

## Build

On Linux x86_64 with `git`, `curl`, `unzip`, `zip` and `gcc`:

```sh
./setup-tools.sh   # once: JDK 17, Android build tools 34, platform 28, NDK r27d, Rust 1.101, into ../tools
./build.sh         # tinyvoice.apk
```

No Gradle. The first build clones TinyASR and its models, at a pinned commit, into `third_party/`, and creates
`debug.keystore`. **Keep it:** Android accepts an update only if it is signed with the same key.

## Install

Needs `adb` connected to the projector.

```sh
adb install -r tinyvoice.apk
adb shell pm grant local.tinyvoice android.permission.RECORD_AUDIO
adb shell settings put secure voice_recognition_service local.tinyvoice/local.tinyvoice.TinyRecognitionService
```

The last command makes Tiny Voice the system's speech service, replacing the current one. To see which one that is before
you change it:

```sh
adb shell settings get secure voice_recognition_service
```

## Test screen

Open **Tiny Voice** from the home screen and hold the remote's mic button. It shows the recognized text, the language,
and the recording and recognition times for the last five phrases.

## Remote mic button (optional)

Hold the remote's mic button on any screen and speak, then pick where to search. The list is every installed app that
declares Android's search action or opens YouTube links. Declaring it does not guarantee that the app shows results. It stays out of the way while an
app's own mic is listening. It catches the key through an accessibility service, which sees keys but not screen contents.

```sh
adb shell settings put secure enabled_accessibility_services local.tinyvoice/local.tinyvoice.KeyService
adb shell settings put secure accessibility_enabled 1
```

The first command replaces the list of enabled accessibility services. If you use others, add them to it, separated by
`:`.

If the older separate Voice Button app is installed, remove it first: `adb uninstall local.voicebutton`.

## Status

| What | State |
|---|---|
| Lampa's mic button | Works (checked with version 1.2) |
| SmartTube's mic button | **Gives no text**, cause unknown |
| Hint, sound level, no trailing period (1.3) | Built, not yet tried on the projector |
| Remote mic button inside Tiny Voice (1.4) | Built, not yet tried on the projector |

On the projector, a 5 second phrase takes about 1.4 s to recognize.

### Language detection

Tested on a PC with 60 English and 60 Russian read sentences from [FLEURS](https://huggingface.co/datasets/google/fleurs):

| Clip length | English correct | Russian correct |
|---|---|---|
| 1 s | 52 / 60 | 48 / 60 |
| 2 s | 60 / 60 | 52 / 60 |
| 3 s and full | all | all |

Most misses are clips in which no speech was found. This was clean speech, not the projector's remote, and mixed
Russian and English was not tested.

## Credits

[TinyASR and TinyLID](https://github.com/dkaraush/tinyasr) (Apache 2.0),
[model weights](https://huggingface.co/TelegramMessenger/TinyASR), and Silero VAD, which ships with them.

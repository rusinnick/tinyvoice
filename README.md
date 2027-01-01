# Tiny Voice

[![build](https://github.com/rusinnick/tinyvoice/actions/workflows/build.yml/badge.svg)](https://github.com/rusinnick/tinyvoice/actions/workflows/build.yml)

Talk to your TV in **English, Russian and many other languages**. Tiny Voice adds voice input and voice search to Android TVs and projectors,
including ones without Google services. Your speech is recognized on the device itself and is never sent anywhere.

## Quick start

1. **Download** `tinyvoice-<version>.apk` from the [latest release](https://github.com/rusinnick/tinyvoice/releases/latest).
2. **Install it** from a [flash drive](#install-from-a-flash-drive) or [with `adb`](#install-with-adb).
3. **Open Tiny Voice** and allow it to use the microphone.
4. **Tap a language row** on Tiny Voice's screen to enable it. Its speech model downloads the first time; you need the internet for this once.
   Green rows are in use. Tap one again to disable that language; its model file is removed when no other enabled language uses it.
5. **Hold the remote's mic button and speak.** The screen shows what it heard.

### Install from a flash drive

Copy the APK to the drive, open it in a file manager on the TV, and allow installing from unknown sources if asked.
Then continue from step 3.

Without a computer, two things depend on what your TV's settings offer:

- **The remote's mic button outside Tiny Voice.** Turn on **Tiny Voice mic button** in the accessibility settings
  (on stock Android TV: Device Preferences → Accessibility). Some TVs hide this.
- **Other apps' mic buttons.** Tiny Voice has to be the TV's voice recognizer. If the TV already has another one and no
  setting to change it, you need `adb`.

### Install with `adb`

With `adb` connected to the TV:

```sh
adb install -r tinyvoice-<version>.apk

# Note the current voice recognizer, so that you can go back to it
adb shell settings get secure voice_recognition_service

# Let other apps' mic buttons use Tiny Voice
adb shell settings put secure voice_recognition_service local.tinyvoice/local.tinyvoice.TinyRecognitionService

# Let the remote's mic button work everywhere
adb shell settings put secure enabled_accessibility_services local.tinyvoice/local.tinyvoice.KeyService
adb shell settings put secure accessibility_enabled 1
```

The `enabled_accessibility_services` command **replaces** the list of enabled accessibility services. If you use others,
add them to it, separated by `:`.

## Using it

**Hold the mic button on the remote while you speak.**

| Where | What to do | What happens |
|---|---|---|
| In an app | Press the app's mic, then hold the remote's mic button | The text goes into that app |
| Anywhere else | Hold the remote's mic button | You pick an app, and it searches there |
| Tiny Voice's own screen | Hold the remote's mic button | It shows the text, language and timing; tap the result to choose an app to search in |

Tiny Voice's own screen can play back its latest recording from memory and update the speech models.

## If something goes wrong

| Problem | What to try |
|---|---|
| "I didn't hear anything" | Keep the mic button held until you finish speaking. |
| "I didn't catch that" | Open Tiny Voice, try again and press **Play** to hear what the TV heard. |
| The mic button does nothing on Tiny Voice's screen | Your remote may send a different key. Select **Mic button**, then press your remote's mic button. |
| The mic button works only on Tiny Voice's screen | The accessibility service is off. See the install steps above. |
| An app's mic button doesn't use Tiny Voice | Tiny Voice isn't the TV's voice recognizer, or the app uses its own. See the install steps above. |
| SmartTube's mic button returns no text | A known problem, not fixed yet. You can try holding the remote's mic button without pressing SmartTube's, then picking SmartTube. |
| Asked to download the speech models | Open Tiny Voice and press **Download speech models**. |

## Will it work on my TV?

It is made for the XGIMI H6 4K projector (Android 9) and has not been tried on other devices. Another TV should work if
it has:

- Android 8 or newer, on an ARM processor that runs 32-bit apps, with NEON.
- A microphone that apps can record from, such as the one in the remote.

Tiny Voice knows you have stopped speaking by the exact silence that the H6 remote sends when its button is not held.
With a microphone that is always on, it may keep recording until the app stops it, or for 20 seconds.

Even on the H6, the test screen, app list, model download, hints and sound level have **not been tried yet**. A 5 second
phrase took about 1.4 s to recognize there.

## Privacy

- Speech is recognized on the TV. No audio or text leaves it.
- The internet checks the model list when Tiny Voice opens; speech files download only when you enable a language or request an update.
- Audio recordings are never saved. Tiny Voice's own screen holds its latest recording in memory for playback; `log.txt`
  keeps the last 5 recognitions to help find problems.
- The accessibility service sees key presses, not what is on the screen.

## Speech models

The models come from [Hugging Face](https://huggingface.co/TelegramMessenger/TinyASR). Each model covers a set of languages
and is about 30 to 40 MB. The screen lists languages individually, even when several share one model file. Tap a language to
enable or disable it; enabling downloads its model if needed, and green rows are active. A model file is removed when no enabled
language uses it, while the shared helpers remain. The list is checked for updates each time Tiny Voice's screen opens, and a
model with an update shows **Update**. An update is used only if the app can load it, but there is no way to go back to an older version.

## Removing it

With `adb`, put back the voice recognizer you noted during installation, then uninstall:

```sh
adb shell settings put secure voice_recognition_service <the one you noted>
adb uninstall local.tinyvoice
```

Without `adb`, uninstall it in the TV's app settings.

## Development

See [DEVELOPMENT.md](DEVELOPMENT.md) for building, testing and releasing.

## Credits

[TinyASR and TinyLID](https://github.com/dkaraush/tinyasr) by Telegram (Apache 2.0),
[model weights](https://huggingface.co/TelegramMessenger/TinyASR), and Silero VAD, which is published with them.

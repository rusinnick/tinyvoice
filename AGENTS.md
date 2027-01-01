# Notes for coding agents

Tiny Voice is an offline English/Russian `RecognitionService` for an XGIMI H6 projector. See `README.md` for what it does
and how to install it, and `DEVELOPMENT.md` for building and releasing.

## Layout

| Path | Role |
|---|---|
| `src/local/tinyvoice/TinyRecognitionService.java` | Recording, end-of-speech detection, callbacks to apps, hint, log |
| `src/local/tinyvoice/Engine.java` | Loads the models, normalizes gain, calls the native code |
| `src/local/tinyvoice/Panel.java` | UI and recognizer shared by the activities |
| `src/local/tinyvoice/RecognizeActivity.java` | Full-screen UI for `RECOGNIZE_SPEECH` |
| `src/local/tinyvoice/KeyService.java` | Accessibility service that catches the remote's mic key (F5 unless changed on the test screen) |
| `src/local/tinyvoice/ListenActivity.java` | Panel for the mic key; asks which app to search; the list is discovered, no app names in code |
| `src/local/tinyvoice/TestActivity.java` | Launcher entry: test recording and recognition on screen; manage speech model downloads and enablement |
| `src/local/tinyvoice/Models.java` | Downloads and updates the models from Hugging Face, only on request; reads the model list; no Android imports |
| `src/local/tinyvoice/Json.java` | Minimal JSON reader for model metadata and Hugging Face API responses; no Android imports |
| `jni/engine.c` | Language detection, then recognition; JNI entry points |
| `test/cli.c` | Runs the same engine on raw recordings |
| `build.sh` | Whole build, no Gradle |
| `setup-tools.sh` | Downloads pinned build tools into `../tools` |

`build/`, `third_party/`, `recordings/`, APKs and keystores are ignored by git.

## Testing on a PC

Test there first. After `./build.sh` has run once (it fetches TinyASR), from the repository root:

```sh
export RUSTUP_HOME=$PWD/../tools/rustup CARGO_HOME=$PWD/../tools/cargo
../tools/cargo/bin/cargo build --release --features c-api \
    --manifest-path third_party/tinyasr/Cargo.toml --target-dir "$PWD/build/host"
# models, fetched by the app's own downloader
../tools/jdk/bin/javac -d build/java src/local/tinyvoice/Json.java src/local/tinyvoice/Models.java test/local/tinyvoice/Download.java
../tools/jdk/bin/java -cp build/java local.tinyvoice.Download build/models en-ru-uk.tzf   # or another speech model, e.g. ja.tzf
gcc -O2 -Ithird_party/tinyasr/include -Ijni test/cli.c jni/engine.c \
    build/host/release/libtinyasr.a -lm -ldl -lpthread -o build/cli
build/cli build/models en-ru-uk.tzf 0 recording.pcm  # one speech model, gain (0 = same rule as the app); 16 kHz mono s16
```

There is no emulator setup: Android behaviour (toast, callbacks, mic) can only be checked on the device.

## The projector

- Do not install on it or switch its screen without asking; someone may be watching.
- `logcat` does not work (no system logger). The service writes its own log file:

  ```sh
  adb shell cat /sdcard/Android/data/local.tinyvoice/files/log.txt
  ```

- Audio recordings are never written to storage; the test screen keeps its latest recording in memory for playback only.
- `log.txt` contains recognized text. Do not commit or share it.

## Behaviour that must not regress

- **The remote sends exact silence** (|sample| <= 1) until its mic button is pressed. End-of-speech detection and the
  hint rely on this.
- **The remote's sound begins with a click.** `Engine.normalize` drops the first and the last 0.1 s of sound before
  setting the gain; `test/cli.c` does the same.
- **Hiss is reduced before recognition** (`engine_denoise`). On clips with added hiss it about doubled the words
  recognized, with no loss on clean ones. Stronger settings, or lower voice-detection thresholds with it, lost words.
- **`log.txt` keeps the last 5 recognitions only.**
- **Call `beginningOfSpeech()` only after recording.** Lampa gives up 4 s after it unless it gets partial results.
- **Stop for apps that never say stop:** 0.8 s of silence after sound, or 8 s with no sound. The hard limit is 20 s.
- **One language per recognition.** `tinylid_detect` chooses before `tinyasr` runs.
- **Languages are enabled individually** (tap rows on the test screen; green means active, saved as `Engine.enabled`).
  Enabling a language downloads its model if needed. Multiple languages can share one speech file; disabling a language
  removes that file only when no other enabled language uses it. Recognition picks among enabled, downloaded language codes
  (`Engine.recognize`: `names` → `detect` → `locate`), then loads the model for the picked language. A switch reloads that model,
  which takes a few seconds on the projector. The helpers (`silero_vad.onnx`, `tinylid.bin`) are always needed.
- **Which languages tinylid picks from:** one name per enabled base language (`uz-Latn` and `uz-Cyrl` are `uz`), because it
  cannot hear spelling. Ukrainian is a candidate only when it is enabled. In our test clip, Russian speech was then taken
  for Ukrainian; this was accepted.
- **The list is checked when the test screen opens** (`Models.checkList`, downloads nothing). Rows show `update available`
  when the checksum on Hugging Face differs from `installed.txt`.
- **A model is enabled only after it passes `engine_check`**, and only then is it saved.
- Rust must be built for ARM with `+neon`, or the build fails.
- TinyASR is pinned to a commit in `build.sh`; the models are whatever Hugging Face has when the user enables a language or requests an update, so PC tests may use newer ones than a device.
- The internet checks model metadata when the test screen opens; speech files download only after the user enables a language or requests an update. Never send audio or text anywhere.
- Sign updates with the existing `signing.keystore`.
- `KeyService` must ignore the mic key while an app's own mic is recording.
- Raise `versionCode` in `AndroidManifest.xml` for each installed change.

## Open problem

SmartTube's own mic button returns no text. It does reach the service: one attempt was cancelled by SmartTube and two
produced empty text. Audio is not saved; capture `log.txt` right after another SmartTube attempt to see the service outcome.

## Measured and rejected

TinyLID's padded "exact" mode (`tinylid_predict` with `exact=1`) was no more accurate than `tinylid_detect` on 1-3 s
English and Russian clips, and about 0.25 s slower on a PC.

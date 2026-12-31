# Tiny Voice

Offline English and Russian speech recognition for an Android 9 projector (XGIMI H6, 32-bit ARM), built on
[TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0). It provides an Android `RecognitionService` and answers
`android.speech.action.RECOGNIZE_SPEECH`, so apps' own mic buttons can use it.

On this projector the remote's mic sends sound only once its mic button is pressed.

## Build

`./build.sh` builds `tinyvoice.apk` without Gradle. It clones TinyASR and its models into `third_party/` and expects
these in `../tools`: `jdk`, `build-tools`, `platform` (`android.jar`), the Android NDK under `x_ndk`, and `rustup` +
`cargo` with the `armv7-linux-androideabi` target.

It creates `debug.keystore` on the first build. Keep it: updates must be signed with the same key.

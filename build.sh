#!/usr/bin/env bash
# Builds tinyvoice.apk without Gradle. Needs ../tools: jdk, build-tools, platform, x_ndk, rustup + cargo
# (with the armv7-linux-androideabi target).
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
tools=$here/../tools
src=$here/third_party/tinyasr
commit=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
export JAVA_HOME=$tools/jdk
export RUSTUP_HOME=$tools/rustup CARGO_HOME=$tools/cargo
export PATH=$JAVA_HOME/bin:$CARGO_HOME/bin:$PATH
bt=$tools/build-tools
jar=$tools/platform/android.jar
cc=$(echo "$tools"/x_ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin)/armv7a-linux-androideabi24-clang
out=$here/build/apk
key=$here/debug.keystore

# TinyASR source and the three models used, at a fixed commit.
if [ ! -d "$src" ]; then
    git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr "$src"
    git -C "$src" sparse-checkout set --no-cone '/*' '!/web' '!/models/*' \
        /models/en-ru-uk.tzf.gz /models/silero_vad.onnx.gz /models/tinylid.bin.gz
    git -C "$src" checkout -q "$commit"
fi

# The ARM kernels need NEON, which this Rust target leaves off by default.
RUSTFLAGS="-C target-feature=+v7,+neon" cargo build --release --features c-api \
    --manifest-path "$src/Cargo.toml" --target armv7-linux-androideabi --target-dir "$here/build/arm"
lib=$here/build/arm/armv7-linux-androideabi/release/libtinyasr.a
native=(-O2 -mfpu=neon -I"$src/include" -I"$here/jni")

rm -rf "$out"
mkdir -p "$out/classes" "$out/dex" "$out/lib/armeabi-v7a" "$out/assets"

"$cc" "${native[@]}" -shared -fPIC -Wl,--gc-sections -s -o "$out/lib/armeabi-v7a/libtinyvoice.so" \
    "$here/jni/engine.c" "$lib" -lm -ldl
# Command-line test of the same engine, to run on the projector from adb shell.
"$cc" "${native[@]}" -s -o "$here/build/cli-arm" "$here/test/cli.c" "$here/jni/engine.c" "$lib" -lm -ldl

# Not named .gz: the packaging tools treat that suffix specially.
for f in en-ru-uk.tzf silero_vad.onnx tinylid.bin; do cp "$src/models/$f.gz" "$out/assets/$f.pack"; done

"$bt/aapt2" compile --dir "$here/res" -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" -A "$out/assets" -0 pack -o "$out/base.apk" "$out/res.zip"
javac -nowarn --release 8 -cp "$jar:$bt/core-lambda-stubs.jar" -d "$out/classes" "$here"/src/local/tinyvoice/*.java
"$bt/d8" --release --min-api 24 --lib "$jar" --output "$out/dex" "$out"/classes/local/tinyvoice/*.class
(cd "$out/dex" && zip -q ../base.apk classes.dex)
(cd "$out" && zip -qr base.apk lib)
"$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"

# Keep this keystore: updates must be signed with the same key.
[ -f "$key" ] || keytool -genkeypair -keystore "$key" -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Tiny Voice"
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out "$here/tinyvoice.apk" "$out/aligned.apk"
"$bt/apksigner" verify "$here/tinyvoice.apk"
echo "Built $here/tinyvoice.apk"

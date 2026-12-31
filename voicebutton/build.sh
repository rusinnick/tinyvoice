#!/usr/bin/env bash
# Builds voicebutton.apk without Gradle, using the tools in ../../tools (see ../setup-tools.sh).
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
tools=$here/../../tools
export JAVA_HOME=$tools/jdk
export PATH=$JAVA_HOME/bin:$PATH
bt=$tools/build-tools
jar=$tools/platform/android.jar
out=$here/build
key=$here/debug.keystore

rm -rf "$out"
mkdir -p "$out/classes" "$out/dex"

"$bt/aapt2" compile --dir "$here/res" -o "$out/res.zip"
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" -o "$out/base.apk" "$out/res.zip"
javac -nowarn --release 8 -cp "$jar" -d "$out/classes" "$here"/src/local/voicebutton/*.java
"$bt/d8" --release --min-api 24 --lib "$jar" --output "$out/dex" "$out"/classes/local/voicebutton/*.class
(cd "$out/dex" && zip -q ../base.apk classes.dex)
"$bt/zipalign" -f 4 "$out/base.apk" "$out/aligned.apk"

# Keep this keystore: updates must be signed with the same key.
[ -f "$key" ] || keytool -genkeypair -keystore "$key" -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Voice Button"
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out "$here/voicebutton.apk" "$out/aligned.apk"
"$bt/apksigner" verify "$here/voicebutton.apk"
echo "Built $here/voicebutton.apk"

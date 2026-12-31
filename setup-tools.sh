#!/usr/bin/env bash
# Downloads the tools build.sh needs into ../tools (about 1 GB of downloads). Linux x86_64 only.
# Nothing is installed system-wide. Tools that are already there are left alone.
# The Android SDK packages are under Google's terms: https://developer.android.com/studio/terms
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
mkdir -p "$here/../tools/dl"
tools=$(cd "$here/../tools" && pwd)
dl=$tools/dl
google=https://dl.google.com/android/repository

for cmd in curl unzip zip tar git gcc sha256sum; do
    command -v "$cmd" >/dev/null || { echo "Please install $cmd first." >&2; exit 1; }
done

# fetch <file> <sha256> <url>
fetch() {
    [ -f "$dl/$1" ] || { curl -fL --retry 3 -o "$dl/$1.part" "$3" && mv "$dl/$1.part" "$dl/$1"; }
    echo "$2  $dl/$1" | sha256sum -c --quiet || { echo "Delete $dl/$1 and run this again." >&2; exit 1; }
}

# unpack <file> <directory inside the archive> <destination>
unpack() {
    local tmp
    tmp=$(mktemp -d "$tools/unpack.XXXXXX")
    case $1 in
        *.zip) unzip -q "$dl/$1" -d "$tmp" ;;
        *) tar -xzf "$dl/$1" -C "$tmp" ;;
    esac
    mkdir -p "$(dirname "$3")"
    mv "$tmp/$2" "$3"
    rm -rf "$tmp"
}

if [ ! -e "$tools/jdk" ]; then
    fetch jdk.tgz 0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4 \
        https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz
    unpack jdk.tgz jdk-17.0.21.1+2 "$tools/jdk"
fi
if [ ! -e "$tools/build-tools" ]; then
    fetch bt.zip e858c4b60069d0431051b225d384413b1643e1289b00a4825aed347f25bd510f $google/build-tools_r34-linux.zip
    unpack bt.zip android-14 "$tools/build-tools"
fi
if [ ! -e "$tools/platform" ]; then
    fetch plat.zip 8452dbbf9668a428abb243c4f02a943b7aa83af3cca627629a15c4c09f28e7bd $google/platform-28_r06.zip
    unpack plat.zip android-9 "$tools/platform"
fi
if [ ! -e "$tools/x_ndk/android-ndk-r27d" ]; then
    fetch android-ndk-r27d-linux.zip 601246087a682d1944e1e16dd85bc6e49560fe8b6d61255be2829178c8ed15d9 \
        $google/android-ndk-r27d-linux.zip
    unpack android-ndk-r27d-linux.zip android-ndk-r27d "$tools/x_ndk/android-ndk-r27d"
fi
if [ ! -x "$tools/cargo/bin/cargo" ]; then
    fetch rustup-init dd881cd289f588cae10e098b675fe77e2dc66cba7246a2ef2381f33a0f363c13 \
        https://static.rust-lang.org/rustup/archive/1.29.4/x86_64-unknown-linux-gnu/rustup-init
    chmod +x "$dl/rustup-init"
    RUSTUP_HOME=$tools/rustup CARGO_HOME=$tools/cargo "$dl/rustup-init" -y --no-modify-path \
        --profile minimal --default-toolchain 1.101.0 --target armv7-linux-androideabi
fi
echo "Tools are ready in $tools"

# Development

## Build

On Linux x86_64 with `git`, `curl`, `unzip`, `zip` and `gcc`:

```sh
./setup-tools.sh   # once: JDK 17, Android build tools 34, platform 28, NDK r27d, Rust 1.101, into ../tools
./build.sh         # tinyvoice.apk
```

No Gradle. The first build clones TinyASR, at a pinned commit, into `third_party/`, and creates `signing.keystore`.
**Keep it:** Android accepts an update only if it is signed with the same key. For the same reason, your own build cannot
update an installed release; uninstall that first.

Testing on a PC is described in [AGENTS.md](AGENTS.md).

## Language detection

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
7 days. To publish a release, raise `versionCode` and `versionName` in `AndroidManifest.xml`, then push a tag that matches
`versionName`:

```sh
git tag v<versionName> && git push origin v<versionName>
```

Releases need your signing key as a repository secret. Without it, the build is signed with a throwaway key, which
cannot update an installed app, and a tag build fails instead of releasing:

```sh
base64 -w0 signing.keystore | gh secret set SIGNING_KEYSTORE_BASE64
```

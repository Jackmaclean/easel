# Easel

Easel (on-phone SDXL image maker) and Easel Stories. The branch `main` is the current version.
Based on xororz/local-dream, under that project's license (see LICENSE): personal, non-commercial use.

## Where things are
- `app/src/main/java/io/github/xororz/localdream/` - the app (Kotlin)
- `app/src/main/assets/stories/` - Easel Stories (HTML and JavaScript)
- `app/src/main/cpp/` - the picture engine (C++)
- `app/src/main/assets/easel/` - the small AI models inside the app (`lama.mnn` is in Git LFS)
- `easel-extras/relay/` - the Cloudflare Worker that links Claude and Grok to the phone
- `easel-extras/easel_llm/` - source of `libeasel_llm.so`, the story AI on the phone
- `easel-extras/tools/` - scripts that made or converted models
- `easel-extras/patches/` - a small change in an outside library

## Build
1. `git clone --recurse-submodules`, then `git lfs pull`.
2. Apply the patch: `git -C app/src/main/cpp/3rdparty/tokenizers-cpp apply ../../../../../../easel-extras/patches/tokenizers-cpp.patch`
3. Picture engine: `cd app/src/main/cpp && cmake --preset android-release && cmake --build --preset android-release`,
   then copy `build/android/bin/arm64-v8a/libstable_diffusion_core.so` to `app/src/main/jniLibs/arm64-v8a/`. Gradle does not do this.
   A built copy is in the repo, so this step is only needed after a change in the C++ code.
4. App: `./gradlew :app:assembleBasicDebug`

## Not in this repo, on purpose
- The signing key (`easel-signing-key.jks`). An update installs over the old app only when it is signed with this key.
- The relay token, the home server key and the Civitai key.

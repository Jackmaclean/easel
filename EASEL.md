# Easel

Geoffrey's on-phone image app (fork of xororz/local-dream). Runs SD 1.5 models and LoRAs on the phone
and takes jobs from Claude through the Cloudflare relay (`easel-extras/relay`).

## Build
- Android SDK + NDK r28. `./gradlew :app:assembleBasicDebug` → `app/build/outputs/apk/basic/debug/Easel-<version>.apk`.
- Native engine: `app/src/main/cpp` (CMake/ninja, arm64). The built library is committed in
  `app/src/main/jniLibs/arm64-v8a/` so the APK builds without rebuilding native code.
- Submodules: `git submodule update --init --recursive`, then apply `easel-extras/patches/tokenizers-cpp.patch`
  inside `app/src/main/cpp/3rdparty/tokenizers-cpp`.
- `app/src/main/assets/easel/lama.mnn` is stored with Git LFS (105 MB).

## Signing
The signing key `app/keystore.jks` is NOT in this repo. Geoffrey has a copy (easel-signing-key.jks).
Put it at `app/keystore.jks` before building, or installs over the current app will fail.

## Parts
- `easel-extras/relay`: Cloudflare Worker + D1 relay between Claude (MCP connector) and the phone.
  Deploy with `npm install && npx wrangler deploy`. Only the token's SHA-256 is in the code.
- `easel-extras/easel_llm`: the on-phone language helper runner (MNN LLM).
- Claude tools the phone offers: `app/src/main/java/io/github/xororz/localdream/service/EaselToolSchemas.kt`.

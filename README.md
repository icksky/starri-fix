# StarriFix (LSPosed Module)

An LSPosed module that fixes two Android 14–17 compatibility bugs in **Starri** (`team.nex.starri`, `v2025.04.19`, `targetSdkVersion=34`) without modifying or re-signing the original APK (preserving Google Sign-In and Google Play Billing).

## Root Causes Fixed

1. **Startup Native Crash (`SIGABRT`) — Outdated Firebase C++ SDK `10.1.1`**
   - `libFirebaseCppApp-10_1_1.so` (`firebase::util::CacheEmbeddedFiles`) extracts embedded `.jar` files (`app_resources_lib.jar`, `google_api_resources_lib.jar`, etc.) into `/data/data/team.nex.starri/cache/` with writable permissions (`0600`) without calling `File.setReadOnly()`.
   - On Android 14+ with `targetSdkVersion >= 34`, `DexClassLoader` rejects writable dex/jar files and returns `null`, causing `firebase::util::FindClassInFiles` to crash with `JNI DETECTED ERROR IN APPLICATION: obj == null in call to CallObjectMethodV`.
   - **Fix**: Hooks `dalvik.system.DexClassLoader.<init>` and calls `File.setReadOnly()` on writable dex/jar paths before loading.

2. **Infinite Loading After Google Sign-In — Outdated Braze SDK `v15.0.0`**
   - `bo.app.m1.<init>` registers the custom broadcast `team.nex.starri.intent.BRAZE_SESSION_SHOULD_SEAL` using the legacy 2-arg `Context.registerReceiver()` without `RECEIVER_EXPORTED` / `RECEIVER_NOT_EXPORTED`.
   - On Android 14+ with `targetSdkVersion >= 34`, this throws `SecurityException` during Braze initialization, leaving `BrazeUser` `null`. After Google/PlayFab login succeeds, `PlayFabBackendController+LoginHandler.PerformLogin` calls `BrazeAndroidPlatform.SetCustomUserAttribute`, throwing an unhandled `System.NullReferenceException` and freezing the login UI.
   - **Fix**: Hooks `android.app.ContextImpl.registerReceiver` (2-arg and 4-arg overloads) on API 34+ and forwards non-`android.*` custom broadcast registrations with `Context.RECEIVER_NOT_EXPORTED`.

## Usage

1. Build or download `StarriFix-LSPosed-v1.0.apk` and install it.
2. Open **LSPosed Manager** → **Modules** → enable **StarriFix (Android 17)** and keep scope set to **Starri (`team.nex.starri`)**.
3. Force-stop **Starri** and launch it again.
4. Verify logs via `adb logcat -d -s StarriFix` (or `logcat -d -s StarriFix` in a root shell).

## Build

Requires JDK 17+ and local Android build tools (`android.jar`, `aapt2`, `D8`, `apksig`, Xposed API `82`) configured in `build.py`:

```bash
python build.py
```

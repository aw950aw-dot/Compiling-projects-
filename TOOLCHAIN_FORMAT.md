# Offline toolchain ZIP format

The app does not download build tools at build time. Import a ZIP with this layout:

```
offline-toolchain.zip
├── builder-toolchain.json
├── jdk/
│   ├── bin/java
│   └── ...
├── gradle/
│   ├── bin/gradle
│   └── lib/...
├── android-sdk/
│   ├── platforms/android-34/android.jar
│   ├── build-tools/34.0.4/aapt2
│   └── ...
└── gradle-user-home/
    └── caches/modules-2/...
```

Example manifest:

```json
{
  "formatVersion": 1,
  "architecture": "aarch64",
  "jdkHome": "jdk",
  "gradleHome": "gradle",
  "androidSdk": "android-sdk",
  "gradleUserHome": "gradle-user-home"
}
```

## Important compatibility requirements

1. The JDK and native Android Build Tools must be compiled for Android/Termux on the target ABI. A JDK downloaded for desktop Linux (glibc) will not run directly on Android (bionic).
2. The Gradle distribution must run using the Android shell/runtime included in the bundle. It must not rely on a wrapper download.
3. The SDK must include at least one Android platform and an ARM64 Android-compatible `aapt2`. The builder passes `android.aapt2FromMavenOverride` to Gradle to avoid using a desktop-host aapt2 binary.
4. The Gradle user home must already contain the Android Gradle Plugin and every plugin/library required by the project. The cache is not universal: a project that needs an uncached artifact will fail in offline mode with a Gradle dependency-resolution error.
5. The bundle is imported and extracted into internal app storage because executable binaries on a removable SD card are not dependable. The project workspace can be redirected to the SD card.

The first version runs `:app:assembleDebug` when the project contains an `app` folder, otherwise it runs root `assembleDebug`. NDK/C++ builds and custom build workflows are outside the first version's support scope.

# Pocket APK Builder

A lightweight Android front-end for importing an Android Gradle project ZIP, running a local offline Gradle build, and saving/sharing/installing the resulting APK.

## Current state

This repository contains the first app MVP and a GitHub Actions workflow that compiles the Android application itself. The UI, ZIP extraction safety checks, project detection, build progress display, ETA estimate, build log and APK output actions are implemented.

**The Android build toolchain bundle is not yet shipped by this repository.** Until a compatible ARM64-on-Android bundle is prepared and imported in the app, the app cannot compile arbitrary Android projects. Do not treat the current debug APK as a complete offline compiler.

## Build the app

GitHub Actions builds `app-debug.apk` on pushes to `main`. Open the repository's **Actions** tab and download the `pocket-apk-builder-debug` artifact.

## Toolchain bundle required by the app

Import a ZIP containing `builder-toolchain.json` and the following components:

- A JDK built for Android/Termux on the target CPU architecture (ARM64 for the Fanvace M36 Plus); a desktop Linux JDK is not compatible.
- A Gradle distribution whose `bin/gradle` script works with the included Android shell/runtime.
- Android SDK platforms and Android Build Tools containing `android.jar` and ARM64-compatible `aapt2`.
- A populated Gradle user home/cache containing the Android Gradle Plugin and the project's required dependencies.

See [TOOLCHAIN_FORMAT.md](TOOLCHAIN_FORMAT.md) for the exact manifest and directory layout.

Offline compilation is project-dependent: the required plugins, libraries and Gradle distribution must already be in the local cache. A generic SDK alone does not make every ZIP buildable offline.

## Device and storage notes

- Minimum supported Android version in this MVP: Android 8.0 (API 26).
- The build process is intentionally limited to two Gradle workers and a 768 MB Gradle heap to reduce memory pressure on 4 GB devices.
- Keep the app in the foreground during a build in this MVP.
- Project files can be placed in the app-specific directory on a removable SD card when available. Executable JDK/Gradle/SDK tools are copied to internal app storage; running native binaries from a normal removable SD card is not reliable.
- Native NDK/C++ projects are not supported by the first build-engine implementation.

## Security and reliability

- ZIP extraction blocks absolute paths and path traversal and applies expanded-size and entry-count limits.
- The build is launched with Gradle `--offline`; it does not silently download dependencies.
- Build output is kept in the app's private directory. Sharing uses a read-only content provider; saving uses Android's document picker.
- Build progress and ETA are estimates based on Gradle task output. They are not byte-accurate percentages and may remain unchanged during a long task.

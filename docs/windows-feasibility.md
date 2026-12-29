# Windows feasibility

First Sin / DualPlay is an Android app. The phone and TV builds are produced on Linux.

## What works on Windows

- Reading the repository, editing Kotlin/Compose UI, and reviewing logs.
- Installing a CI-built APK with the Windows `adb.exe`.
- WSL2 Ubuntu can host the same Linux build if the repo stays on the WSL filesystem.

## What does not work as a native Windows build

- `lib/protobuf` expects a Unix `protoc`.
- `cmake/OpenSSLExternalProject.cmake` runs `Configure` and `make` with a Unix PATH.
- Gradle native compilation is documented for Linux only. A Windows checkout with CRLF breaks `gradlew` and shell scripts.

## Practical path

Use WSL2 Ubuntu for compilation, and Windows only for the USB-connected phone and `adb`. Do not patch the native CMake files to force a Windows build.

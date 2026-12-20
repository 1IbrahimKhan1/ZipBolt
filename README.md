# ZipBolt

Fast, offline, and customizable archive manager for Android — built with a hardened Rust core (`zipbolt-core`) and a Material 3 Jetpack Compose UI.

## Features

- **Fast Rust engine (via JNI)**: Buffered native archive processing for browsing, testing, compressing, and extracting archives without blocking the UI.
- **Wide format support**:
  - Read & extract: `.zip`, `.7z`, `.tar`, `.tar.gz` (`.tgz`), `.tar.zst` (`.tzst`), `.tar.bz2` (`.tbz2`), `.tar.xz` (`.txz`), `.apk`, `.jar`, `.cbz`
  - Create: `ZIP` (Store, Deflate, Zstd with optional AES-256 encryption), `TAR`, `TAR.GZ`, `TAR.BZ2`, `TAR.XZ`, `TAR.ZST`, and `7Z`
- **Offline Zero-Trust Security Shield**:
  - Zero `INTERNET` permission — completely offline with no telemetry or ads
  - Pre-extract scan for suspicious executables, double-extension spoofing (e.g., `.jpg.apk`), and zip-bomb compression ratios
  - Zip-Slip path traversal protection and NUL-byte / drive-prefix blocking
  - Symlink, FIFO, and device-node blocking during extraction and 7z creation
  - Optional CRC32 integrity verification on extract and archive testing
- **File management**:
  - Async folder browsing with quick bookmarks (`Internal`, `Downloads`, `Documents`, `DCIM`, `Pictures`, `Music`)
  - Sort by Name, Size, or Type (ascending/descending) with folders-on-top toggle
  - Search filter with one-tap clear
  - New Folder, Rename, Copy/Move/Paste (with self-recursion guards), Delete (with result summary), and Properties/Info dialog
  - File splitting (`.001`, `.002`, …) and one-tap joining
  - Copyable CRC32 and SHA-256 checksums
- **Customization & polish**:
  - Material You dynamic color support (Android 12+) plus built-in themes (`Dark Obsidian`, `AMOLED Black`, `Nord`, `Matrix Emerald`, `Light Paper`) and custom accent hex support
  - Adjustable list density (`Compact`, `Comfortable`, `Spacious`) and font scale
  - Fluid Compose animations and haptic feedback on long-press selection
  - Password visibility toggles in Extract and Compress dialogs
  - Automatic 24-hour cleanup of temporary incoming archive files

## Download

Grab the latest **`ZipBolt.apk`** from the **Releases** tab on the right side of this repository.

## Building

APKs are built automatically with GitHub Actions (`.github/workflows/build-apk.yml`):

- Pushing updates triggers a CI build for `arm64-v8a`, `armeabi-v7a`, and `x86_64`.
- Publishing a version tag (for example `v0.5.0`) builds and attaches **`ZipBolt.apk`** to that release.

## Permissions

- **All Files Access (`MANAGE_EXTERNAL_STORAGE`)**: Used to browse, create, and extract archives anywhere on device storage.
- **No Internet Access**: ZipBolt does not request the `INTERNET` permission.

## License

All Rights Reserved.

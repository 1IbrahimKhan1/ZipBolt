# ⚡ ZipBolt

**ZipBolt** is a fast, offline, security-hardened archive manager and file browser for Android. Inspired by ZArchiver, it pairs a native **Rust core engine** (`libzipbolt_core.so` via JNI) with a clean, customizable **Kotlin + Jetpack Compose (Material 3)** interface.

---

## ✨ Features

- **Native Rust Performance**: Compiled with fat LTO and 256 KB buffered streaming I/O for fast compression and extraction on modern Android flash storage.
- **Broad Format Support**: Read and create `.zip` (Store, Deflate, Bzip2, Zstd, optional AES-256 encryption), `.tar`, `.tar.gz`, `.tar.zst`, `.tar.bz2`, `.tar.xz`, and `.7z`.
- **Browse Inside Archives**: Open and navigate archives like regular folders before deciding what to extract.
- **Split & Join Large Files**: Break large files into `.001`, `.002`, ... parts and merge them back anytime.
- **Customizable UI**: 5 built-in themes (**Dark Obsidian**, **AMOLED Black**, **Nord**, **Matrix Emerald**, **Light Paper**), custom accent hex override, adjustable list density, and font scaling.
- **Power Utilities**: Quick bookmark chips (`Internal`, `Downloads`, `Documents`, `DCIM`, `Pictures`, `Music`), live operation cancellation, batch delete, and integrity verification (CRC32 + SHA-256).

## 🛡️ Security Shield (100% Offline)

- **Zero `INTERNET` permission** — cannot access the network, send telemetry, or exfiltrate files.
- **Disabled backups & cleartext traffic** (`allowBackup="false"`, `usesCleartextTraffic="false"`).
- **Pre-extract risk scanner** — warns before extracting archives containing executables/scripts, double-extension spoofing (e.g., `.pdf.apk`), encrypted executables, or abnormal compression ratios.
- **Zip-Bomb & Zip-Slip protection** — enforces real-time size/entry/ratio limits, blocks path traversal (`..`, absolute paths, NUL bytes), skips symlinks/FIFOs/device nodes, verifies CRC32 on extract, and wraps JNI calls with `catch_unwind` to prevent crashes from malformed files.

## 📲 Download / Build

### GitHub Actions (Recommended)
1. Open the **Actions** tab in this repository.
2. Select **Build ZipBolt APK** → **Run workflow** (or open the latest completed run).
3. Download the **`ZipBolt-debug-apk`** artifact, unzip it, and install `app-debug.apk` on your Android device.

### Local Build (Windows)
Requires **Rust** (`rustup.rs`), **Android Studio** (with **NDK** installed), and `cargo-ndk`:
```powershell
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
.\build-rust.ps1

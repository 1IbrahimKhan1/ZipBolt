# ZipBolt for Android (v0.2.0 — Hardened Edition)

A fast, customizable, **security-hardened ZArchiver-inspired archive manager for Android** powered by a native **Rust engine** (`libzipbolt_core.so` via JNI) with a **Kotlin + Jetpack Compose (Material 3)** UI.

## Option 1: Build in the Cloud with GitHub Actions (No Android Studio Needed)

1. Create a new repository on [GitHub](https://github.com/new) (private or public).
2. Unzip `zipbolt-android.zip` and upload all files inside `zipbolt-android/` to the root of that repo (including the hidden `.github/workflows/build-apk.yml` folder).
3. Open the **Actions** tab in your GitHub repo.
4. Click **Build ZipBolt APK** → **Run workflow** (it also runs automatically on push to `main`).
5. Once the green checkmark finishes, open the run, scroll to **Artifacts**, download **`ZipBolt-debug-apk`**, unzip it, and install `app-debug.apk` on your Android phone!

## Option 2: Build Locally on Windows

1. Install **Rust** via [rustup.rs](https://rustup.rs/) and **Android Studio** (with **NDK (Side by side)** in SDK Manager).
2. Run:
   ```powershell
   rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
   cargo install cargo-ndk
   cd zipbolt-android
   .\build-rust.ps1
   ```
3. Open `zipbolt-android` in Android Studio, sync Gradle, and click **Run** or **Build APK(s)**.

## Security Shield & Features

- **100% offline**: zero `INTERNET` permission, `allowBackup="false"`, `usesCleartextTraffic="false"`.
- **Pre-extract risk scanner**: flags executables/scripts, double-extension spoofing (`.pdf.apk`), password-protected executables, and suspicious compression ratios before extraction.
- **Zip-bomb & Zip-Slip protection**: real-time byte/ratio/entry caps, path traversal blocking, symlink/FIFO/device-node blocking, CRC32 verification on extract, and panic-safe JNI (`catch_unwind`).
- **Fast & customizable**: 256 KB buffered streaming I/O with fat LTO, split/join (`.001` parts), live cancellation, quick bookmark chips, batch delete, 5 built-in themes (including **AMOLED Black**), custom accent hex, density, and font scaling.

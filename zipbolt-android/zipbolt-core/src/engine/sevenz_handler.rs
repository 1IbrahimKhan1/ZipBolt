use anyhow::{bail, Result};
use sevenz_rust::{compress_to_path, Password, SevenZReader};
use std::fs::{self, File};
use std::io::{BufWriter, Read, Write};
use std::path::{Path, PathBuf};

use super::{is_cancelled, resolve_conflict, IO_BUFFER_SIZE};
use crate::formats::{ArchiveEntry, ConflictPolicy};
use crate::security::{safe_join, BombGuard, SecurityPolicy};

pub fn list_7z(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let pw = password
        .filter(|s| !s.is_empty())
        .map(Password::from)
        .unwrap_or_else(Password::empty);
    let reader = SevenZReader::open(path, pw)?;
    let mut entries = Vec::new();
    for entry in &reader.archive().files {
        entries.push(ArchiveEntry {
            path: entry.name().replace('\\', "/"),
            is_dir: entry.is_directory(),
            size: entry.size(),
            compressed_size: entry.size(),
            encrypted: entry.has_stream() && password.is_some(),
            crc32: if entry.has_crc {
                Some(entry.crc as u32)
            } else {
                None
            },
            modified: if entry.has_last_modified_date {
                Some(format!("{}", entry.last_modified_date))
            } else {
                None
            },
        });
    }
    Ok(entries)
}

/// Hardened 7z extraction enforcing Zip-Slip guard, BombGuard limits, conflict policy, and cancellation.
pub fn extract_7z(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    conflict_policy: ConflictPolicy,
    security_policy: &SecurityPolicy,
) -> Result<()> {
    let pw = password
        .filter(|s| !s.is_empty())
        .map(Password::from)
        .unwrap_or_else(Password::empty);
    let mut reader = SevenZReader::open(archive_path, pw)?;
    let mut guard = BombGuard::new(security_policy);
    let mut buf = vec![0u8; IO_BUFFER_SIZE];
    let mut abort_err: Option<anyhow::Error> = None;

    reader.for_each_entries(|entry, r| {
        if is_cancelled() {
            abort_err = Some(anyhow::anyhow!("Operation cancelled by user."));
            return Ok(false);
        }

        let target = match safe_join(dest_dir, entry.name()) {
            Ok(p) => p,
            Err(e) => {
                abort_err = Some(e);
                return Ok(false);
            }
        };

        if let Err(e) = guard.check_new_entry(entry.size(), entry.size()) {
            abort_err = Some(e);
            return Ok(false);
        }

        if entry.is_directory() {
            if let Err(e) = fs::create_dir_all(&target) {
                abort_err = Some(e.into());
                return Ok(false);
            }
            return Ok(true);
        }

        let Some(final_path) = resolve_conflict(target, conflict_policy) else {
            return Ok(true);
        };

        if let Some(parent) = final_path.parent() {
            if let Err(e) = fs::create_dir_all(parent) {
                abort_err = Some(e.into());
                return Ok(false);
            }
        }

        let mut out = match File::create(&final_path) {
            Ok(f) => BufWriter::with_capacity(IO_BUFFER_SIZE, f),
            Err(e) => {
                abort_err = Some(e.into());
                return Ok(false);
            }
        };

        let mut file_written = 0u64;
        let mut hasher = if security_policy.verify_crc_on_extract && entry.has_crc {
            Some(crc32fast::Hasher::new())
        } else {
            None
        };

        loop {
            if is_cancelled() {
                drop(out);
                let _ = fs::remove_file(&final_path);
                abort_err = Some(anyhow::anyhow!("Operation cancelled by user."));
                return Ok(false);
            }
            let n = match r.read(&mut buf) {
                Ok(n) => n,
                Err(e) => {
                    drop(out);
                    let _ = fs::remove_file(&final_path);
                    abort_err = Some(e.into());
                    return Ok(false);
                }
            };
            if n == 0 {
                break;
            }
            if let Err(e) = guard.record_bytes(file_written, n as u64) {
                drop(out);
                let _ = fs::remove_file(&final_path);
                abort_err = Some(e);
                return Ok(false);
            }
            file_written += n as u64;
            if let Some(h) = &mut hasher {
                h.update(&buf[..n]);
            }
            if let Err(e) = out.write_all(&buf[..n]) {
                drop(out);
                let _ = fs::remove_file(&final_path);
                abort_err = Some(e.into());
                return Ok(false);
            }
        }

        if let Err(e) = out.flush() {
            let _ = fs::remove_file(&final_path);
            abort_err = Some(e.into());
            return Ok(false);
        }

        if let Some(h) = hasher {
            let expected = entry.crc as u32;
            let actual = h.finalize();
            if actual != expected {
                let _ = fs::remove_file(&final_path);
                abort_err = Some(anyhow::anyhow!(
                    "CRC32 integrity mismatch on {} — file removed for safety.",
                    entry.name()
                ));
                return Ok(false);
            }
        }

        Ok(true)
    })?;

    if let Some(err) = abort_err {
        return Err(err);
    }
    Ok(())
}

/// Create a 7z archive using Android's writable app `cache_dir` (never hardcoded `/tmp`).
pub fn create_7z(
    sources: &[PathBuf],
    output_path: &Path,
    cache_dir: Option<&Path>,
) -> Result<()> {
    if is_cancelled() {
        bail!("Operation cancelled by user.");
    }
    if sources.len() == 1 {
        compress_to_path(&sources[0], output_path)?;
        return Ok(());
    }

    let base_temp = cache_dir
        .map(Path::to_path_buf)
        .or_else(|| output_path.parent().map(Path::to_path_buf))
        .unwrap_or_else(std::env::temp_dir);

    let stage = base_temp.join(format!("zipbolt_7z_stage_{}", std::process::id()));
    let _ = fs::remove_dir_all(&stage);
    fs::create_dir_all(&stage)?;

    for src in sources {
        if is_cancelled() {
            let _ = fs::remove_dir_all(&stage);
            bail!("Operation cancelled by user.");
        }
        let Ok(meta) = fs::symlink_metadata(src) else {
            continue;
        };
        if meta.file_type().is_symlink() {
            continue;
        }
        if let Some(name) = src.file_name() {
            let dst = stage.join(name);
            if meta.is_dir() {
                copy_dir_recursive(src, &dst)?;
            } else if meta.is_file() {
                fs::copy(src, dst)?;
            }
        }
    }

    let res = compress_to_path(&stage, output_path);
    let _ = fs::remove_dir_all(&stage);
    res?;
    Ok(())
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<()> {
    fs::create_dir_all(dst)?;
    for entry in fs::read_dir(src)? {
        let entry = entry?;
        let ftype = entry.file_type()?;
        if ftype.is_symlink() {
            continue;
        }
        let target = dst.join(entry.file_name());
        if ftype.is_dir() {
            copy_dir_recursive(&entry.path(), &target)?;
        } else if ftype.is_file() {
            fs::copy(entry.path(), target)?;
        }
    }
    Ok(())
}

use anyhow::{bail, Context, Result};
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use super::{collect_inputs, is_cancelled, resolve_conflict, IO_BUFFER_SIZE};
use crate::checksum;
use crate::formats::{ArchiveEntry, ArchiveFormat, ConflictPolicy};
use crate::security::{safe_join, BombGuard, SecurityPolicy};

pub fn list_zip(path: &Path) -> Result<Vec<ArchiveEntry>> {
    let file = File::open(path).with_context(|| format!("Cannot open {}", path.display()))?;
    let mut archive = ZipArchive::new(BufReader::with_capacity(IO_BUFFER_SIZE, file))?;
    let mut entries = Vec::with_capacity(archive.len().min(100_000));

    for i in 0..archive.len() {
        let entry = archive.by_index_raw(i)?;
        let modified = entry.last_modified().map(|dt| {
            format!(
                "{:04}-{:02}-{:02} {:02}:{:02}",
                dt.year(),
                dt.month(),
                dt.day(),
                dt.hour(),
                dt.minute()
            )
        });
        entries.push(ArchiveEntry {
            path: entry.name().replace('\\', "/"),
            is_dir: entry.is_dir(),
            size: entry.size(),
            compressed_size: entry.compressed_size(),
            encrypted: entry.encrypted(),
            crc32: Some(entry.crc32()),
            modified,
        });
    }
    Ok(entries)
}

pub fn extract_zip(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    conflict_policy: ConflictPolicy,
    security_policy: &SecurityPolicy,
) -> Result<()> {
    let file = File::open(archive_path)?;
    let mut archive = ZipArchive::new(BufReader::with_capacity(IO_BUFFER_SIZE, file))?;
    let mut guard = BombGuard::new(security_policy);
    let mut buf = vec![0u8; IO_BUFFER_SIZE];

    for i in 0..archive.len() {
        if is_cancelled() {
            bail!("Operation cancelled");
        }
        let mut entry = if let Some(pw) = password {
            archive.by_index_decrypt(i, pw.as_bytes())?
        } else {
            archive.by_index(i)?
        };

        // Block Unix symlinks inside ZIP archives if enabled
        if security_policy.block_symlinks {
            if let Some(mode) = entry.unix_mode() {
                if (mode & 0o170000) == 0o120000 {
                    continue;
                }
            }
        }

        let target = safe_join(dest_dir, entry.name())?;
        guard.check_new_entry(entry.size(), entry.compressed_size())?;

        if entry.is_dir() {
            fs::create_dir_all(&target)?;
            continue;
        }
        let Some(final_path) = resolve_conflict(target, conflict_policy) else {
            continue;
        };
        if let Some(parent) = final_path.parent() {
            fs::create_dir_all(parent)?;
        }

        let expected_crc = entry.crc32();
        let mut hasher = if security_policy.verify_crc_on_extract {
            Some(crc32fast::Hasher::new())
        } else {
            None
        };

        let mut out = BufWriter::with_capacity(IO_BUFFER_SIZE, File::create(&final_path)?);
        let mut file_written = 0u64;
        loop {
            if is_cancelled() {
                drop(out);
                let _ = fs::remove_file(&final_path);
                bail!("Operation cancelled");
            }
            let n = entry.read(&mut buf)?;
            if n == 0 {
                break;
            }
            guard.record_bytes(file_written, n as u64)?;
            file_written += n as u64;
            if let Some(h) = &mut hasher {
                h.update(&buf[..n]);
            }
            out.write_all(&buf[..n])?;
        }
        out.flush()?;

        if let Some(h) = hasher {
            let actual = h.finalize();
            if actual != expected_crc {
                let _ = fs::remove_file(&final_path);
                bail!(
                    "CRC32 integrity mismatch on {} — file removed for safety.",
                    entry.name()
                );
            }
        }
    }
    Ok(())
}

pub fn create_zip(
    sources: &[PathBuf],
    output_path: &Path,
    format: ArchiveFormat,
    level: i32,
    password: Option<&str>,
) -> Result<()> {
    let items = collect_inputs(sources)?;
    let method = match format {
        ArchiveFormat::ZipStore => CompressionMethod::Stored,
        ArchiveFormat::ZipDeflate => CompressionMethod::Deflated,
        ArchiveFormat::ZipBzip2 => CompressionMethod::Bzip2,
        ArchiveFormat::ZipZstd => CompressionMethod::Zstd,
        _ => CompressionMethod::Deflated,
    };

    let (min_l, max_l) = format.level_range();
    let mut options = SimpleFileOptions::default().compression_method(method);
    if method != CompressionMethod::Stored {
        options = options.compression_level(Some(level.clamp(min_l, max_l) as i64));
    }
    if let Some(pw) = password {
        if !pw.is_empty() {
            options = options.with_aes_encryption(zip::AesMode::Aes256, pw);
        }
    }

    let mut writer = ZipWriter::new(BufWriter::with_capacity(IO_BUFFER_SIZE, File::create(output_path)?));
    let mut buf = vec![0u8; IO_BUFFER_SIZE];

    for (src_path, rel_path, is_dir) in items {
        if is_cancelled() {
            drop(writer);
            let _ = fs::remove_file(output_path);
            bail!("Operation cancelled");
        }
        if is_dir {
            let dir_name = if rel_path.ends_with('/') {
                rel_path
            } else {
                format!("{rel_path}/")
            };
            writer.add_directory(dir_name, options)?;
        } else {
            writer.start_file(&rel_path, options)?;
            let mut input = BufReader::with_capacity(IO_BUFFER_SIZE, File::open(&src_path)?);
            loop {
                if is_cancelled() {
                    drop(input);
                    drop(writer);
                    let _ = fs::remove_file(output_path);
                    bail!("Operation cancelled");
                }
                let n = input.read(&mut buf)?;
                if n == 0 {
                    break;
                }
                writer.write_all(&buf[..n])?;
            }
        }
    }
    writer.finish()?;
    Ok(())
}

pub fn verify_zip(path: &Path, password: Option<&str>) -> Result<String> {
    let file = File::open(path)?;
    let mut archive = ZipArchive::new(BufReader::with_capacity(IO_BUFFER_SIZE, file))?;
    let mut buf = vec![0u8; IO_BUFFER_SIZE];

    for i in 0..archive.len() {
        if is_cancelled() {
            bail!("Operation cancelled");
        }
        let mut entry = if let Some(pw) = password {
            archive.by_index_decrypt(i, pw.as_bytes())?
        } else {
            archive.by_index(i)?
        };
        if !entry.is_dir() {
            let mut hasher = crc32fast::Hasher::new();
            loop {
                let n = entry.read(&mut buf)?;
                if n == 0 {
                    break;
                }
                hasher.update(&buf[..n]);
            }
            if hasher.finalize() != entry.crc32() {
                bail!("CRC32 mismatch for {}", entry.name());
            }
        }
    }
    checksum::sha256_file(path)
}

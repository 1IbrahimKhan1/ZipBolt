use anyhow::{bail, Result};
use bzip2::read::BzDecoder;
use bzip2::write::BzEncoder;
use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use tar::{Archive, Builder, EntryType};
use xz2::read::XzDecoder;
use xz2::write::XzEncoder;

use super::{collect_inputs, is_cancelled, resolve_conflict, IO_BUFFER_SIZE};
use crate::formats::{ArchiveEntry, ArchiveFormat, ConflictPolicy};
use crate::security::{safe_join, BombGuard, SecurityPolicy};

fn open_reader(path: &Path, format: ArchiveFormat) -> Result<Box<dyn Read>> {
    let file = BufReader::with_capacity(IO_BUFFER_SIZE, File::open(path)?);
    let reader: Box<dyn Read> = match format {
        ArchiveFormat::Tar => Box::new(file),
        ArchiveFormat::TarGz => Box::new(GzDecoder::new(file)),
        ArchiveFormat::TarZst => Box::new(zstd::stream::read::Decoder::new(file)?),
        ArchiveFormat::TarBz2 => Box::new(BzDecoder::new(file)),
        ArchiveFormat::TarXz => Box::new(XzDecoder::new(file)),
        _ => bail!("Not a tar-based format: {}", format.label()),
    };
    Ok(reader)
}

pub fn list_tar(path: &Path, format: ArchiveFormat) -> Result<Vec<ArchiveEntry>> {
    let mut archive = Archive::new(open_reader(path, format)?);
    let mut entries = Vec::new();
    for entry in archive.entries()? {
        let entry = entry?;
        let header = entry.header();
        let entry_path = entry.path()?.to_string_lossy().replace('\\', "/");
        let size = header.size().unwrap_or(0);
        let modified = header.mtime().ok().and_then(|ts| {
            chrono::DateTime::from_timestamp(ts as i64, 0)
                .map(|dt| dt.format("%Y-%m-%d %H:%M").to_string())
        });
        entries.push(ArchiveEntry {
            path: entry_path,
            is_dir: header.entry_type().is_dir(),
            size,
            compressed_size: size,
            encrypted: false,
            crc32: None,
            modified,
        });
    }
    Ok(entries)
}

pub fn extract_tar(
    archive_path: &Path,
    dest_dir: &Path,
    format: ArchiveFormat,
    conflict_policy: ConflictPolicy,
    security_policy: &SecurityPolicy,
) -> Result<()> {
    let mut archive = Archive::new(open_reader(archive_path, format)?);
    let mut guard = BombGuard::new(security_policy);
    let mut buf = vec![0u8; IO_BUFFER_SIZE];

    for entry in archive.entries()? {
        if is_cancelled() {
            bail!("Operation cancelled");
        }
        let mut entry = entry?;
        let etype = entry.header().entry_type();

        // Block symlinks, hardlinks, FIFOs, and device nodes for security.
        if security_policy.block_symlinks
            && matches!(
                etype,
                EntryType::Symlink
                    | EntryType::Link
                    | EntryType::Block
                    | EntryType::Char
                    | EntryType::Fifo
            )
        {
            continue;
        }

        let rel = entry.path()?.to_string_lossy().replace('\\', "/");
        let target = safe_join(dest_dir, &rel)?;
        let declared_size = entry.header().size().unwrap_or(0);
        guard.check_new_entry(declared_size, declared_size)?;

        if etype.is_dir() {
            fs::create_dir_all(&target)?;
            continue;
        }
        if !etype.is_file() {
            continue;
        }
        let Some(final_path) = resolve_conflict(target, conflict_policy) else {
            continue;
        };
        if let Some(parent) = final_path.parent() {
            fs::create_dir_all(parent)?;
        }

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
            out.write_all(&buf[..n])?;
        }
        out.flush()?;
    }
    Ok(())
}

pub fn create_tar(
    sources: &[PathBuf],
    output_path: &Path,
    format: ArchiveFormat,
    level: i32,
) -> Result<()> {
    let items = collect_inputs(sources)?;
    let out_file = BufWriter::with_capacity(IO_BUFFER_SIZE, File::create(output_path)?);
    let (min_l, max_l) = format.level_range();
    let lvl = level.clamp(min_l, max_l);

    macro_rules! build_with {
        ($writer:expr) => {{
            let mut builder = Builder::new($writer);
            for (src_path, rel_path, is_dir) in &items {
                if is_cancelled() {
                    bail!("Operation cancelled");
                }
                if *is_dir {
                    builder.append_dir(rel_path, src_path)?;
                } else {
                    let mut f = File::open(src_path)?;
                    builder.append_file(rel_path, &mut f)?;
                }
            }
            builder.into_inner()?
        }};
    }

    match format {
        ArchiveFormat::Tar => build_with!(out_file).flush()?,
        ArchiveFormat::TarGz => {
            build_with!(GzEncoder::new(out_file, flate2::Compression::new(lvl as u32)))
                .finish()?
                .flush()?;
        }
        ArchiveFormat::TarZst => {
            build_with!(zstd::stream::write::Encoder::new(out_file, lvl)?)
                .finish()?
                .flush()?;
        }
        ArchiveFormat::TarBz2 => {
            build_with!(BzEncoder::new(out_file, bzip2::Compression::new(lvl as u32)))
                .finish()?
                .flush()?;
        }
        ArchiveFormat::TarXz => {
            build_with!(XzEncoder::new(out_file, lvl as u32))
                .finish()?
                .flush()?;
        }
        _ => bail!("Not a tar-based format: {}", format.label()),
    }
    Ok(())
}

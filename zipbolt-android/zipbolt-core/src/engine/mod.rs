pub mod sevenz_handler;
pub mod tar_handler;
pub mod zip_handler;

use anyhow::{bail, Result};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

use crate::checksum;
use crate::formats::{format_bytes, ArchiveEntry, ArchiveFormat, ConflictPolicy};
use crate::security::{scan_entries, SecurityPolicy, SecurityReport};

pub const IO_BUFFER_SIZE: usize = 256 * 1024;

static CANCEL_FLAG: AtomicBool = AtomicBool::new(false);

pub fn request_cancel() {
    CANCEL_FLAG.store(true, Ordering::SeqCst);
}

pub fn reset_cancel() {
    CANCEL_FLAG.store(false, Ordering::SeqCst);
}

pub fn is_cancelled() -> bool {
    CANCEL_FLAG.load(Ordering::Relaxed)
}

pub fn resolve_conflict(path: PathBuf, policy: ConflictPolicy) -> Option<PathBuf> {
    if !path.exists() {
        return Some(path);
    }
    match policy {
        ConflictPolicy::Overwrite => Some(path),
        ConflictPolicy::Skip => None,
        ConflictPolicy::Rename => {
            let parent = path.parent().unwrap_or_else(|| Path::new("."));
            let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("file");
            let ext = path.extension().and_then(|s| s.to_str());
            for i in 1..10_000 {
                let name = match ext {
                    Some(e) => format!("{stem} ({i}).{e}"),
                    None => format!("{stem} ({i})"),
                };
                let candidate = parent.join(name);
                if !candidate.exists() {
                    return Some(candidate);
                }
            }
            Some(path)
        }
    }
}

pub fn list_archive(path: &Path, password: Option<&str>) -> Result<Vec<ArchiveEntry>> {
    let format = ArchiveFormat::detect(path)
        .ok_or_else(|| anyhow::anyhow!("Unsupported archive format: {}", path.display()))?;

    match format {
        ArchiveFormat::ZipStore
        | ArchiveFormat::ZipDeflate
        | ArchiveFormat::ZipBzip2
        | ArchiveFormat::ZipZstd => zip_handler::list_zip(path),
        ArchiveFormat::Tar
        | ArchiveFormat::TarGz
        | ArchiveFormat::TarZst
        | ArchiveFormat::TarBz2
        | ArchiveFormat::TarXz => tar_handler::list_tar(path, format),
        ArchiveFormat::SevenZ => sevenz_handler::list_7z(path, password),
    }
}

pub fn scan_archive(
    path: &Path,
    password: Option<&str>,
    policy: &SecurityPolicy,
) -> Result<SecurityReport> {
    let entries = list_archive(path, password)?;
    Ok(scan_entries(&entries, policy))
}

pub fn extract_archive(
    archive_path: &Path,
    dest_dir: &Path,
    password: Option<&str>,
    conflict_policy: ConflictPolicy,
    security_policy: &SecurityPolicy,
) -> Result<()> {
    reset_cancel();
    let format = ArchiveFormat::detect(archive_path)
        .ok_or_else(|| anyhow::anyhow!("Unsupported archive format: {}", archive_path.display()))?;

    std::fs::create_dir_all(dest_dir)?;

    let res = match format {
        ArchiveFormat::ZipStore
        | ArchiveFormat::ZipDeflate
        | ArchiveFormat::ZipBzip2
        | ArchiveFormat::ZipZstd => zip_handler::extract_zip(
            archive_path,
            dest_dir,
            password,
            conflict_policy,
            security_policy,
        ),
        ArchiveFormat::Tar
        | ArchiveFormat::TarGz
        | ArchiveFormat::TarZst
        | ArchiveFormat::TarBz2
        | ArchiveFormat::TarXz => tar_handler::extract_tar(
            archive_path,
            dest_dir,
            format,
            conflict_policy,
            security_policy,
        ),
        ArchiveFormat::SevenZ => sevenz_handler::extract_7z(
            archive_path,
            dest_dir,
            password,
            conflict_policy,
            security_policy,
        ),
    };

    if is_cancelled() {
        reset_cancel();
        bail!("Operation cancelled by user.");
    }
    res
}

pub fn create_archive(
    sources: &[PathBuf],
    output_path: &Path,
    format: ArchiveFormat,
    level: i32,
    password: Option<&str>,
    cache_dir: Option<&Path>,
) -> Result<()> {
    reset_cancel();
    if sources.is_empty() {
        bail!("No input files or folders selected.");
    }
    if let Some(parent) = output_path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }

    let res = match format {
        ArchiveFormat::ZipStore
        | ArchiveFormat::ZipDeflate
        | ArchiveFormat::ZipBzip2
        | ArchiveFormat::ZipZstd => {
            zip_handler::create_zip(sources, output_path, format, level, password)
        }
        ArchiveFormat::Tar
        | ArchiveFormat::TarGz
        | ArchiveFormat::TarZst
        | ArchiveFormat::TarBz2
        | ArchiveFormat::TarXz => tar_handler::create_tar(sources, output_path, format, level),
        ArchiveFormat::SevenZ => sevenz_handler::create_7z(sources, output_path, cache_dir),
    };

    if is_cancelled() {
        let _ = std::fs::remove_file(output_path);
        reset_cancel();
        bail!("Operation cancelled by user.");
    }
    res
}

pub fn test_archive(path: &Path, password: Option<&str>) -> Result<String> {
    reset_cancel();
    let entries = list_archive(path, password)?;
    let file_count = entries.iter().filter(|e| !e.is_dir).count();
    let total_size: u64 = entries.iter().map(|e| e.size).sum();
    let format = ArchiveFormat::detect(path)
        .ok_or_else(|| anyhow::anyhow!("Unsupported archive format: {}", path.display()))?;

    let sha = match format {
        ArchiveFormat::ZipStore
        | ArchiveFormat::ZipDeflate
        | ArchiveFormat::ZipBzip2
        | ArchiveFormat::ZipZstd => zip_handler::verify_zip(path, password)?,
        _ => checksum::sha256_file(path)?,
    };

    Ok(format!(
        "OK — {} files ({}) verified | SHA-256: {}",
        file_count,
        format_bytes(total_size),
        &sha[..sha.len().min(16)]
    ))
}

pub fn collect_inputs(sources: &[PathBuf]) -> Result<Vec<(PathBuf, String, bool)>> {
    let mut items = Vec::new();
    for src in sources {
        if !src.exists() {
            continue;
        }
        let base_parent = src.parent().unwrap_or_else(|| Path::new(""));
        if src.is_file() {
            let rel = src
                .file_name()
                .map(|n| n.to_string_lossy().replace('\\', "/"))
                .unwrap_or_default();
            items.push((src.clone(), rel, false));
        } else {
            for entry in walkdir::WalkDir::new(src)
                .follow_links(false)
                .into_iter()
                .filter_map(|e| e.ok())
            {
                let p = entry.path();
                if p.is_symlink() {
                    continue;
                }
                let rel = p
                    .strip_prefix(base_parent)
                    .unwrap_or(p)
                    .to_string_lossy()
                    .replace('\\', "/");
                if rel.is_empty() {
                    continue;
                }
                items.push((p.to_path_buf(), rel, p.is_dir()));
            }
        }
    }
    Ok(items)
}

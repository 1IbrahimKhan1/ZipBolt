use anyhow::Result;
use sevenz_rust::{compress_to_path, decompress_file, decompress_file_with_password, Password, SevenZReader};
use std::path::{Path, PathBuf};

use crate::formats::ArchiveEntry;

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
                Some(entry.crc() as u32)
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

pub fn extract_7z(archive_path: &Path, dest_dir: &Path, password: Option<&str>) -> Result<()> {
    match password.filter(|s| !s.is_empty()) {
        Some(pw) => decompress_file_with_password(archive_path, dest_dir, pw.into())?,
        None => decompress_file(archive_path, dest_dir)?,
    }
    Ok(())
}

pub fn create_7z(sources: &[PathBuf], output_path: &Path) -> Result<()> {
    if sources.len() == 1 {
        compress_to_path(&sources[0], output_path)?;
    } else {
        let stage = std::env::temp_dir().join(format!("zipbolt_7z_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&stage);
        std::fs::create_dir_all(&stage)?;
        for src in sources {
            if let Some(name) = src.file_name() {
                let dst = stage.join(name);
                if src.is_dir() {
                    copy_dir_recursive(src, &dst)?;
                } else {
                    std::fs::copy(src, dst)?;
                }
            }
        }
        let res = compress_to_path(&stage, output_path);
        let _ = std::fs::remove_dir_all(&stage);
        res?;
    }
    Ok(())
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<()> {
    std::fs::create_dir_all(dst)?;
    for entry in std::fs::read_dir(src)? {
        let entry = entry?;
        let target = dst.join(entry.file_name());
        if entry.path().is_dir() {
            copy_dir_recursive(&entry.path(), &target)?;
        } else {
            std::fs::copy(entry.path(), target)?;
        }
    }
    Ok(())
}

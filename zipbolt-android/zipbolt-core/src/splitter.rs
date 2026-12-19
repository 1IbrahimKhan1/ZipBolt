use anyhow::{bail, Result};
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};

const BUF_SIZE: usize = 256 * 1024;

/// Split a large file/archive into fixed-size parts: `<name>.001`, `<name>.002`, ...
pub fn split_file(input_path: &Path, part_size_bytes: u64) -> Result<Vec<PathBuf>> {
    if part_size_bytes < 1024 * 1024 {
        bail!("Part size must be at least 1 MB.");
    }
    let mut reader = BufReader::with_capacity(BUF_SIZE, File::open(input_path)?);
    let mut parts = Vec::new();
    let mut buf = vec![0u8; BUF_SIZE];
    let mut part_idx = 1usize;

    loop {
        let mut written = 0u64;
        let part_path = PathBuf::from(format!("{}.{:03}", input_path.display(), part_idx));
        let mut writer: Option<BufWriter<File>> = None;

        while written < part_size_bytes {
            let remaining = (part_size_bytes - written) as usize;
            let to_read = remaining.min(buf.len());
            let n = reader.read(&mut buf[..to_read])?;
            if n == 0 {
                break;
            }
            if writer.is_none() {
                writer = Some(BufWriter::with_capacity(BUF_SIZE, File::create(&part_path)?));
            }
            writer.as_mut().unwrap().write_all(&buf[..n])?;
            written += n as u64;
        }

        if let Some(mut w) = writer {
            w.flush()?;
            parts.push(part_path);
            part_idx += 1;
        } else {
            break;
        }
    }

    Ok(parts)
}

/// Join sequential split parts (`<name>.001`, `<name>.002`, ...) back into `<output_path>`.
pub fn join_files(first_part: &Path, output_path: &Path) -> Result<PathBuf> {
    let first_str = first_part.to_string_lossy();
    let base = first_str
        .strip_suffix(".001")
        .ok_or_else(|| anyhow::anyhow!("Select the .001 part file to join."))?;

    if let Some(parent) = output_path.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }

    let mut writer = BufWriter::with_capacity(BUF_SIZE, File::create(output_path)?);
    let mut buf = vec![0u8; BUF_SIZE];
    let mut idx = 1usize;

    loop {
        let part_path = PathBuf::from(format!("{base}.{idx:03}"));
        if !part_path.exists() {
            break;
        }
        let mut reader = BufReader::with_capacity(BUF_SIZE, File::open(&part_path)?);
        loop {
            let n = reader.read(&mut buf)?;
            if n == 0 {
                break;
            }
            writer.write_all(&buf[..n])?;
        }
        idx += 1;
    }

    if idx == 1 {
        let _ = fs::remove_file(output_path);
        bail!("No split parts found.");
    }
    writer.flush()?;
    Ok(output_path.to_path_buf())
}

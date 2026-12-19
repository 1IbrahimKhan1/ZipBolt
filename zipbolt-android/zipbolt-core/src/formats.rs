use serde::{Deserialize, Serialize};
use std::fs::File;
use std::io::Read;
use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ArchiveFormat {
    ZipStore,
    ZipDeflate,
    ZipBzip2,
    ZipZstd,
    Tar,
    TarGz,
    TarZst,
    TarBz2,
    TarXz,
    SevenZ,
}

impl ArchiveFormat {
    pub fn from_id(id: &str) -> Option<Self> {
        match id.to_lowercase().as_str() {
            "zip_store" | "store" => Some(Self::ZipStore),
            "zip" | "zip_deflate" | "deflate" => Some(Self::ZipDeflate),
            "zip_bzip2" => Some(Self::ZipBzip2),
            "zip_zstd" => Some(Self::ZipZstd),
            "tar" => Some(Self::Tar),
            "tar.gz" | "tgz" | "tar_gz" => Some(Self::TarGz),
            "tar.zst" | "tzst" | "tar_zst" => Some(Self::TarZst),
            "tar.bz2" | "tbz2" | "tar_bz2" => Some(Self::TarBz2),
            "tar.xz" | "txz" | "tar_xz" => Some(Self::TarXz),
            "7z" | "sevenz" => Some(Self::SevenZ),
            _ => None,
        }
    }

    pub fn id(self) -> &'static str {
        match self {
            Self::ZipStore => "zip_store",
            Self::ZipDeflate => "zip_deflate",
            Self::ZipBzip2 => "zip_bzip2",
            Self::ZipZstd => "zip_zstd",
            Self::Tar => "tar",
            Self::TarGz => "tar.gz",
            Self::TarZst => "tar.zst",
            Self::TarBz2 => "tar.bz2",
            Self::TarXz => "tar.xz",
            Self::SevenZ => "7z",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::ZipStore => "ZIP (Store)",
            Self::ZipDeflate => "ZIP (Deflate)",
            Self::ZipBzip2 => "ZIP (Bzip2)",
            Self::ZipZstd => "ZIP (Zstd)",
            Self::Tar => "TAR",
            Self::TarGz => "TAR.GZ",
            Self::TarZst => "TAR.ZST",
            Self::TarBz2 => "TAR.BZ2",
            Self::TarXz => "TAR.XZ",
            Self::SevenZ => "7Z",
        }
    }

    pub fn level_range(self) -> (i32, i32) {
        match self {
            Self::ZipStore | Self::Tar => (0, 0),
            Self::ZipDeflate | Self::TarGz | Self::TarXz | Self::SevenZ => (0, 9),
            Self::ZipBzip2 | Self::TarBz2 => (1, 9),
            Self::ZipZstd | Self::TarZst => (1, 21),
        }
    }

    pub fn detect(path: &Path) -> Option<Self> {
        if let Ok(mut file) = File::open(path) {
            let mut magic = [0u8; 8];
            let n = file.read(&mut magic).unwrap_or(0);
            if n >= 4 {
                if &magic[0..4] == b"PK\x03\x04"
                    || &magic[0..4] == b"PK\x05\x06"
                    || &magic[0..4] == b"PK\x07\x08"
                {
                    return Some(Self::ZipDeflate);
                }
                if &magic[0..4] == b"\x28\xB5\x2F\xFD" {
                    return Some(Self::TarZst);
                }
            }
            if n >= 6 && &magic[0..6] == b"7z\xBC\xAF\x27\x1C" {
                return Some(Self::SevenZ);
            }
            if n >= 6 && &magic[0..6] == b"\xFD7zXZ\x00" {
                return Some(Self::TarXz);
            }
            if n >= 3 && &magic[0..3] == b"BZh" {
                return Some(Self::TarBz2);
            }
            if n >= 2 && magic[0] == 0x1F && magic[1] == 0x8B {
                return Some(Self::TarGz);
            }
        }
        Self::from_extension(path)
    }

    pub fn from_extension(path: &Path) -> Option<Self> {
        let lower = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_lowercase();

        if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
            Some(Self::TarGz)
        } else if lower.ends_with(".tar.zst") || lower.ends_with(".tzst") {
            Some(Self::TarZst)
        } else if lower.ends_with(".tar.bz2") || lower.ends_with(".tbz2") {
            Some(Self::TarBz2)
        } else if lower.ends_with(".tar.xz") || lower.ends_with(".txz") {
            Some(Self::TarXz)
        } else if lower.ends_with(".tar") {
            Some(Self::Tar)
        } else if lower.ends_with(".zip")
            || lower.ends_with(".apk")
            || lower.ends_with(".jar")
            || lower.ends_with(".cbz")
            || lower.ends_with(".docx")
            || lower.ends_with(".xlsx")
        {
            Some(Self::ZipDeflate)
        } else if lower.ends_with(".7z") {
            Some(Self::SevenZ)
        } else {
            None
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ArchiveEntry {
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub compressed_size: u64,
    pub encrypted: bool,
    pub crc32: Option<u32>,
    pub modified: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ConflictPolicy {
    Overwrite,
    Skip,
    Rename,
}

impl ConflictPolicy {
    pub fn from_id(id: &str) -> Self {
        match id.to_lowercase().as_str() {
            "skip" => Self::Skip,
            "rename" => Self::Rename,
            _ => Self::Overwrite,
        }
    }
}

pub fn format_bytes(bytes: u64) -> String {
    const UNITS: [&str; 5] = ["B", "KB", "MB", "GB", "TB"];
    let mut size = bytes as f64;
    let mut unit = 0;
    while size >= 1024.0 && unit < UNITS.len() - 1 {
        size /= 1024.0;
        unit += 1;
    }
    if unit == 0 {
        format!("{bytes} B")
    } else {
        format!("{size:.1} {}", UNITS[unit])
    }
}

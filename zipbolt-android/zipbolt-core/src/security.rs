use anyhow::{bail, Result};
use serde::{Deserialize, Serialize};
use std::path::{Component, Path, PathBuf};

use crate::formats::ArchiveEntry;

/// Strict limits enforced during extraction to stop decompression bombs (zip bombs).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SecurityPolicy {
    pub max_total_bytes: u64,
    pub max_single_file_bytes: u64,
    pub max_entries: usize,
    pub max_compression_ratio: f64,
    pub block_symlinks: bool,
    pub verify_crc_on_extract: bool,
}

impl Default for SecurityPolicy {
    fn default() -> Self {
        Self {
            max_total_bytes: 16 * 1024 * 1024 * 1024,      // 16 GB max total extract
            max_single_file_bytes: 4 * 1024 * 1024 * 1024, // 4 GB max single file
            max_entries: 100_000,                          // 100k files max
            max_compression_ratio: 100.0,                  // Flag/block > 100:1 bombs
            block_symlinks: true,
            verify_crc_on_extract: true,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum RiskLevel {
    Low,
    Medium,
    High,
    Critical,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SecurityFinding {
    pub severity: RiskLevel,
    pub entry_path: String,
    pub reason: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SecurityReport {
    pub overall_risk: RiskLevel,
    pub total_entries: usize,
    pub total_unpacked_bytes: u64,
    pub total_packed_bytes: u64,
    pub overall_ratio: f64,
    pub encrypted_count: usize,
    pub findings: Vec<SecurityFinding>,
    pub safe_to_extract: bool,
}

const HIGH_RISK_EXTS: &[&str] = &[
    "apk", "apks", "xapk", "dex", "so", "elf", "exe", "dll", "msi", "scr", "bat", "cmd", "ps1",
    "vbs", "js", "jse", "hta", "jar", "sh", "bin", "com", "pif",
];

const DECOY_EXTS: &[&str] = &[
    "pdf", "jpg", "jpeg", "png", "gif", "mp4", "mp3", "doc", "docx", "xls", "xlsx", "txt", "zip",
];

/// Hardened Zip-Slip / path-traversal guard.
/// Rejects NUL bytes, parent traversal (`..`), absolute paths, and Windows drive prefixes.
pub fn safe_join(dest_dir: &Path, entry_path: &str) -> Result<PathBuf> {
    if entry_path.contains('\0') {
        bail!("Blocked malicious entry containing NUL byte");
    }
    let normalized = entry_path.replace('\\', "/");
    if normalized.starts_with('/') || normalized.starts_with("//") {
        bail!("Blocked absolute path entry: {entry_path}");
    }
    // Reject Windows-style drive prefixes like C:/...
    let bytes = normalized.as_bytes();
    if bytes.len() >= 2 && bytes[1] == b':' && bytes[0].is_ascii_alphabetic() {
        bail!("Blocked drive-prefixed path entry: {entry_path}");
    }

    let mut out = dest_dir.to_path_buf();
    let mut depth = 0usize;
    for comp in Path::new(&normalized).components() {
        match comp {
            Component::Normal(c) => {
                let s = c.to_string_lossy();
                if s.is_empty() || s == "." {
                    continue;
                }
                depth += 1;
                if depth > 64 {
                    bail!("Blocked excessively deep path (>64 levels): {entry_path}");
                }
                out.push(c);
            }
            Component::CurDir => continue,
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                bail!("Blocked path-traversal (Zip-Slip) attempt: {entry_path}");
            }
        }
    }

    // Final canonical prefix check on normalized components
    if !out.starts_with(dest_dir) {
        bail!("Blocked path escape outside destination directory: {entry_path}");
    }
    Ok(out)
}

/// Streaming bomb tracker enforced during extraction.
pub struct BombGuard<'a> {
    policy: &'a SecurityPolicy,
    total_written: u64,
    files_extracted: usize,
}

impl<'a> BombGuard<'a> {
    pub fn new(policy: &'a SecurityPolicy) -> Self {
        Self {
            policy,
            total_written: 0,
            files_extracted: 0,
        }
    }

    pub fn check_new_entry(&mut self, declared_size: u64, packed_size: u64) -> Result<()> {
        self.files_extracted += 1;
        if self.files_extracted > self.policy.max_entries {
            bail!(
                "Decompression bomb protection: exceeded max entry count ({})",
                self.policy.max_entries
            );
        }
        if declared_size > self.policy.max_single_file_bytes {
            bail!(
                "Decompression bomb protection: single file exceeds limit ({} bytes)",
                self.policy.max_single_file_bytes
            );
        }
        if packed_size > 0 && declared_size > 10 * 1024 * 1024 {
            let ratio = declared_size as f64 / packed_size as f64;
            if ratio > self.policy.max_compression_ratio {
                bail!(
                    "Decompression bomb protection: suspicious compression ratio ({ratio:.1}:1 > {:.1}:1)",
                    self.policy.max_compression_ratio
                );
            }
        }
        Ok(())
    }

    pub fn record_bytes(&mut self, file_written: u64, chunk_len: u64) -> Result<()> {
        if file_written.saturating_add(chunk_len) > self.policy.max_single_file_bytes {
            bail!(
                "Decompression bomb protection: file exceeded {} bytes while extracting",
                self.policy.max_single_file_bytes
            );
        }
        self.total_written = self.total_written.saturating_add(chunk_len);
        if self.total_written > self.policy.max_total_bytes {
            bail!(
                "Decompression bomb protection: total extracted size exceeded {} bytes",
                self.policy.max_total_bytes
            );
        }
        Ok(())
    }
}

/// Static heuristic malware & exploit scanner run BEFORE extracting an archive.
pub fn scan_entries(entries: &[ArchiveEntry], policy: &SecurityPolicy) -> SecurityReport {
    let mut findings = Vec::new();
    let mut total_unpacked = 0u64;
    let mut total_packed = 0u64;
    let mut encrypted_count = 0usize;

    if entries.len() > policy.max_entries {
        findings.push(SecurityFinding {
            severity: RiskLevel::Critical,
            entry_path: "<archive>".into(),
            reason: format!(
                "Archive contains {} entries (limit: {}) — possible zip bomb.",
                entries.len(),
                policy.max_entries
            ),
        });
    }

    for entry in entries {
        total_unpacked = total_unpacked.saturating_add(entry.size);
        total_packed = total_packed.saturating_add(entry.compressed_size);
        if entry.encrypted {
            encrypted_count += 1;
        }

        let norm = entry.path.replace('\\', "/");
        let b = norm.as_bytes();
        let has_drive = b.len() >= 2 && b[1] == b':' && b[0].is_ascii_alphabetic();
        if norm.contains('\0')
            || norm.starts_with('/')
            || has_drive
            || norm.split('/').any(|seg| seg == "..")
        {
            findings.push(SecurityFinding {
                severity: RiskLevel::Critical,
                entry_path: entry.path.clone(),
                reason: "Path traversal (Zip-Slip) sequence detected.".into(),
            });
            continue;
        }

        if entry.is_dir {
            continue;
        }

        // Check per-file compression ratio
        if entry.compressed_size > 0 && entry.size > 10 * 1024 * 1024 {
            let ratio = entry.size as f64 / entry.compressed_size as f64;
            if ratio > policy.max_compression_ratio {
                findings.push(SecurityFinding {
                    severity: RiskLevel::Critical,
                    entry_path: entry.path.clone(),
                    reason: format!("Suspicious compression ratio ({ratio:.1}:1) — possible bomb."),
                });
            }
        }

        let file_name = norm.rsplit('/').next().unwrap_or(&norm).to_lowercase();
        let parts: Vec<&str> = file_name.split('.').collect();
        if let Some(last_ext) = parts.last() {
            if parts.len() >= 2 && HIGH_RISK_EXTS.contains(last_ext) {
                // Double-extension spoofing check (e.g. "photo.jpg.apk" or "bill.pdf.exe")
                if parts.len() >= 3 && DECOY_EXTS.contains(&parts[parts.len() - 2]) {
                    findings.push(SecurityFinding {
                        severity: RiskLevel::Critical,
                        entry_path: entry.path.clone(),
                        reason: format!(
                            "Double-extension spoofing (.{}.{}) — commonly used by malware.",
                            parts[parts.len() - 2],
                            last_ext
                        ),
                    });
                } else if entry.encrypted {
                    findings.push(SecurityFinding {
                        severity: RiskLevel::High,
                        entry_path: entry.path.clone(),
                        reason: format!(
                            "Password-protected executable/script (.{last_ext}) — verify sender."
                        ),
                    });
                } else {
                    findings.push(SecurityFinding {
                        severity: RiskLevel::Medium,
                        entry_path: entry.path.clone(),
                        reason: format!("Contains executable/script file (.{last_ext})."),
                    });
                }
            }
        }
    }

    if total_unpacked > policy.max_total_bytes {
        findings.push(SecurityFinding {
            severity: RiskLevel::Critical,
            entry_path: "<archive>".into(),
            reason: format!(
                "Total unpacked size ({}) exceeds safety limit ({}).",
                crate::formats::format_bytes(total_unpacked),
                crate::formats::format_bytes(policy.max_total_bytes)
            ),
        });
    }

    let overall_ratio = if total_packed > 0 {
        total_unpacked as f64 / total_packed as f64
    } else {
        1.0
    };

    let overall_risk = findings.iter().fold(RiskLevel::Low, |acc, f| {
        use RiskLevel::*;
        match (acc, f.severity) {
            (Critical, _) | (_, Critical) => Critical,
            (High, _) | (_, High) => High,
            (Medium, _) | (_, Medium) => Medium,
            _ => Low,
        }
    });

    let safe_to_extract = !matches!(overall_risk, RiskLevel::Critical);

    SecurityReport {
        overall_risk,
        total_entries: entries.len(),
        total_unpacked_bytes: total_unpacked,
        total_packed_bytes: total_packed,
        overall_ratio,
        encrypted_count,
        findings,
        safe_to_extract,
    }
}

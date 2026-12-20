mod checksum;
mod engine;
mod formats;
mod security;
mod splitter;

use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;
use serde::Serialize;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};

use formats::{ArchiveFormat, ConflictPolicy};
use security::SecurityPolicy;

#[derive(Serialize)]
struct JniResult<T: Serialize> {
    ok: bool,
    data: Option<T>,
    error: Option<String>,
}

fn to_json_jstring<T: Serialize>(env: &mut JNIEnv, res: Result<T, anyhow::Error>) -> jstring {
    let payload = match res {
        Ok(data) => JniResult {
            ok: true,
            data: Some(data),
            error: None,
        },
        Err(e) => JniResult {
            ok: false,
            data: None,
            error: Some(e.to_string()),
        },
    };
    let json = serde_json::to_string(&payload)
        .unwrap_or_else(|_| r#"{"ok":false,"error":"JSON serialization failed"}"#.to_string());
    env.new_string(json)
        .expect("Failed to create Java string")
        .into_raw()
}

fn safe_jni<T, F>(env: &mut JNIEnv, f: F) -> jstring
where
    T: Serialize,
    F: FnOnce() -> anyhow::Result<T>,
{
    let res = match catch_unwind(AssertUnwindSafe(f)) {
        Ok(r) => r,
        Err(_) => Err(anyhow::anyhow!(
            "Archive operation aborted safely after unexpected data."
        )),
    };
    to_json_jstring(env, res)
}

fn get_string(env: &mut JNIEnv, s: JString) -> String {
    env.get_string(&s)
        .map(|js| js.into())
        .unwrap_or_default()
}

fn parse_policy(policy_json: &str) -> SecurityPolicy {
    if policy_json.trim().is_empty() {
        SecurityPolicy::default()
    } else {
        serde_json::from_str(policy_json).unwrap_or_default()
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_engineVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    env.new_string(format!("zipbolt-core {} (hardened)", env!("CARGO_PKG_VERSION")))
        .expect("Failed to create string")
        .into_raw()
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_cancelOperationNative(
    _env: JNIEnv,
    _class: JClass,
) {
    engine::request_cancel();
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_detectFormatNative(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let p = get_string(&mut env, path);
    safe_jni(&mut env, || {
        Ok(ArchiveFormat::detect(Path::new(&p)).map(|f| f.id().to_string()))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_listArchiveNative(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    password: JString,
) -> jstring {
    let p = get_string(&mut env, path);
    let pw = get_string(&mut env, password);
    safe_jni(&mut env, || {
        let pw_opt = if pw.is_empty() { None } else { Some(pw.as_str()) };
        engine::list_archive(Path::new(&p), pw_opt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_scanArchiveNative(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    password: JString,
    security_policy_json: JString,
) -> jstring {
    let p = get_string(&mut env, path);
    let pw = get_string(&mut env, password);
    let pol_str = get_string(&mut env, security_policy_json);
    safe_jni(&mut env, || {
        let pw_opt = if pw.is_empty() { None } else { Some(pw.as_str()) };
        let pol = parse_policy(&pol_str);
        engine::scan_archive(Path::new(&p), pw_opt, &pol)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_extractArchiveNative(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    dest_dir: JString,
    password: JString,
    conflict_policy: JString,
    security_policy_json: JString,
) -> jstring {
    let arch = get_string(&mut env, archive_path);
    let dest = get_string(&mut env, dest_dir);
    let pw = get_string(&mut env, password);
    let policy_str = get_string(&mut env, conflict_policy);
    let sec_str = get_string(&mut env, security_policy_json);
    safe_jni(&mut env, || {
        let pw_opt = if pw.is_empty() { None } else { Some(pw.as_str()) };
        let conflict = ConflictPolicy::from_id(&policy_str);
        let sec = parse_policy(&sec_str);
        engine::extract_archive(Path::new(&arch), Path::new(&dest), pw_opt, conflict, &sec)
            .map(|()| dest)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_createArchiveNative(
    mut env: JNIEnv,
    _class: JClass,
    sources_json: JString,
    output_path: JString,
    format_id: JString,
    level: jint,
    password: JString,
    cache_dir: JString,
) -> jstring {
    let srcs_raw = get_string(&mut env, sources_json);
    let out = get_string(&mut env, output_path);
    let fmt_id = get_string(&mut env, format_id);
    let pw = get_string(&mut env, password);
    let cache = get_string(&mut env, cache_dir);
    safe_jni(&mut env, || {
        let pw_opt = if pw.is_empty() { None } else { Some(pw.as_str()) };
        let cache_opt = if cache.is_empty() {
            None
        } else {
            Some(Path::new(&cache))
        };
        let srcs: Vec<String> = serde_json::from_str(&srcs_raw)?;
        let paths: Vec<PathBuf> = srcs.into_iter().map(PathBuf::from).collect();
        let fmt = ArchiveFormat::from_id(&fmt_id)
            .or_else(|| ArchiveFormat::from_extension(Path::new(&out)))
            .unwrap_or(ArchiveFormat::ZipDeflate);
        engine::create_archive(&paths, Path::new(&out), fmt, level as i32, pw_opt, cache_opt)?;
        Ok(out)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_testArchiveNative(
    mut env: JNIEnv,
    _class: JClass,
    archive_path: JString,
    password: JString,
) -> jstring {
    let arch = get_string(&mut env, archive_path);
    let pw = get_string(&mut env, password);
    safe_jni(&mut env, || {
        let pw_opt = if pw.is_empty() { None } else { Some(pw.as_str()) };
        engine::test_archive(Path::new(&arch), pw_opt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_fileChecksumsNative(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    let p = get_string(&mut env, path);
    safe_jni(&mut env, || {
        let crc = checksum::crc32_file(Path::new(&p))?;
        let sha = checksum::sha256_file(Path::new(&p))?;
        Ok(serde_json::json!({
            "crc32": format!("{crc:08X}"),
            "sha256": sha,
        }))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_splitFileNative(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    part_size_bytes: jlong,
) -> jstring {
    let p = get_string(&mut env, input_path);
    safe_jni(&mut env, || {
        let parts = splitter::split_file(Path::new(&p), part_size_bytes.max(1) as u64)?;
        Ok(parts
            .into_iter()
            .map(|pb| pb.display().to_string())
            .collect::<Vec<_>>())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_zipbolt_app_ZipBoltBridge_joinFilesNative(
    mut env: JNIEnv,
    _class: JClass,
    first_part_path: JString,
    output_path: JString,
) -> jstring {
    let first = get_string(&mut env, first_part_path);
    let out = get_string(&mut env, output_path);
    safe_jni(&mut env, || {
        let joined = splitter::join_files(Path::new(&first), Path::new(&out))?;
        Ok(joined.display().to_string())
    })
}

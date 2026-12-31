use crate::{
    book::{self, Result},
    network::Profile,
};
use serde_json::Value;
use std::{
    fs,
    io::{Read, Write},
    path::{Path, PathBuf},
};

pub const SAVE_ERROR: &str = "本地保存失败，请检查磁盘空间";
const LOAD_ERROR: &str = "日程未能载入，已保留原文件";
const KEY_ERROR: &str = "无法读取配对，请检查系统凭据或导入配对文件";
pub fn directory() -> Result<PathBuf> {
    #[cfg(target_os = "macos")]
    let path =
        std::env::var_os("HOME").map(|p| PathBuf::from(p).join("Library/Application Support"));
    #[cfg(windows)]
    let path = std::env::var_os("APPDATA").map(PathBuf::from);
    let dir = path.ok_or(LOAD_ERROR)?.join("StillBrief");
    fs::create_dir_all(&dir).map_err(|_| SAVE_ERROR)?;
    Ok(dir)
}
pub fn write(path: &Path, bytes: &[u8]) -> Result<()> {
    let mut tmp =
        tempfile::NamedTempFile::new_in(path.parent().unwrap()).map_err(|_| SAVE_ERROR)?;
    tmp.write_all(bytes)
        .and_then(|_| tmp.as_file().sync_all())
        .map_err(|_| SAVE_ERROR)?;
    tmp.persist(path).map_err(|_| SAVE_ERROR)?;
    Ok(())
}
pub fn load(dir: &Path) -> Result<Value> {
    match fs::read(dir.join("schedule.json")) {
        Ok(data) => serde_json::from_slice(&data)
            .ok()
            .filter(book::valid)
            .ok_or(LOAD_ERROR),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(book::fresh()),
        Err(_) => Err(LOAD_ERROR),
    }
}
pub fn save(dir: &Path, b: &Value) -> Result<()> {
    write(
        &dir.join("schedule.json"),
        &serde_json::to_vec(b).map_err(|_| SAVE_ERROR)?,
    )
}

#[cfg(target_os = "macos")]
mod vault {
    use super::*;
    use security_framework::passwords::{
        delete_generic_password, get_generic_password, set_generic_password,
    };
    const SERVICE: &str = "com.focusinbox.stillbrief.sync";
    pub fn store(bytes: &[u8]) -> Result<Vec<u8>> {
        let id = uuid::Uuid::new_v4().to_string();
        set_generic_password(SERVICE, &id, bytes).map_err(|_| KEY_ERROR)?;
        Ok(id.into_bytes())
    }
    pub fn read(data: &[u8]) -> Result<Vec<u8>> {
        get_generic_password(SERVICE, std::str::from_utf8(data).map_err(|_| KEY_ERROR)?)
            .map_err(|_| KEY_ERROR)
    }
    pub fn forget(data: &[u8]) -> Result<()> {
        delete_generic_password(SERVICE, std::str::from_utf8(data).map_err(|_| KEY_ERROR)?).or_else(
            |e| {
                if e.code() == -25300 {
                    Ok(())
                } else {
                    Err(KEY_ERROR)
                }
            },
        )
    }
}
#[cfg(windows)]
mod vault {
    use super::*;
    use std::ptr::{null, null_mut};
    use windows_sys::Win32::{Foundation::LocalFree, Security::Cryptography::*};
    fn transform(data: &[u8], protect: bool) -> Result<Vec<u8>> {
        let input = CRYPT_INTEGER_BLOB {
            cbData: data.len() as u32,
            pbData: data.as_ptr().cast_mut(),
        };
        let mut out = CRYPT_INTEGER_BLOB {
            cbData: 0,
            pbData: null_mut(),
        };
        // DPAPI allocates the result. Copy it once, then return it to LocalFree.
        unsafe {
            let ok = if protect {
                CryptProtectData(
                    &input,
                    null(),
                    null(),
                    null(),
                    null(),
                    CRYPTPROTECT_UI_FORBIDDEN,
                    &mut out,
                )
            } else {
                CryptUnprotectData(
                    &input,
                    null_mut(),
                    null(),
                    null(),
                    null(),
                    CRYPTPROTECT_UI_FORBIDDEN,
                    &mut out,
                )
            };
            if ok == 0 {
                return Err(KEY_ERROR);
            }
            let bytes = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
            LocalFree(out.pbData.cast());
            Ok(bytes)
        }
    }
    pub fn store(bytes: &[u8]) -> Result<Vec<u8>> {
        transform(bytes, true)
    }
    pub fn read(data: &[u8]) -> Result<Vec<u8>> {
        transform(data, false)
    }
    pub fn forget(_: &[u8]) -> Result<()> {
        Ok(())
    }
}
const PAIR: &str = "pair.tauri";
pub fn profile(dir: &Path) -> Result<Option<Profile>> {
    match fs::read(dir.join(PAIR)) {
        Ok(data) => Profile::parse(&vault::read(&data)?).map(Some),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(_) => Err(KEY_ERROR),
    }
}
pub fn store_profile(dir: &Path, profile: &Profile) -> Result<()> {
    let bytes = serde_json::to_vec(profile).map_err(|_| KEY_ERROR)?;
    let data = vault::store(&bytes)?;
    if let Err(e) = write(&dir.join(PAIR), &data) {
        vault::forget(&data)?;
        return Err(e);
    }
    Ok(())
}
pub fn unpair(dir: &Path) -> Result<()> {
    let path = dir.join(PAIR);
    let bytes = fs::read(&path).map_err(|_| KEY_ERROR)?;
    vault::forget(&bytes)?;
    fs::remove_file(path).map_err(|_| KEY_ERROR)
}
// The optional, one-time Electron helper sends the profile over an anonymous pipe.
// Only accept an existing pairing, never replace a current native credential.
pub fn migrate() -> Result<()> {
    let dir = directory()?;
    if dir.join(PAIR).exists() || !dir.join("pair.bin").is_file() {
        return Err("没有需要迁移的旧版配对");
    }
    let mut bytes = vec![];
    std::io::stdin()
        .take(32769)
        .read_to_end(&mut bytes)
        .map_err(|_| KEY_ERROR)?;
    let p = Profile::parse(&bytes)?;
    if load(&dir)?["server"] != p.url {
        return Err("配对信息与原日程不一致");
    }
    store_profile(&dir, &p)?;
    if profile(&dir)?.as_ref() != Some(&p) {
        return Err(KEY_ERROR);
    }
    Ok(())
}

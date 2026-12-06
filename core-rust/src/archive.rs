//! Extraction d'archives rootfs (`.tar`, `.tar.gz`, `.tgz`) dans l'espace
//! privé de l'instance : protection contre l'échappement de chemin (les
//! entrées dangereuses sont ignorées avec un avertissement), aplatissement
//! d'un dossier racine unique et remise des droits d'exécution sur les
//! binaires standards (`bin/`, `sbin/`).

use std::io::BufReader;
use std::os::unix::fs::PermissionsExt;
use std::path::{Component, Path, PathBuf};

use flate2::read::GzDecoder;
use tar::Archive;

use crate::error::{CoreError, Result};

/// Vrai si l'archive est extractible directement en rootfs.
pub fn is_supported_rootfs(path: &Path) -> bool {
    let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
        return false;
    };
    let lower = name.to_ascii_lowercase();
    lower.ends_with(".tar.gz") || lower.ends_with(".tgz") || lower.ends_with(".tar")
}

/// Erreur claire si le format n'est pas extractible en rootfs (`.zip` GSI /
/// `.img` ext4 : un montage bloc n'est pas pris en charge ici).
pub fn check_supported_rootfs(path: &Path) -> Result<()> {
    if is_supported_rootfs(path) {
        return Ok(());
    }
    let name = path.file_name().and_then(|n| n.to_str()).unwrap_or("?");
    Err(CoreError::Unsupported(format!(
        "format d'image non extractible en rootfs: {name}; utilisez une archive \
         .tar.gz/.tgz/.tar (rootfs Linux arm64, ex. Debian/Ubuntu arm64) — les \
         .zip GSI et .img ext4 nécessitent un montage bloc non pris en charge"
    )))
}

/// Chemin destination sûr sous `dest` : refuse les chemins absolus et toute
/// composante d'échappement (`..`). Renvoie None si l'entrée est ignorable.
fn safe_join(dest: &Path, name: &Path) -> Option<PathBuf> {
    if name.is_absolute() {
        return None;
    }
    let mut out = dest.to_path_buf();
    for comp in name.components() {
        match comp {
            Component::Normal(part) => out.push(part),
            Component::CurDir => {}
            _ => return None,
        }
    }
    Some(out)
}

fn is_dir_empty(path: &Path) -> bool {
    std::fs::read_dir(path)
        .map(|mut rd| rd.next().is_none())
        .unwrap_or(true)
}

/// Extrait `src` dans `dest` (rootfs de l'instance). Extraction en deux
/// temps dans `rootfs.tmp` (même système de fichiers) pour pouvoir aplatir
/// un éventuel dossier racine unique avant la mise en place finale.
pub fn extract_rootfs(src: &Path, dest: &Path, warnings: &mut Vec<String>) -> Result<()> {
    check_supported_rootfs(src)?;
    let parent = dest.parent().ok_or_else(|| {
        CoreError::Invalid("chemin rootfs sans répertoire parent".to_string())
    })?;
    let tmp = parent.join("rootfs.tmp");
    let _ = std::fs::remove_dir_all(&tmp);
    std::fs::create_dir_all(&tmp)?;
    match extract_into(src, &tmp, warnings) {
        Ok(()) => {}
        Err(e) => {
            let _ = std::fs::remove_dir_all(&tmp);
            return Err(e);
        }
    }
    if is_dir_empty(&tmp) {
        let _ = std::fs::remove_dir_all(&tmp);
        return Err(CoreError::Invalid(format!(
            "archive vide ou illisible: {}",
            src.display()
        )));
    }
    if let Err(e) = flatten_into(&tmp, dest) {
        let _ = std::fs::remove_dir_all(&tmp);
        return Err(e);
    }
    fix_exec_bits(dest);
    let _ = std::fs::remove_dir_all(&tmp);
    Ok(())
}

fn extract_into(src: &Path, dest: &Path, warnings: &mut Vec<String>) -> Result<()> {
    let file = std::fs::File::open(src)?;
    let lower = src
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    let reader: Box<dyn std::io::Read> =
        if lower.ends_with(".tar.gz") || lower.ends_with(".tgz") {
            Box::new(GzDecoder::new(BufReader::new(file)))
        } else {
            Box::new(BufReader::new(file))
        };
    let mut archive = Archive::new(reader);
    for entry in archive.entries()? {
        let mut entry = entry?;
        let name = entry.path()?.display().to_string();
        if safe_join(dest, Path::new(&name)).is_none() {
            warnings.push(format!(
                "[core] entrée ignorée (chemin hors rootfs): {name}"
            ));
            continue;
        }
        match entry.unpack_in(dest) {
            Ok(_) => {}
            Err(e) => {
                warnings.push(format!(
                    "[core] entrée non extraite ({name}): {e}"
                ));
            }
        }
    }
    Ok(())
}

/// Dossiers standards d'un rootfs : si l'archive ne contient qu'un unique
/// dossier racine portant l'un de ces noms, c'est la structure du rootfs
/// elle-même (pas un emballage à aplatir).
const STANDARD_ROOTFS_DIRS: &[&str] = &[
    "apex", "bin", "boot", "data", "dev", "etc", "factory", "home", "lib",
    "lib64", "linkerconfig", "media", "mnt", "odm", "opt", "proc", "product",
    "root", "run", "sbin", "sdcard", "storage", "srv", "sys", "system", "tmp",
    "usr", "var",
];

fn flatten_into(tmp: &Path, dest: &Path) -> Result<()> {
    std::fs::create_dir_all(dest)?;
    let entries: Vec<PathBuf> = std::fs::read_dir(tmp)?
        .collect::<std::io::Result<Vec<_>>>()?
        .into_iter()
        .map(|e| e.path())
        .collect();
    let single_wrapped_dir = entries.len() == 1
        && entries[0].is_dir()
        && !entries[0]
            .file_name()
            .and_then(|n| n.to_str())
            .map(|n| STANDARD_ROOTFS_DIRS.contains(&n))
            .unwrap_or(false);
    if single_wrapped_dir {
        move_children(&entries[0], dest)?;
    } else {
        for path in &entries {
            let Some(name) = path.file_name() else { continue };
            move_entry(path, &dest.join(name))?;
        }
    }
    Ok(())
}

fn move_children(from: &Path, to: &Path) -> Result<()> {
    for child in std::fs::read_dir(from)? {
        let child = child?;
        move_entry(&child.path(), &to.join(child.file_name()))?;
    }
    Ok(())
}

fn move_entry(from: &Path, to: &Path) -> Result<()> {
    if std::fs::rename(from, to).is_ok() {
        return Ok(());
    }
    if from.is_dir() {
        std::fs::create_dir_all(to)?;
        move_children(from, to)?;
        std::fs::remove_dir(from)?;
    } else {
        std::fs::copy(from, to)?;
    }
    Ok(())
}

/// Certains rootfs sont empaquetés sans bit d'exécution sur les binaires ;
/// sans cette correction, proot/chroot échoue avec « permission denied ».
fn fix_exec_bits(rootfs: &Path) {
    let Ok(read_dir) = std::fs::read_dir(rootfs) else {
        return;
    };
    for entry in read_dir.flatten() {
        let path = entry.path();
        if path.is_dir() {
            fix_exec_bits(&path);
        } else if path.is_file() {
            let Some(parent) = path.parent().and_then(|p| p.file_name()) else {
                continue;
            };
            if parent != "bin" && parent != "sbin" {
                continue;
            }
            if let Ok(meta) = std::fs::metadata(&path) {
                if meta.permissions().mode() & 0o111 == 0 {
                    let _ = std::fs::set_permissions(
                        &path,
                        std::fs::Permissions::from_mode(0o755),
                    );
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::write::GzEncoder;
    use std::fs::File;

    fn tmpdir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "vc-arch-{tag}-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write_tar_gz(path: &Path, entries: &[(&str, &str)]) {
        let file = File::create(path).unwrap();
        let encoder = GzEncoder::new(file, flate2::Compression::fast());
        let mut builder = tar::Builder::new(encoder);
        for (name, content) in entries {
            let mut header = tar::Header::new_gnu();
            header.set_size(content.len() as u64);
            header.set_mode(0o755);
            header.set_cksum();
            builder
                .append_data(&mut header, name, content.as_bytes())
                .unwrap();
        }
        builder.into_inner().unwrap().finish().unwrap();
    }

    fn write_tar_gz_raw(path: &Path, entries: &[(&[u8], &[u8])]) {
        let file = File::create(path).unwrap();
        let encoder = GzEncoder::new(file, flate2::Compression::fast());
        let mut builder = tar::Builder::new(encoder);
        for (name, content) in entries {
            let mut header = tar::Header::new_gnu();
            header.set_size(content.len() as u64);
            header.set_mode(0o644);
            header.set_entry_type(tar::EntryType::Regular);
            let gnu = header.as_gnu_mut().unwrap();
            let mut name_buf = [0u8; 100];
            name_buf[..name.len()].copy_from_slice(name);
            gnu.name = name_buf;
            header.set_cksum();
            builder.append(&header, *content).unwrap();
        }
        builder.into_inner().unwrap().finish().unwrap();
    }

    #[test]
    fn flattens_single_top_level_directory() {
        let base = tmpdir("flat");
        let rootfs = base.join("rootfs");
        let archive = base.join("rootfs.tar.gz");
        write_tar_gz(
            &archive,
            &[
                ("ubuntu-rootfs/bin/sh", "#!/bin/sh\n"),
                ("ubuntu-rootfs/etc/os-release", "ID=debian\n"),
            ],
        );
        let mut warnings = Vec::new();
        extract_rootfs(&archive, &rootfs, &mut warnings).unwrap();
        assert!(rootfs.join("bin/sh").is_file());
        assert!(rootfs.join("etc/os-release").is_file());
        assert!(!rootfs.join("ubuntu-rootfs").exists());
        assert!(!base.join("rootfs.tmp").exists());
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn keeps_multi_root_archives_asis() {
        let base = tmpdir("multi");
        let rootfs = base.join("rootfs");
        let archive = base.join("rootfs.tar.gz");
        write_tar_gz(
            &archive,
            &[("bin/sh", "#!/bin/sh\n"), ("etc/hostname", "vortex\n")],
        );
        let mut warnings = Vec::new();
        extract_rootfs(&archive, &rootfs, &mut warnings).unwrap();
        assert!(rootfs.join("bin/sh").is_file());
        assert!(rootfs.join("etc/hostname").is_file());
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn skips_path_traversal_entries() {
        let base = tmpdir("traversal");
        let rootfs = base.join("rootfs");
        let archive = base.join("rootfs.tar.gz");
        write_tar_gz_raw(
            &archive,
            &[(b"../evil.txt" as &[u8], b"x" as &[u8]), (b"good.txt" as &[u8], b"y" as &[u8])],
        );
        let mut warnings = Vec::new();
        extract_rootfs(&archive, &rootfs, &mut warnings).unwrap();
        assert!(rootfs.join("good.txt").is_file());
        assert!(!base.join("evil.txt").exists());
        assert!(warnings.iter().any(|w| w.contains("evil.txt")));
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn rejects_unsupported_formats() {
        let base = tmpdir("format");
        let zip = base.join("gsi-image.zip");
        std::fs::write(&zip, b"PK").unwrap();
        let err = check_supported_rootfs(&zip).unwrap_err();
        assert!(matches!(err, CoreError::Unsupported(_)));
        assert!(is_supported_rootfs(&base.join("rootfs.tar.gz")));
        assert!(is_supported_rootfs(&base.join("rootfs.tgz")));
        assert!(is_supported_rootfs(&base.join("rootfs.tar")));
        assert!(!is_supported_rootfs(&base.join("system.img")));
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn restores_exec_bit_in_bin_dirs() {
        let base = tmpdir("exec");
        let rootfs = base.join("rootfs");
        let archive = base.join("rootfs.tar.gz");
        let file = File::create(&archive).unwrap();
        let encoder = GzEncoder::new(file, flate2::Compression::fast());
        let mut builder = tar::Builder::new(encoder);
        let mut header = tar::Header::new_gnu();
        header.set_size(4);
        header.set_mode(0o644);
        header.set_cksum();
        builder
            .append_data(&mut header, "bin/sh", b"#!/bin/sh\n" as &[u8])
            .unwrap();
        builder.into_inner().unwrap().finish().unwrap();
        let mut warnings = Vec::new();
        extract_rootfs(&archive, &rootfs, &mut warnings).unwrap();
        let mode = std::fs::metadata(rootfs.join("bin/sh"))
            .unwrap()
            .permissions()
            .mode();
        assert_eq!(mode & 0o111, 0o111);
        let _ = std::fs::remove_dir_all(&base);
    }
}

//! Pont JNI vers Kotlin (`com.vortex.inspector.logs.NativeCore`).
//!
//! Deux points d'entrée statiques :
//! - `nativeFilterBatch` : filtre un lot d'entrées encodées et renvoie un
//!   tableau d'octets 0/1 (une valeur par entrée, même ordre) ;
//! - `nativeAnalyzeBatch` : analyse un lot d'entrées et renvoie les anomalies
//!   encodées sous forme de chaînes.
//!
//! Encodage d'une entrée (champs séparés par `\u{1F}`) :
//! `timestamp \u{1F} pid \u{1F} tid \u{1F} level \u{1F} tag \u{1F} message`
//! Encodage d'une anomalie : `id \u{1F} severity \u{1F} title \u{1F}
//! description \u{1F} recommendation \u{1F}` suivi des preuves séparées par
//! `\u{1E}`.
//!
//! Toutes les méthodes renvoient un résultat vide (jamais d'exception, jamais
//! de panique) en cas d'entrée invalide : côté Kotlin, `NativeCore` replie
//! alors sur l'implémentation pure Kotlin.

use jni::objects::{JByteArray, JClass, JIntArray, JObjectArray, JString};
use jni::sys::{jbyte, jint};
use jni::JNIEnv;

use crate::diag::{self, Finding};
use crate::filter;
use crate::parser::{self, Entry};

const FIELD_SEPARATOR: char = '\u{1F}';
const EVIDENCE_SEPARATOR: char = '\u{1E}';

fn get_string(env: &mut JNIEnv, value: &JString) -> String {
    env.get_string(value)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

fn decode_entry(text: &str) -> Option<Entry> {
    let parts: Vec<&str> = text.split(FIELD_SEPARATOR).collect();
    if parts.len() < 6 {
        return None;
    }
    let pid = parts[1].parse::<i32>().unwrap_or(0);
    let tid = parts[2].parse::<i32>().unwrap_or(0);
    let level = parts[3]
        .parse::<u8>()
        .map(|l| l.min(parser::LEVEL_LABELS.len() as u8 - 1))
        .unwrap_or(2);
    Some(Entry {
        timestamp: parts[0].to_string(),
        pid,
        tid,
        level,
        tag: parts[4].to_string(),
        message: parts[5].to_string(),
        continuation: false,
    })
}

fn encode_finding(finding: &Finding) -> String {
    let mut out = format!(
        "{}{}{}{}{}{}{}{}",
        finding.id,
        FIELD_SEPARATOR,
        finding.severity,
        FIELD_SEPARATOR,
        finding.title,
        FIELD_SEPARATOR,
        finding.description,
        FIELD_SEPARATOR
    );
    out.push_str(&finding.recommendation);
    out.push(FIELD_SEPARATOR);
    out.push_str(&finding.evidence.join(&EVIDENCE_SEPARATOR.to_string()));
    out
}

fn read_entries(env: &mut JNIEnv, entries: &JObjectArray) -> Vec<Entry> {
    let mut list = Vec::new();
    let Ok(len) = env.get_array_length(entries) else {
        return list;
    };
    for i in 0..len {
        let Ok(obj) = env.get_object_array_element(entries, i) else {
            continue;
        };
        let jstr = JString::from(obj);
        let text = env
            .get_string(&jstr)
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();
        if let Some(entry) = decode_entry(&text) {
            list.push(entry);
        }
    }
    list
}

/// Filtre un lot d'entrées. Renvoie un `byte[]` de 0/1 (même ordre que les
/// entrées reçues) : 1 = l'entrée passe les filtres courants.
#[no_mangle]
pub extern "system" fn Java_com_vortex_inspector_logs_NativeCore_nativeFilterBatch<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    entries: JObjectArray<'local>,
    levels_mask: jint,
    keyword: JString<'local>,
    target_package: JString<'local>,
    pids: JIntArray<'local>,
) -> JByteArray<'local> {
    let built = filter_batch(&mut env, &entries, levels_mask, &keyword, &target_package, &pids);
    built.unwrap_or_default()
}

fn filter_batch<'local>(
    env: &mut JNIEnv<'local>,
    entries: &JObjectArray<'local>,
    levels_mask: jint,
    keyword: &JString<'local>,
    target_package: &JString<'local>,
    pids: &JIntArray<'local>,
) -> jni::errors::Result<JByteArray<'local>> {
    let keyword = get_string(env, keyword);
    let target_package = get_string(env, target_package);
    let len = env.get_array_length(entries)?;
    let pid_list: Vec<i32> = {
        let n = env.get_array_length(pids)?;
        let mut buffer = vec![0 as jint; n as usize];
        if n > 0 {
            env.get_int_array_region(pids, 0, &mut buffer)?;
        }
        buffer.into_iter().map(|v| v as i32).collect()
    };
    let mask = (levels_mask & 0xFF) as u8;
    let mut out = vec![0 as jbyte; len as usize];
    for (i, index) in (0..len).enumerate() {
        let Ok(obj) = env.get_object_array_element(entries, index) else {
            continue;
        };
        let jstr = JString::from(obj);
        let text = env
            .get_string(&jstr)
            .map(|s| s.to_string_lossy().into_owned())
            .unwrap_or_default();
        if let Some(entry) = decode_entry(&text) {
            if filter::matches(&entry, mask, &keyword, &target_package, &pid_list) {
                out[i] = 1;
            }
        }
    }
    let array = env.new_byte_array(out.len() as i32)?;
    if !out.is_empty() {
        env.set_byte_array_region(&array, 0, &out)?;
    }
    Ok(array)
}

/// Analyse un lot d'entrées et renvoie les anomalies encodées (une chaîne par
/// anomalie, cf. en-tête de module), dans l'ordre Kotlin Binder → Crash →
/// Kill → Touch.
#[no_mangle]
pub extern "system" fn Java_com_vortex_inspector_logs_NativeCore_nativeAnalyzeBatch<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    entries: JObjectArray<'local>,
    target_package: JString<'local>,
) -> JObjectArray<'local> {
    let built = analyze_batch(&mut env, &entries, &target_package);
    built.unwrap_or_else(|_| JObjectArray::default())
}

fn analyze_batch<'local>(
    env: &mut JNIEnv<'local>,
    entries: &JObjectArray<'local>,
    target_package: &JString<'local>,
) -> jni::errors::Result<JObjectArray<'local>> {
    let target_package = get_string(env, target_package);
    let list = read_entries(env, entries);
    let findings = diag::analyze(&list, &target_package);
    let encoded: Vec<String> = findings.iter().map(encode_finding).collect();
    let empty = env.new_string("")?;
    let array = env.new_object_array(encoded.len() as i32, "java/lang/String", &empty)?;
    for (i, text) in encoded.iter().enumerate() {
        let value = env.new_string(text)?;
        env.set_object_array_element(&array, i as i32, value)?;
    }
    Ok(array)
}

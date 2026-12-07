//! Filtrage des entrées logcat, sémantique identique à
//! `LogParser.matchesFilters` côté Kotlin.
//!
//! Particularité conservée : un mot-clé qui correspond exactement au PID de
//! l'entrée (`keywordIsPid`) court-circuite à la fois le filtre mot-clé et le
//! filtre package, pour que la recherche « 11203 » affiche bien les lignes de
//! ce PID même sans correspondance de package.

use crate::parser::Entry;

/// Comparaison insensible à la casse (équivalent Kotlin
/// `contains(other, ignoreCase = true)`).
pub fn contains_ignore_case(haystack: &str, needle: &str) -> bool {
    if needle.is_empty() {
        return true;
    }
    haystack
        .to_lowercase()
        .contains(&needle.to_lowercase())
}

/// Masque de niveaux : `0` = tous les niveaux, sinon le bit `i` active le
/// niveau `i` (V=0 … F=5, cf. `parser::LEVEL_LABELS`).
pub fn levels_mask_from(labels: &[char]) -> u8 {
    let mut mask = 0u8;
    for label in labels {
        if let Some(idx) = crate::parser::LEVEL_LABELS.iter().position(|l| l == label) {
            mask |= 1 << idx;
        }
    }
    mask
}

/// Décide si une entrée passe les filtres courants.
pub fn matches(
    entry: &Entry,
    levels_mask: u8,
    keyword: &str,
    target_package: &str,
    pids: &[i32],
) -> bool {
    if levels_mask != 0 && (levels_mask & (1 << entry.level)) == 0 {
        return false;
    }
    let kw = keyword.trim();
    let keyword_is_pid = !kw.is_empty() && entry.pid.to_string() == kw;
    if !kw.is_empty()
        && !keyword_is_pid
        && !contains_ignore_case(&entry.message, kw)
        && !contains_ignore_case(&entry.tag, kw)
    {
        return false;
    }
    if !target_package.is_empty() && !keyword_is_pid {
        let mentions = entry.message.contains(target_package) || entry.tag.contains(target_package);
        if !pids.contains(&entry.pid) && !mentions {
            return false;
        }
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::parser::parse_line;

    fn entry(line: &str) -> Entry {
        parse_line(line, None).expect("entête valide")
    }

    #[test]
    fn masque_niveaux() {
        let e = entry("01-01 13:30:00.000 1 2 D Tag: message");
        assert!(matches(&e, 0, "", "", &[]));
        assert!(!matches(&e, levels_mask_from(&['W']), "", "", &[]));
        assert!(matches(
            &e,
            levels_mask_from(&['W', 'D']),
            "",
            "",
            &[]
        ));
    }

    #[test]
    fn mot_cle_matche_tag_ou_message_insensible_casse() {
        let e = entry("01-01 13:30:00.000 1 2 I ActivityTaskManager: Displayed com.vortex.droid");
        assert!(matches(&e, 0, "displayed", "", &[]));
        assert!(matches(&e, 0, "activitytask", "", &[]));
        assert!(!matches(&e, 0, "inexistant", "", &[]));
    }

    #[test]
    fn mot_cle_pid_court_circuite_filtres() {
        let e = entry("01-01 13:30:00.000 1234 1234 I Chatty: uid=1000 rien à voir");
        assert!(matches(&e, 0, "1234", "com.autre.app", &[]));
        assert!(!matches(&e, 0, "123", "com.autre.app", &[]));
    }

    #[test]
    fn filtre_package_par_pid_ou_mention() {
        let e = entry("01-01 13:30:00.000 11203 11203 I Tag: process com.vortex.droid démarré");
        assert!(matches(&e, 0, "", "com.vortex.droid", &[]));
        assert!(matches(&e, 0, "", "com.vortex.droid", &[11203]));
        let sans_rapport = entry("01-01 13:30:00.000 99 99 I Tag: rien");
        assert!(!matches(&sans_rapport, 0, "", "com.vortex.droid", &[11203]));
        assert!(!matches(&sans_rapport, 0, "", "com.vortex.droid", &[]));
    }

    #[test]
    fn package_vide_desactive_le_filtre() {
        let e = entry("01-01 13:30:00.000 99 99 I Tag: n'importe quoi");
        assert!(matches(&e, 0, "", "", &[]));
    }
}

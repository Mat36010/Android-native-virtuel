//! Parsing des lignes logcat au format `logcat -v threadtime`.
//!
//! Format attendu pour une entrée d'en-tête :
//! `MM-DD HH:MM:SS.mmm PID TID L TAG: MSG`
//!
//! Toute ligne non reconnue est une continuation du message de l'entrée
//! précédente (stack traces Java/natives). Sémantique identique à
//! `LogParser.parse` côté Kotlin (regex
//! `^(\d{2}-\d{2})\s+(\d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+(.+?)\s*:\s(.*)$`),
//! implémentée sans dépendance externe pour rester rapide sur le buffer
//! complet (jusqu'à 20 000 lignes re-parsées au fil du flux).

/// Niveaux logcat : V=0, D=1, I=2, W=3, E=4, F=5.
pub const LEVEL_LABELS: [char; 6] = ['V', 'D', 'I', 'W', 'E', 'F'];

/// Une entrée logcat (ou une continuation fusionnée dans son message).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    pub timestamp: String,
    pub pid: i32,
    pub tid: i32,
    pub level: u8,
    pub tag: String,
    pub message: String,
    pub continuation: bool,
}

impl Entry {
    /// Représentation brute utilisée comme preuve dans les rapports :
    /// `ts pid/tid L tag: msg`.
    pub fn raw(&self) -> String {
        format!(
            "{} {}/{} {} {}: {}",
            self.timestamp,
            self.pid,
            self.tid,
            level_label(self.level),
            self.tag,
            self.message
        )
    }

    fn continuation_from(previous: &Entry, line: &str) -> Entry {
        Entry {
            timestamp: previous.timestamp.clone(),
            pid: previous.pid,
            tid: previous.tid,
            level: previous.level,
            tag: previous.tag.clone(),
            message: format!("{}\n{}", previous.message, line.trim()),
            continuation: true,
        }
    }
}

/// Libellé d'un niveau (`V`, `D`, `I`, `W`, `E`, `F`).
pub fn level_label(level: u8) -> char {
    LEVEL_LABELS
        .get(usize::from(level))
        .copied()
        .unwrap_or('I')
}

/// Parse une ligne brute : entrée d'en-tête, ou continuation de l'entrée
/// précédente. Renvoie `None` si la ligne est ignorée (vide, sans précédent).
pub fn parse_line(line: &str, previous: Option<&Entry>) -> Option<Entry> {
    let cleaned = line.trim_end_matches('\r');
    if let Some(entry) = parse_header(cleaned) {
        return Some(entry);
    }
    let prev = previous?;
    let trimmed = cleaned.trim();
    if trimmed.is_empty() {
        return None;
    }
    Some(Entry::continuation_from(prev, cleaned))
}

/// Curseur de lecture manuel (remplace la regex, sans allocation intermédiaire).
struct Cursor<'a> {
    s: &'a str,
    b: &'a [u8],
    i: usize,
}

impl<'a> Cursor<'a> {
    fn new(s: &'a str) -> Cursor<'a> {
        Cursor {
            s,
            b: s.as_bytes(),
            i: 0,
        }
    }

    fn digits(&mut self, exact: usize) -> Option<&'a str> {
        let start = self.i;
        let end = start.checked_add(exact)?;
        if end > self.b.len() {
            return None;
        }
        for &c in &self.b[start..end] {
            if !c.is_ascii_digit() {
                return None;
            }
        }
        self.i = end;
        Some(&self.s[start..end])
    }

    fn digits_min(&mut self, min: usize) -> Option<&'a str> {
        let start = self.i;
        let mut end = start;
        while end < self.b.len() && self.b[end].is_ascii_digit() {
            end += 1;
        }
        if end - start < min {
            return None;
        }
        self.i = end;
        Some(&self.s[start..end])
    }

    fn whitespace(&mut self) -> Option<()> {
        if self.i >= self.b.len() || !self.b[self.i].is_ascii_whitespace() {
            return None;
        }
        while self.i < self.b.len() && self.b[self.i].is_ascii_whitespace() {
            self.i += 1;
        }
        Some(())
    }

    fn expect(&mut self, c: u8) -> Option<()> {
        if self.b.get(self.i) == Some(&c) {
            self.i += 1;
            Some(())
        } else {
            None
        }
    }

    fn peek(&self) -> Option<u8> {
        self.b.get(self.i).copied()
    }
}

fn parse_header(line: &str) -> Option<Entry> {
    let mut c = Cursor::new(line);
    let month = c.digits(2)?.to_string();
    c.expect(b'-')?;
    let day = c.digits(2)?;
    c.whitespace()?;
    let hour = c.digits(2)?;
    c.expect(b':')?;
    let minute = c.digits(2)?;
    c.expect(b':')?;
    let second = c.digits(2)?;
    c.expect(b'.')?;
    let millis = c.digits(3)?;
    c.whitespace()?;
    let pid = c.digits_min(1)?.parse::<i32>().ok()?;
    c.whitespace()?;
    let tid = c.digits_min(1)?.parse::<i32>().ok()?;
    c.whitespace()?;
    let level = match c.peek()? {
        b'V' => 0u8,
        b'D' => 1,
        b'I' => 2,
        b'W' => 3,
        b'E' => 4,
        b'F' => 5,
        _ => return None,
    };
    c.i += 1;
    c.whitespace()?;

    let rest = &line[c.i..];
    let (tag, message) = split_tag_message(rest)?;
    Some(Entry {
        timestamp: format!("{}-{} {}:{}:{}.{}", month, day, hour, minute, second, millis),
        pid,
        tid,
        level,
        tag,
        message,
        continuation: false,
    })
}

/// Équivalent de `(.+?)\s*:\s(.*)$` : le tag est la plus courte séquence
/// non vide suivie (après blancs facultatifs) d'un `:` lui-même suivi d'au
/// moins un blanc ; le message est le reste.
fn split_tag_message(rest: &str) -> Option<(String, String)> {
    let bytes = rest.as_bytes();
    for (idx, &ch) in bytes.iter().enumerate() {
        if ch == b':' && idx > 0 && bytes.get(idx + 1).is_some_and(|n| n.is_ascii_whitespace()) {
            let tag = rest[..idx].trim_end().to_string();
            let message = rest[idx + 2..].to_string();
            return Some((tag, message));
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    const HEADER: &str = "01-01 13:30:00.000 11203 11203 W ActivityManager: Killing 11203:com.vortex.droid/u0a448 (adj 900): crash";

    #[test]
    fn parse_entete_threadtime() {
        let entry = parse_line(HEADER, None).expect("entête valide");
        assert_eq!(entry.timestamp, "01-01 13:30:00.000");
        assert_eq!(entry.pid, 11203);
        assert_eq!(entry.tid, 11203);
        assert_eq!(entry.level, 3);
        assert_eq!(entry.tag, "ActivityManager");
        assert_eq!(
            entry.message,
            "Killing 11203:com.vortex.droid/u0a448 (adj 900): crash"
        );
        assert!(!entry.continuation);
    }

    #[test]
    fn continuation_fusionnee_dans_le_message_precedent() {
        let prev = parse_line(HEADER, None).unwrap();
        let line = "    at core_rust::runtime::init_surface (libcore_rust.so+0x4a12c)";
        let entry = parse_line(line, Some(&prev)).expect("continuation");
        assert!(entry.continuation);
        assert_eq!(entry.pid, prev.pid);
        assert_eq!(entry.tag, "ActivityManager");
        assert!(entry
            .message
            .ends_with("at core_rust::runtime::init_surface (libcore_rust.so+0x4a12c)"));
        assert!(entry.message.contains('\n'));
    }

    #[test]
    fn continuation_ignoree_sans_entree_precedente() {
        assert!(parse_line("  suite de trace", None).is_none());
        let prev = parse_line(HEADER, None).unwrap();
        assert!(parse_line("   ", Some(&prev)).is_none());
    }

    #[test]
    fn cr_final_et_tag_contenant_deux_points() {
        let line = "01-02 08:15:42.123 456 789 E libcore: time=12:34 msg";
        let entry = parse_line(format!("{line}\r").as_str(), None).unwrap();
        assert_eq!(entry.timestamp, "01-02 08:15:42.123");
        assert_eq!(entry.tag, "libcore");
        assert_eq!(entry.message, "time=12:34 msg");
    }

    #[test]
    fn lignes_non_log_rejetees() {
        assert!(parse_line("--------- beginning of crash", None).is_none());
        assert!(parse_line("01-01 13:30:00.000 xyz abc W T: m", None).is_none());
    }

    #[test]
    fn niveaux_tous_reconnus() {
        for (idx, label) in LEVEL_LABELS.iter().enumerate() {
            let line = format!("01-01 13:30:00.000 1 2 {label} Tag: m");
            let entry = parse_line(&line, None).expect("niveau reconnu");
            assert_eq!(entry.level, idx as u8);
        }
    }
}

//! Composition and candidate selection for the Liu keyboard scheme.

use crate::engine::{Key, KeyKind, Output, MOD_COMMAND, MOD_CONTROL, MOD_OPTION, MOD_SHIFT};
use crate::liu::{confusable_lexicon_suggestions, lexicon_word_bonus, rerank_scores, LiuTable, LIU_FUZZY_MAX_CANDS};
use std::sync::Arc;

// ponytail: Start with a 1.0 log10 promotion threshold; tune it with real typing.
pub const LIU_DELTA: f64 = 1.0;
const MAX_CODE_LEN: usize = 5;
const MAX_ENGLISH_LEN: usize = 32;

pub struct LiuComposer {
    table: Arc<LiuTable>,
    buf: String,
    cands: Vec<String>,
    english_enabled: bool,
    english_run: bool,
}

pub struct LiuStep {
    pub handled: bool,
    pub commit: String,
}

impl LiuComposer {
    pub fn new(table: Arc<LiuTable>) -> Self {
        Self {
            table,
            buf: String::new(),
            cands: Vec::new(),
            english_enabled: false,
            english_run: false,
        }
    }

    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    pub fn clear(&mut self) {
        self.buf.clear();
        self.cands.clear();
        self.english_run = false;
    }

    fn take_raw(&mut self) -> String {
        let commit = std::mem::take(&mut self.buf);
        self.clear();
        commit
    }

    pub fn key(&mut self, k: &Key, left: &str, score: impl Fn(&str, &str) -> f64) -> LiuStep {
        self.key_batch(k, left, |ctx, cands| cands.iter().map(|cand| score(ctx, cand)).collect())
    }

    pub fn key_batch(&mut self, k: &Key, left: &str, score_batch: impl Fn(&str, &[String]) -> Vec<f64>) -> LiuStep {
        self.key_batch_with_english(k, left, score_batch, false, |_| false)
    }

    pub fn key_with_english(
        &mut self,
        k: &Key,
        left: &str,
        score: impl Fn(&str, &str) -> f64,
        english_enabled: bool,
        is_english_word: impl Fn(&str) -> bool,
    ) -> LiuStep {
        self.key_batch_with_english(
            k,
            left,
            |ctx, cands| cands.iter().map(|cand| score(ctx, cand)).collect(),
            english_enabled,
            is_english_word,
        )
    }

    pub fn key_batch_with_english(
        &mut self,
        k: &Key,
        left: &str,
        score_batch: impl Fn(&str, &[String]) -> Vec<f64>,
        english_enabled: bool,
        is_english_word: impl Fn(&str) -> bool,
    ) -> LiuStep {
        self.key_full(k, left, score_batch, english_enabled, is_english_word, |_| false, |_| Vec::new())
    }

    pub fn key_full(
        &mut self,
        k: &Key,
        left: &str,
        score_batch: impl Fn(&str, &[String]) -> Vec<f64>,
        english_enabled: bool,
        is_english_word: impl Fn(&str) -> bool,
        has_word: impl Fn(&str) -> bool,
        words_with_prefix: impl Fn(&str) -> Vec<String>,
    ) -> LiuStep {
        let mut step = LiuStep {
            handled: !self.is_empty(),
            commit: String::new(),
        };
        self.set_english(english_enabled, &is_english_word);
        if k.modifiers & (MOD_CONTROL | MOD_OPTION | MOD_COMMAND) != 0 {
            return step;
        }

        // ponytail: A settings toggle gates new runs; let an open run finish without losing its text.
        if english_enabled
            && !self.english_run
            && k.kind == KeyKind::Char
            && matches!(k.modifiers, 0 | MOD_SHIFT)
            && k.ch.is_ascii_alphabetic()
            && ((self.buf.is_empty() && k.modifiers == MOD_SHIFT)
                || (self.buf.len() == MAX_CODE_LEN - 1
                    && self.buf.bytes().all(|b| b.is_ascii_alphabetic())))
        {
            self.english_run = true;
            self.cands.clear();
        }
        if self.english_run {
            step.handled = true;
            match (k.kind, k.ch, k.modifiers) {
                (KeyKind::Space | KeyKind::Enter, ..) => step.commit = self.take_raw(),
                (KeyKind::Backspace, ..) => {
                    self.buf.pop();
                    self.english_run = !self.buf.is_empty();
                }
                (KeyKind::Esc, ..) => self.clear(),
                _ if self.buf.len() < MAX_ENGLISH_LEN => {
                    let ch = match (k.kind, k.ch, k.modifiers) {
                        (KeyKind::Char, ch, MOD_SHIFT) if ch.is_ascii_alphabetic() => {
                            Some(ch.to_ascii_uppercase())
                        }
                        (KeyKind::Char, ch, 0) if ch.is_ascii_alphabetic() => {
                            Some(ch.to_ascii_lowercase())
                        }
                        (KeyKind::Char, '-' | '_', MOD_SHIFT) => Some('_'), // Windows sends the unshifted keycap.
                        (KeyKind::Char, ch @ ('-' | '_' | '.' | '\''), 0)
                        | (KeyKind::Char | KeyKind::Keypad, ch @ '0'..='9', 0) => Some(ch),
                        _ => None,
                    };
                    if let Some(ch) = ch {
                        self.buf.push(ch);
                    }
                }
                _ => {}
            }
            return step;
        }

        let changed = match (k.kind, k.ch, k.modifiers) {
            // Only ASCII roots go into buf, so its byte length is also its character count.
            (KeyKind::Char, ch @ ('a'..='z' | ',' | '.' | '\'' | '[' | ']'), 0)
                if self.buf.len() < MAX_CODE_LEN =>
            {
                self.buf.push(ch);
                step.handled = true;
                true
            }
            (KeyKind::Backspace, ..) => self.buf.pop().is_some(),
            (KeyKind::Space, ..) => {
                step.commit = if self.cands.is_empty() && self.known_english(&is_english_word) {
                    self.take_raw()
                } else {
                    self.pick(0).unwrap_or_default()
                };
                false
            }
            (KeyKind::Char, ch @ '1'..='9', 0) => {
                let index = (ch as usize) - ('1' as usize);
                step.commit = self.pick(index).unwrap_or_default();
                false
            }
            (KeyKind::Esc, ..) => {
                self.clear();
                false
            }
            (KeyKind::Enter, ..) => {
                step.commit = self.take_raw();
                false
            }
            _ => false,
        };
        if changed {
            let cands = self.table.candidates(&self.buf);
            let rank = |cands: &[String]| {
                if cands.len() < 2 {
                    cands.to_vec()
                } else {
                    rerank_scores(cands, &score_batch(left, cands), LIU_DELTA)
                }
            };
            if !cands.is_empty() {
                self.cands = rank(cands);
                self.cands.extend(confusable_lexicon_suggestions(left, cands, has_word, words_with_prefix));
                self.append_english_candidate(is_english_word);
            } else if (2..=4).contains(&self.buf.len()) && !self.known_english(&is_english_word) {
                let mut neighbors = self.table.adjacent_key_candidates(&self.buf, 24);
                // Membership includes packs; the batch scorer still applies the stronger pack weight.
                neighbors.sort_by_cached_key(|cand| lexicon_word_bonus(left, cand, &has_word, |_| false) == 0.0);
                neighbors.truncate(LIU_FUZZY_MAX_CANDS);
                self.cands = rank(&neighbors);
            } else {
                self.cands.clear();
            }
        }
        step
    }

    pub(crate) fn set_english(&mut self, enabled: bool, is_english_word: impl Fn(&str) -> bool) {
        if self.english_enabled == enabled {
            return;
        }
        self.english_enabled = enabled;
        // A direct pick can use the cache before the next key. Preserve exact-code ranking and shape hints.
        if self.cands.is_empty() {
            return;
        }
        let exact = self.table.candidates(&self.buf);
        if exact.is_empty() {
            // English takes precedence over a previously cached fuzzy list.
            if self.known_english(is_english_word) {
                self.cands.clear();
            }
        } else if enabled {
            self.append_english_candidate(is_english_word);
        } else if self.cands.last() == Some(&self.buf) && !exact.contains(&self.buf) {
            self.cands.pop();
        }
    }

    fn known_english(&self, is_english_word: impl Fn(&str) -> bool) -> bool {
        self.english_enabled
            && !self.buf.is_empty()
            && self.buf.bytes().all(|b| b.is_ascii_alphabetic())
            && is_english_word(&self.buf)
    }

    fn append_english_candidate(&mut self, is_english_word: impl Fn(&str) -> bool) {
        if !self.cands.is_empty()
            && (2..MAX_CODE_LEN).contains(&self.buf.len())
            && self.known_english(is_english_word)
            && !self.cands.contains(&self.buf)
        {
            self.cands.push(self.buf.clone());
        }
    }

    pub fn preedit(&self) -> &str {
        &self.buf
    }

    pub fn candidates(&self) -> &[String] {
        &self.cands
    }

    pub fn pick(&mut self, index: usize) -> Option<String> {
        let commit = self.cands.get(index)?.clone();
        self.clear();
        Some(commit)
    }

    pub(crate) fn output(&self, handled: bool, commit: String) -> Output {
        let cursor_utf16 = self.preedit().encode_utf16().count() as u32;
        Output {
            handled,
            commit,
            preedit: self.preedit().to_owned(),
            cursor_utf16,
            candidates: self.candidates().to_vec(),
            selected: (!self.cands.is_empty()).then_some(0),
            columns: 0,
            first: 0,
            total: self.cands.len() as u32,
            vertical: 0,
            english_run_utf16_start: 0,
            english_run_utf16_len: if self.english_run { cursor_utf16 } else { 0 },
            active_span_utf16_start: 0,
            active_span_utf16_len: 0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn composer() -> LiuComposer {
        LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\na 對\na 夕\nab 晶\n%chardef end\n",
        )))
    }

    fn key(c: &mut LiuComposer, k: Key) -> LiuStep {
        c.key(&k, "", |_, _| f64::NAN)
    }

    #[test]
    fn liu_fuzzy_shortlist_prioritizes_words_before_batch_reranking() {
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\nac 甲\nac 乙\nac 丙\nac 丁\nac 戊\nab 夕\nab 日\n%chardef end\n",
        )));
        for ch in "av".chars() {
            c.key_full(
                &Key::ch(ch, 0),
                "今",
                |left, cands| {
                    assert_eq!(left, "今");
                    assert_eq!(cands, ["夕", "日", "甲", "乙", "丙"]);
                    vec![0.0, 2.0, 0.0, 0.0, 0.0]
                },
                false,
                |_| false,
                |w| matches!(w, "今夕" | "今日"),
                |_| panic!("fuzzy candidates must not trigger shape hints"),
            );
        }
        assert_eq!(c.candidates(), ["日", "夕", "甲", "乙", "丙"]);
        assert_eq!(key(&mut c, Key::new(KeyKind::Space)).commit, "日");
    }

    #[test]
    fn liu_fuzzy_respects_exact_hits_length_and_english_runs() {
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\na 對\nab 晶\nav 甲\nabbbb 五\n%chardef end\n",
        )));
        for (code, want) in [("s", &[][..]), ("av", &["甲"][..]), ("abbbv", &[][..])] {
            c.clear();
            for ch in code.chars() {
                key(&mut c, Key::ch(ch, 0));
            }
            assert_eq!(c.candidates(), want);
        }
        c.clear();
        english_key(&mut c, Key::ch('a', MOD_SHIFT));
        let o = english_key(&mut c, Key::ch('v', 0));
        assert_eq!(o.english_run_utf16_len, 2);
        assert!(o.candidates.is_empty());
        assert_eq!(english_key(&mut c, Key::new(KeyKind::Space)).commit, "Av");
    }

    #[test]
    fn liu_shape_hints_follow_ranked_candidates_without_being_scored() {
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\nch 擊\nch 導\n%chardef end\n",
        )));
        let mut press = |k: Key, left: &str, existing: bool| {
            c.key_full(
                &k,
                left,
                |_, cands| {
                    assert_eq!(cands, ["擊", "導"]);
                    vec![0.0, 2.0]
                },
                true,
                |w| w == "ch",
                |w| existing && w == "引導",
                |p| {
                    assert_eq!(p, "引");
                    vec!["引擎".into(), "引擎".into()]
                },
            );
            c.candidates().to_vec()
        };
        for (left, existing, want) in [
            ("引", false, &["導", "擊", "擎", "ch"][..]),
            ("引", true, &["導", "擊", "ch"][..]),
            ("引。", false, &["導", "擊", "ch"][..]),
        ] {
            press(Key::ch('c', 0), left, existing);
            assert_eq!(press(Key::ch('h', 0), left, existing).as_slice(), want);
            assert!(press(Key::new(KeyKind::Esc), left, existing).is_empty());
        }
    }

    #[test]
    fn space_commits_first_candidate() {
        let mut c = composer();
        assert!(key(&mut c, Key::ch('a', 0)).handled);
        assert!(key(&mut c, Key::ch('b', 0)).handled);
        assert_eq!(c.preedit(), "ab");
        assert_eq!(c.candidates(), ["晶"]);
        let step = key(&mut c, Key::new(KeyKind::Space));
        assert!(step.handled);
        assert_eq!(step.commit, "晶");
        assert!(c.is_empty() && c.candidates().is_empty());
    }

    #[test]
    fn number_selects_candidate_in_table_order() {
        let mut c = composer();
        key(&mut c, Key::ch('a', 0));
        assert_eq!(c.candidates(), ["對", "夕"]);
        let step = key(&mut c, Key::ch('9', 0));
        assert!(step.handled && step.commit.is_empty());
        assert_eq!(c.preedit(), "a");
        assert_eq!(c.candidates(), ["對", "夕"]);
        assert_eq!(key(&mut c, Key::ch('2', 0)).commit, "夕");
        assert!(c.is_empty() && c.candidates().is_empty());
    }

    #[test]
    fn scores_can_promote_a_candidate() {
        let mut c = composer();
        c.key(&Key::ch('a', 0), "今", |left, cand| {
            assert_eq!(left, "今");
            if cand == "夕" {
                -1.0
            } else {
                -3.0
            }
        });
        assert_eq!(c.candidates(), ["夕", "對"]);
        assert_eq!(key(&mut c, Key::new(KeyKind::Space)).commit, "夕");
    }

    #[test]
    fn batch_scores_all_candidates_in_one_call() {
        let mut c = composer();
        let calls = std::cell::Cell::new(0);
        let score_batch = |left: &str, cands: &[String]| {
            calls.set(calls.get() + 1);
            assert_eq!(left, "今");
            assert_eq!(cands, ["對", "夕"]);
            vec![-3.0, -1.0]
        };
        c.key_batch(&Key::ch('a', 0), "今", score_batch);
        assert_eq!(c.candidates(), ["夕", "對"]);
        c.key_batch(&Key::ch('b', 0), "今", score_batch);
        assert_eq!(c.candidates(), ["晶"]);
        assert_eq!(calls.get(), 1);
    }

    #[test]
    fn unknown_code_survives_space_but_not_escape() {
        let mut c = composer();
        key(&mut c, Key::ch('z', 0));
        assert!(c.candidates().is_empty());
        let step = key(&mut c, Key::new(KeyKind::Space));
        assert!(step.handled && step.commit.is_empty());
        assert_eq!(c.preedit(), "z");
        assert!(key(&mut c, Key::new(KeyKind::Esc)).handled);
        assert!(c.is_empty());
    }

    #[test]
    fn empty_composition_passes_through_non_roots() {
        let mut c = composer();
        for k in [
            Key::new(KeyKind::Space),
            Key::new(KeyKind::Enter),
            Key::new(KeyKind::Backspace),
            Key::new(KeyKind::Esc),
            Key::ch('1', 0),
            Key::ch('c', MOD_CONTROL),
        ] {
            let step = key(&mut c, k);
            assert!(!step.handled && step.commit.is_empty());
        }
        assert!(c.is_empty());
    }

    #[test]
    fn backspace_refreshes_and_enter_commits_raw_code() {
        let mut c = composer();
        key(&mut c, Key::ch('a', 0));
        key(&mut c, Key::ch('b', 0));
        assert!(key(&mut c, Key::new(KeyKind::Backspace)).handled);
        assert_eq!(c.preedit(), "a");
        assert_eq!(c.candidates(), ["對", "夕"]);
        assert_eq!(key(&mut c, Key::new(KeyKind::Enter)).commit, "a");
        assert!(c.is_empty() && c.candidates().is_empty());
    }

    #[test]
    fn accepts_symbol_roots_and_caps_code_at_five_characters() {
        let mut c = composer();
        for ch in [',', '.', '\'', '[', ']', 'a'] {
            assert!(key(&mut c, Key::ch(ch, 0)).handled);
        }
        assert_eq!(c.preedit(), ",.'[]");
    }

    fn english_key(c: &mut LiuComposer, k: Key) -> Output {
        let step = c.key_with_english(&k, "", |_, _| f64::NAN, true, |_| false);
        c.output(step.handled, step.commit)
    }

    #[test]
    fn liu_fifth_letter_starts_a_run_even_after_a_valid_code() {
        let table = Arc::new(LiuTable::parse(
            "%chardef begin\nrepo 報\nrepor 字\n%chardef end\n",
        ));
        for modifiers in [0, MOD_SHIFT] {
            let mut c = LiuComposer::new(table.clone());
            for ch in "rep".chars() {
                assert_eq!(english_key(&mut c, Key::ch(ch, 0)).english_run_utf16_len, 0);
            }
            let o = english_key(&mut c, Key::ch('o', 0));
            assert_eq!(o.candidates, ["報"]);
            assert_eq!(o.english_run_utf16_len, 0);
            let o = english_key(&mut c, Key::ch('r', modifiers));
            assert!(o.handled && o.candidates.is_empty());
            assert_eq!(o.english_run_utf16_len, 5);
            let o = english_key(&mut c, Key::ch('t', 0));
            let want = if modifiers == 0 { "report" } else { "repoRt" };
            assert_eq!(o.preedit, want);
            assert_eq!(o.english_run_utf16_len, 6);
            assert_eq!(english_key(&mut c, Key::new(KeyKind::Space)).commit, want);
        }
        let mut c = LiuComposer::new(table);
        for ch in "report".chars() {
            assert!(key(&mut c, Key::ch(ch, 0)).handled);
        }
        assert_eq!(c.preedit(), "repor");
        assert_eq!(key(&mut c, Key::new(KeyKind::Space)).commit, "字");
    }

    #[test]
    fn liu_symbol_roots_do_not_start_a_run_with_english_on() {
        let mut c = composer();
        for ch in ",.'[".chars() {
            assert!(english_key(&mut c, Key::ch(ch, 0)).handled);
        }
        let o = english_key(&mut c, Key::ch('a', 0));
        assert_eq!(o.preedit, ",.'[a");
        assert_eq!(o.english_run_utf16_len, 0);
        english_key(&mut c, Key::new(KeyKind::Backspace));
        english_key(&mut c, Key::ch(']', 0));
        let o = english_key(&mut c, Key::ch('a', 0));
        assert!(o.handled);
        assert_eq!(o.preedit, ",.'[]");
        assert_eq!(o.english_run_utf16_len, 0);
    }

    #[test]
    fn liu_english_run_caps_edits_and_clears() {
        let mut c = composer();
        english_key(&mut c, Key::ch('a', MOD_SHIFT));
        for k in [
            Key::ch('b', MOD_SHIFT),
            Key::keypad('2', 0),
            Key::ch('-', 0),
            Key::ch('-', MOD_SHIFT),
            Key::ch('_', 0),
            Key::ch('_', MOD_SHIFT),
            Key::ch('.', 0),
            Key::ch('\'', 0),
        ] {
            assert!(english_key(&mut c, k).handled);
        }
        let prefix = "AB2-___.'";
        for k in [Key::ch('x', MOD_CONTROL), Key::ch('É', 0), Key::ch('[', 0)] {
            assert_eq!(english_key(&mut c, k).preedit, prefix);
        }
        for _ in 0..32 {
            assert!(english_key(&mut c, Key::ch('x', 0)).handled);
        }
        let o = english_key(&mut c, Key::new(KeyKind::Backspace));
        assert_eq!(o.english_run_utf16_len, 31);
        let o = english_key(&mut c, Key::ch('0', 0));
        assert_eq!(o.english_run_utf16_len, 32);
        let o = english_key(&mut c, Key::new(KeyKind::Enter));
        assert!(o.handled && o.preedit.is_empty() && o.english_run_utf16_len == 0);
        assert_eq!(
            o.commit,
            format!("{prefix}{}0", "x".repeat(31 - prefix.len()))
        );

        for kind in [KeyKind::Backspace, KeyKind::Esc] {
            english_key(&mut c, Key::ch('a', MOD_SHIFT));
            let o = english_key(&mut c, Key::new(kind));
            assert!(o.handled && o.commit.is_empty() && o.preedit.is_empty());
            assert_eq!(o.english_run_utf16_len, 0);
            let o = english_key(&mut c, Key::ch('a', 0));
            assert_eq!(o.candidates, ["對", "夕"]);
            c.clear();
        }
    }

    #[test]
    fn liu_english_candidate_follows_reranking_and_is_not_duplicated() {
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\nok 好\nok 可\nai 愛\nai ai\n%chardef end\n",
        )));
        let enabled = |w: &str| matches!(w, "ok" | "ai");
        for ch in "ok".chars() {
            c.key_with_english(
                &Key::ch(ch, 0),
                "",
                |_, cand| match cand {
                    "好" => -3.0,
                    "可" => -1.0,
                    _ => panic!("appended word must not be reranked"),
                },
                true,
                enabled,
            );
        }
        assert_eq!(c.candidates(), ["可", "好", "ok"]);
        c.clear();
        for ch in "ai".chars() {
            c.key_with_english(&Key::ch(ch, 0), "", |_, _| f64::NAN, true, enabled);
        }
        assert_eq!(c.candidates(), ["愛", "ai"]);
    }

    #[test]
    fn modified_keys_are_ignored_during_composition() {
        let mut c = composer();
        key(&mut c, Key::ch('a', 0));
        for k in [
            Key::ch('c', MOD_CONTROL),
            Key::ch('b', MOD_SHIFT),
            Key::ch('2', MOD_OPTION),
            Key {
                modifiers: MOD_COMMAND,
                ..Key::new(KeyKind::Enter)
            },
        ] {
            let step = key(&mut c, k);
            assert!(step.handled && step.commit.is_empty());
            assert_eq!(c.preedit(), "a");
            assert_eq!(c.candidates(), ["對", "夕"]);
        }
    }
}

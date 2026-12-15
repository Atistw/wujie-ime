//! Composition and candidate selection for the Liu keyboard scheme.

use crate::engine::{Key, KeyKind, Output, MOD_COMMAND, MOD_CONTROL, MOD_OPTION};
use crate::liu::{rerank_scores, LiuTable};
use std::sync::Arc;

// ponytail: Start with a 1.0 log10 promotion threshold; tune it with real typing.
pub const LIU_DELTA: f64 = 1.0;
const MAX_CODE_LEN: usize = 5;

pub struct LiuComposer {
    table: Arc<LiuTable>,
    buf: String,
    cands: Vec<String>,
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
        }
    }

    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    pub fn clear(&mut self) {
        self.buf.clear();
        self.cands.clear();
    }

    pub fn key(&mut self, k: &Key, left: &str, score: impl Fn(&str, &str) -> f64) -> LiuStep {
        self.key_batch(k, left, |ctx, cands| cands.iter().map(|cand| score(ctx, cand)).collect())
    }

    pub fn key_batch(&mut self, k: &Key, left: &str, score_batch: impl Fn(&str, &[String]) -> Vec<f64>) -> LiuStep {
        let mut step = LiuStep {
            handled: !self.is_empty(),
            commit: String::new(),
        };
        if k.modifiers & (MOD_CONTROL | MOD_OPTION | MOD_COMMAND) != 0 {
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
                step.commit = self.pick(0).unwrap_or_default();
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
                step.commit = std::mem::take(&mut self.buf);
                self.cands.clear();
                false
            }
            _ => false,
        };
        if changed {
            let cands = self.table.candidates(&self.buf);
            self.cands = if cands.len() < 2 {
                cands.to_vec()
            } else {
                rerank_scores(cands, &score_batch(left, cands), LIU_DELTA)
            };
        }
        step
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
        Output {
            handled,
            commit,
            preedit: self.preedit().to_owned(),
            cursor_utf16: self.preedit().encode_utf16().count() as u32,
            candidates: self.candidates().to_vec(),
            selected: (!self.cands.is_empty()).then_some(0),
            columns: 0,
            first: 0,
            total: self.cands.len() as u32,
            vertical: 0,
            english_run_utf16_start: 0,
            english_run_utf16_len: 0,
            active_span_utf16_start: 0,
            active_span_utf16_len: 0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::MOD_SHIFT;

    fn composer() -> LiuComposer {
        LiuComposer::new(Arc::new(LiuTable::parse(
            "%chardef begin\na 對\na 夕\nab 晶\n%chardef end\n",
        )))
    }

    fn key(c: &mut LiuComposer, k: Key) -> LiuStep {
        c.key(&k, "", |_, _| f64::NAN)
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

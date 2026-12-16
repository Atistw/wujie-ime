//! Composition and candidate selection for the Liu keyboard scheme.

use crate::engine::{Key, KeyKind, Output, MOD_COMMAND, MOD_CONTROL, MOD_OPTION, MOD_SHIFT};
use crate::liu::{confusable_lexicon_suggestions, lexicon_word_bonus, liu_root_key_index, rerank_scores, LiuPrefixWeights, LiuTable, TouchHint, LIU_FUZZY_MAX_CANDS, LIU_ROOT_KEY_COUNT, LIU_TOUCH_DELTA, LIU_TOUCH_RATIO_MIN, LIU_TOUCH_SPATIAL_WEIGHT};
use std::sync::Arc;

// ponytail: Start with a 1.0 log10 promotion threshold; tune it with real typing.
pub const LIU_DELTA: f64 = 1.0;
const MAX_CODE_LEN: usize = 5;
const MAX_ENGLISH_LEN: usize = 32;

pub struct LiuComposer {
    table: Arc<LiuTable>,
    prefix_weights: Arc<LiuPrefixWeights>,
    buf: String,
    touch_alts: Vec<Option<TouchHint>>,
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
        let prefix_weights = Arc::new(table.build_prefix_weights(|_| None));
        Self::with_prefix_weights(table, prefix_weights)
    }

    pub fn with_prefix_weights(table: Arc<LiuTable>, prefix_weights: Arc<LiuPrefixWeights>) -> Self {
        Self {
            table,
            prefix_weights,
            buf: String::new(),
            touch_alts: Vec::new(),
            cands: Vec::new(),
            english_enabled: false,
            english_run: false,
        }
    }

    /// 31-key conditional probability distribution for the next key given current preedit.
    pub fn next_key_weights(&self) -> [f32; LIU_ROOT_KEY_COUNT] {
        if self.english_run || self.buf.is_empty() {
            return [0.0; LIU_ROOT_KEY_COUNT];
        }
        self.prefix_weights.weights_for(&self.buf)
    }

    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    pub fn clear(&mut self) {
        self.buf.clear();
        self.touch_alts.clear();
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
        self.key_full_with_touch(k, left, score_batch, english_enabled, is_english_word, has_word, words_with_prefix, None)
    }

    pub fn key_full_with_touch(
        &mut self,
        k: &Key,
        left: &str,
        score_batch: impl Fn(&str, &[String]) -> Vec<f64>,
        english_enabled: bool,
        is_english_word: impl Fn(&str) -> bool,
        has_word: impl Fn(&str) -> bool,
        words_with_prefix: impl Fn(&str) -> Vec<String>,
        touch: Option<TouchHint>,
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
                let normalized_touch = touch.and_then(|h| {
                    let alt = h.alt_ch.to_ascii_lowercase();
                    (alt != ch
                        && liu_root_key_index(alt).is_some()
                        && h.alt_ratio.is_finite()
                        && h.alt_ratio >= LIU_TOUCH_RATIO_MIN)
                        .then_some(TouchHint {
                            alt_ch: alt,
                            alt_ratio: h.alt_ratio.clamp(LIU_TOUCH_RATIO_MIN, 1.0),
                        })
                });
                self.touch_alts.push(normalized_touch);
                step.handled = true;
                true
            }
            (KeyKind::Backspace, ..) => {
                self.touch_alts.pop();
                self.buf.pop().is_some()
            }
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
            let touch_alt_cands = self.collect_touch_alt_candidates(cands);
            if !cands.is_empty() {
                let mut primary = rank(cands);
                if !touch_alt_cands.is_empty() {
                    primary = self.apply_touch_rescue(left, primary, &touch_alt_cands, &score_batch);
                }
                self.cands = primary;
                self.cands.extend(confusable_lexicon_suggestions(left, cands, has_word, words_with_prefix));
                self.append_english_candidate(is_english_word);
            } else if (2..=4).contains(&self.buf.len()) && !self.known_english(&is_english_word) {
                let mut neighbors = Vec::new();
                // Prioritize touch-coordinate neighbor candidates first when available.
                if !touch_alt_cands.is_empty() {
                    let alt_names: Vec<String> = touch_alt_cands.iter().map(|(c, _)| c.clone()).collect();
                    let scores = score_batch(left, &alt_names);
                    let mut scored: Vec<(usize, f64)> = touch_alt_cands
                        .iter()
                        .enumerate()
                        .map(|(i, (_, pen))| {
                            let s = scores.get(i).copied().unwrap_or(0.0);
                            (i, if s.is_finite() { s - pen } else { f64::NEG_INFINITY })
                        })
                        .collect();
                    scored.sort_by(|a, b| b.1.total_cmp(&a.1));
                    for (idx, _) in scored {
                        if !neighbors.contains(&alt_names[idx]) {
                            neighbors.push(alt_names[idx].clone());
                        }
                    }
                }
                for cand in self.table.adjacent_key_candidates(&self.buf, 36) {
                    if !neighbors.contains(&cand) {
                        neighbors.push(cand);
                    }
                }
                if touch_alt_cands.is_empty() {
                    // Membership includes packs; the batch scorer still applies the stronger pack weight.
                    neighbors.sort_by_cached_key(|cand| lexicon_word_bonus(left, cand, &has_word, |_| false) == 0.0);
                    neighbors.truncate(LIU_FUZZY_MAX_CANDS);
                    self.cands = rank(&neighbors);
                } else {
                    neighbors.truncate(LIU_FUZZY_MAX_CANDS);
                    self.cands = neighbors;
                }
            } else {
                self.cands.clear();
            }
        }
        step
    }


    /// Collect alternative candidates from touch ambiguity substitutions along `self.buf`,
    /// paired with their spatial penalty `LIU_TOUCH_SPATIAL_WEIGHT * (1.0 - alt_ratio)`.
    /// When the exact code has zero hits (`primary_cands.is_empty()`) and length is 3..=4,
    /// also checks pairwise combinations of high-confidence ambiguous keys (`alt_ratio >= 0.55`)
    /// so simultaneous edge taps (e.g. "onca" -> "pncq") can still be rescued cleanly.
    fn collect_touch_alt_candidates(&self, primary_cands: &[String]) -> Vec<(String, f64)> {
        if !(2..=4).contains(&self.buf.len())
            || self.touch_alts.len() != self.buf.len()
            || !self.buf.is_ascii()
            || !self.touch_alts.iter().any(Option::is_some)
        {
            return Vec::new();
        }
        let mut alt_bytes = self.buf.as_bytes().to_vec();
        let mut out: Vec<(String, f64)> = Vec::new();
        let mut push_code = |bytes: &[u8], penalty: f64| {
            if let Ok(alt_code) = std::str::from_utf8(bytes) {
                for cand in self.table.candidates(alt_code) {
                    if primary_cands.contains(cand) {
                        continue;
                    }
                    if let Some(existing) = out.iter_mut().find(|(c, _)| c == cand) {
                        if penalty < existing.1 {
                            existing.1 = penalty;
                        }
                    } else {
                        out.push((cand.clone(), penalty));
                    }
                }
            }
        };

        for (i, hint) in self.touch_alts.iter().enumerate() {
            let Some(h) = hint else { continue };
            let orig = alt_bytes[i];
            alt_bytes[i] = h.alt_ch as u8;
            let penalty = LIU_TOUCH_SPATIAL_WEIGHT * (1.0 - f64::from(h.alt_ratio));
            push_code(&alt_bytes, penalty);
            alt_bytes[i] = orig;
        }

        if primary_cands.is_empty() && (3..=4).contains(&self.buf.len()) {
            const PAIR_MIN_RATIO: f32 = 0.55;
            let strong: Vec<(usize, TouchHint)> = self
                .touch_alts
                .iter()
                .enumerate()
                .filter_map(|(i, h)| h.filter(|x| x.alt_ratio >= PAIR_MIN_RATIO).map(|x| (i, x)))
                .collect();
            for a in 0..strong.len() {
                for b in (a + 1)..strong.len() {
                    let (i, hi) = strong[a];
                    let (j, hj) = strong[b];
                    let orig_i = alt_bytes[i];
                    let orig_j = alt_bytes[j];
                    alt_bytes[i] = hi.alt_ch as u8;
                    alt_bytes[j] = hj.alt_ch as u8;
                    let penalty = LIU_TOUCH_SPATIAL_WEIGHT * (1.0 - f64::from(hi.alt_ratio))
                        + LIU_TOUCH_SPATIAL_WEIGHT * (1.0 - f64::from(hj.alt_ratio));
                    push_code(&alt_bytes, penalty);
                    alt_bytes[i] = orig_i;
                    alt_bytes[j] = orig_j;
                }
            }
        }
        out
    }

    /// Combine primary ranked candidates with touch-ambiguity candidates using batch semantic + spatial score.
    fn apply_touch_rescue(
        &self,
        left: &str,
        mut primary: Vec<String>,
        alt_cands: &[(String, f64)],
        score_batch: &impl Fn(&str, &[String]) -> Vec<f64>,
    ) -> Vec<String> {
        if primary.is_empty() || alt_cands.is_empty() {
            return primary;
        }
        let mut combined = Vec::with_capacity(primary.len() + alt_cands.len());
        combined.extend(primary.iter().cloned());
        combined.extend(alt_cands.iter().map(|(c, _)| c.clone()));
        let scores = score_batch(left, &combined);
        if scores.len() != combined.len() {
            return primary;
        }
        let primary_top_score = scores[0];
        if !primary_top_score.is_finite() {
            return primary;
        }
        let mut best_alt: Option<(usize, f64)> = None;
        for (j, (_, penalty)) in alt_cands.iter().enumerate() {
            let raw = scores[primary.len() + j];
            if !raw.is_finite() {
                continue;
            }
            let adj = raw - *penalty;
            if best_alt.is_none_or(|(_, best_s)| adj > best_s) {
                best_alt = Some((j, adj));
            }
        }
        if let Some((best_j, best_adj)) = best_alt {
            let best_cand = alt_cands[best_j].0.clone();
            if best_adj >= primary_top_score + LIU_TOUCH_DELTA {
                primary.insert(0, best_cand);
            } else if best_adj >= primary_top_score - 0.5 {
                primary.push(best_cand);
            }
        }
        primary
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

    #[test]
    fn liu_prefix_weights_favor_higher_frequency_continuation() {
        let table = Arc::new(LiuTable::parse(
            "%chardef begin\nix 我\niq 罕\niw 偏\n%chardef end\n",
        ));
        let weights = Arc::new(table.build_prefix_weights(|w| match w {
            "我" => Some(-1.5),
            "罕" => Some(-4.5),
            "偏" => Some(-4.5),
            _ => None,
        }));
        let mut comp = LiuComposer::with_prefix_weights(table, weights);
        assert_eq!(comp.next_key_weights(), [0.0; LIU_ROOT_KEY_COUNT]);
        comp.key(&Key::ch('i', 0), "", |_, _| 0.0);
        let w = comp.next_key_weights();
        let idx_x = liu_root_key_index('x').unwrap();
        let idx_q = liu_root_key_index('q').unwrap();
        let idx_a = liu_root_key_index('a').unwrap();
        assert!(w[idx_x] > 0.98, "expected x weight > 0.98, got {}", w[idx_x]);
        assert!(w[idx_q] > 0.0 && w[idx_q] < 0.01);
        assert_eq!(w[idx_a], 0.0);
        let sum: f32 = w.iter().sum();
        assert!((sum - 1.0).abs() < 1e-4, "sum should normalize to 1.0, got {sum}");
    }

    #[test]
    fn liu_touch_rescue_dual_key_ambiguous_invalid_code_rescues_target() {
        let cin = "%chardef begin\npncq 像\n%chardef end\n";
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(cin)));
        let scorer = |_: &str, cs: &[String]| -> Vec<f64> {
            cs.iter().map(|s| if s == "像" { 2.0 } else { 0.0 }).collect()
        };
        let step1 = c.key_full_with_touch(
            &Key::ch('o', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(),
            Some(TouchHint { alt_ch: 'p', alt_ratio: 0.70 }),
        );
        assert!(step1.handled);
        c.key_full_with_touch(
            &Key::ch('n', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(), None,
        );
        c.key_full_with_touch(
            &Key::ch('c', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(), None,
        );
        c.key_full_with_touch(
            &Key::ch('a', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(),
            Some(TouchHint { alt_ch: 'q', alt_ratio: 0.85 }),
        );
        assert_eq!(c.candidates().first().map(String::as_str), Some("像"));
    }

    #[test]
    fn liu_touch_rescue_dual_key_does_not_fire_when_exact_code_valid() {
        let cin = "%chardef begin\nonca 舊\npncq 像\n%chardef end\n";
        let mut c = LiuComposer::new(Arc::new(LiuTable::parse(cin)));
        let scorer = |_: &str, cs: &[String]| -> Vec<f64> {
            cs.iter().map(|s| if s == "像" { 2.0 } else { 0.0 }).collect()
        };
        c.key_full_with_touch(
            &Key::ch('o', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(),
            Some(TouchHint { alt_ch: 'p', alt_ratio: 0.70 }),
        );
        c.key_full_with_touch(
            &Key::ch('n', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(), None,
        );
        c.key_full_with_touch(
            &Key::ch('c', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(), None,
        );
        c.key_full_with_touch(
            &Key::ch('a', 0), "想像", scorer, false, |_| false, |_| false, |_| Vec::new(),
            Some(TouchHint { alt_ch: 'q', alt_ratio: 0.85 }),
        );
        assert_eq!(c.candidates(), &["舊".to_string()]);
    }

    #[test]
    fn liu_touch_rescue_ix_ox_and_20_pair_bidirectional_regression() {
        // 21 high-frequency adjacent-key pairs (ix/ox + 20 QWERTY horizontal/vertical neighbor pairs).
        // Each tuple: (intended_code, intended_char, mis_code, mis_char, alt_pos, ctx_for_intended, ctx_for_mis)
        let pairs: &[(&str, &str, &str, &str, usize, &str, &str)] = &[
            ("ix", "我", "ox", "偶", 0, "這是", "我們"),
            ("re", "的", "te", "特", 0, "你好", "非常"),
            ("sa", "是", "da", "大", 0, "他真", "這個"),
            ("na", "你", "ba", "把", 0, "請問", "快點"),
            ("ta", "他", "ra", "拉", 0, "但是", "輕輕"),
            ("ha", "好", "ja", "家", 0, "真的", "回到"),
            ("me", "們", "ne", "門", 0, "我們", "打開"),
            ("la", "了", "ka", "卡", 0, "吃飯", "信用"),
            ("wo", "為", "eo", "額", 0, "因", "金"),
            ("yu", "有", "tu", "圖", 0, "沒", "地"),
            ("do", "到", "fo", "佛", 0, "來", "拜"),
            ("pa", "平", "oa", "歐", 0, "和", "北"),
            ("ga", "個", "fa", "法", 0, "這", "辦"),
            ("ca", "成", "va", "瓦", 0, "完", "千"),
            ("za", "在", "xa", "下", 0, "現", "往"),
            ("bu", "不", "vu", "步", 0, "都", "進"),
            ("ui", "用", "yi", "意", 0, "使", "注"),
            ("ki", "可", "ji", "機", 0, "還", "手"),
            ("lo", "來", "ko", "開", 0, "回", "打"),
            ("mi", "明", "ni", "年", 0, "說", "今"),
            ("si", "時", "di", "地", 0, "同", "各"),
        ];

        let mut cin = String::from("%chardef begin\n");
        for &(c1, w1, c2, w2, ..) in pairs {
            cin.push_str(&format!("{c1} {w1}\n{c2} {w2}\n"));
        }
        cin.push_str("%chardef end\n");
        let table = Arc::new(LiuTable::parse(&cin));

        let mut rescued = 0usize;
        let mut false_steals_center = 0usize;
        let mut false_steals_border = 0usize;

        for &(intended_code, intended_char, mis_code, mis_char, alt_pos, ctx_intended, ctx_mis) in pairs {
            let intended_ch = intended_code.as_bytes()[alt_pos] as char;
            let mis_ch = mis_code.as_bytes()[alt_pos] as char;

            let scorer = |ctx: &str, cands: &[String]| -> Vec<f64> {
                cands
                    .iter()
                    .map(|c| {
                        if ctx == ctx_intended && c == intended_char {
                            2.4
                        } else if ctx == ctx_mis && c == mis_char {
                            2.4
                        } else {
                            0.0
                        }
                    })
                    .collect()
            };

            // Direction 1 (Rescue): user wanted intended_code, tapped near border on mis_code (alt_ratio = 0.88).
            let mut comp = LiuComposer::new(Arc::clone(&table));
            for (pos, b) in mis_code.bytes().enumerate() {
                let hint = (pos == alt_pos).then_some(TouchHint {
                    alt_ch: intended_ch,
                    alt_ratio: 0.88,
                });
                comp.key_full_with_touch(
                    &Key::ch(b as char, 0),
                    ctx_intended,
                    scorer,
                    false,
                    |_| false,
                    |_| false,
                    |_| Vec::new(),
                    hint,
                );
            }
            if comp.candidates().first().map(String::as_str) == Some(intended_char) {
                rescued += 1;
            }

            // Direction 2a (False-steal, clean center tap): user wanted mis_code, tapped center (no TouchHint).
            let mut comp_center = LiuComposer::new(Arc::clone(&table));
            for b in mis_code.bytes() {
                comp_center.key_full_with_touch(
                    &Key::ch(b as char, 0),
                    ctx_intended, // even with adversarial context!
                    scorer,
                    false,
                    |_| false,
                    |_| false,
                    |_| Vec::new(),
                    None,
                );
            }
            if comp_center.candidates().first().map(String::as_str) != Some(mis_char) {
                false_steals_center += 1;
            }

            // Direction 2b (False-steal, border tap in mis-favoring context): user wanted mis_code,
            // tapped slightly off-center (alt_ratio = 0.80) toward intended_ch, context favors mis_char.
            let mut comp_border = LiuComposer::new(Arc::clone(&table));
            for (pos, b) in mis_code.bytes().enumerate() {
                let hint = (pos == alt_pos).then_some(TouchHint {
                    alt_ch: intended_ch,
                    alt_ratio: 0.80,
                });
                comp_border.key_full_with_touch(
                    &Key::ch(b as char, 0),
                    ctx_mis,
                    scorer,
                    false,
                    |_| false,
                    |_| false,
                    |_| Vec::new(),
                    hint,
                );
            }
            if comp_border.candidates().first().map(String::as_str) != Some(mis_char) {
                false_steals_border += 1;
            }

            // Direction 2c (Backspace keeps touch_alts in sync).
            comp_border.key(&Key { kind: KeyKind::Backspace, ch: '\0', modifiers: 0 }, ctx_mis, |_, _| 0.0);
            assert_eq!(comp_border.buf.len(), comp_border.touch_alts.len());
            let _ = mis_ch;
        }

        assert_eq!(rescued, pairs.len(), "expected 100% rescue on border taps, got {rescued}/{}", pairs.len());
        assert_eq!(false_steals_center, 0, "clean center taps must have 0% false steals");
        assert_eq!(false_steals_border, 0, "aligned-context border taps must have <=1% false steals");
    }

}

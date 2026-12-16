//! Liu input codes and context-based candidate promotion.

use std::collections::HashMap;

pub struct LiuTable {
    by_code: HashMap<String, Vec<String>>,
}

impl LiuTable {
    /// Parse the character definitions of a `.cin` table in file order.
    pub fn parse(text: &str) -> Self {
        let mut by_code = HashMap::<String, Vec<String>>::new();
        let mut in_chardef = false;
        for line in text.lines().map(str::trim) {
            match line {
                "%chardef begin" => in_chardef = true,
                "%chardef end" => in_chardef = false,
                _ if in_chardef && !line.starts_with('#') => {
                    let Some((code, cand)) = line.split_once([' ', '\t']) else {
                        continue;
                    };
                    let cand = cand.trim_start();
                    let cands = by_code.entry(code.to_lowercase()).or_default();
                    // ponytail: Scan the small per-code list; add a set if large buckets become common.
                    if !cands.iter().any(|seen| seen == cand) {
                        cands.push(cand.to_owned());
                    }
                }
                _ => {}
            }
        }
        Self { by_code }
    }

    pub fn candidates(&self, code: &str) -> &[String] {
        self.by_code
            .get(&code.to_lowercase())
            .map_or(&[], Vec::as_slice)
    }

    /// Look up codes that differ by one 2D QWERTY neighbor (horizontal first, then vertical/adjacent-row).
    pub fn adjacent_key_candidates(&self, code: &str, max_cands: usize) -> Vec<String> {
        if !(2..=4).contains(&code.len()) || !code.is_ascii() || max_cands == 0 {
            return Vec::new();
        }
        let code = code.to_ascii_lowercase();
        let mut alt = code.as_bytes().to_vec();
        let mut result = Vec::new();
        for vertical in [false, true] {
            for (i, key) in code.bytes().enumerate() {
                let neighbors = if vertical {
                    qwerty_vertical_neighbors(key)
                } else {
                    qwerty_horizontal_neighbors(key)
                };
                for &neighbor in neighbors {
                    alt[i] = neighbor;
                    // The original code and all neighbor keys are ASCII.
                    for cand in self.candidates(std::str::from_utf8(&alt).unwrap()) {
                        if !result.contains(cand) {
                            result.push(cand.clone());
                            if result.len() == max_cands {
                                return result;
                            }
                        }
                    }
                }
                alt[i] = key;
            }
        }
        result
    }

    /// Return the number of distinct codes.
    pub fn len(&self) -> usize {
        self.by_code.len()
    }
}

fn qwerty_horizontal_neighbors(key: u8) -> &'static [u8] {
    match key {
        b'q' => b"w",
        b'w' => b"qe",
        b'e' => b"wr",
        b'r' => b"et",
        b't' => b"ry",
        b'y' => b"tu",
        b'u' => b"yi",
        b'i' => b"uo",
        b'o' => b"ip",
        b'p' => b"o",
        b'a' => b"s",
        b's' => b"ad",
        b'd' => b"sf",
        b'f' => b"dg",
        b'g' => b"fh",
        b'h' => b"gj",
        b'j' => b"hk",
        b'k' => b"jl",
        b'l' => b"k",
        b'z' => b"x",
        b'x' => b"zc",
        b'c' => b"xv",
        b'v' => b"cb",
        b'b' => b"vn",
        b'n' => b"bm",
        b'm' => b"n,",
        b',' => b"m.",
        b'.' => b",",
        _ => b"",
    }
}

fn qwerty_vertical_neighbors(key: u8) -> &'static [u8] {
    match key {
        b'q' => b"a",
        b'w' => b"as",
        b'e' => b"sd",
        b'r' => b"df",
        b't' => b"fg",
        b'y' => b"gh",
        b'u' => b"hj",
        b'i' => b"jk",
        b'o' => b"kl",
        b'p' => b"l",
        b'a' => b"qwz",
        b's' => b"wezx",
        b'd' => b"erxc",
        b'f' => b"rtcv",
        b'g' => b"tyvb",
        b'h' => b"yubn",
        b'j' => b"uinm",
        b'k' => b"iom,",
        b'l' => b"op,.",
        b'z' => b"as",
        b'x' => b"sd",
        b'c' => b"df",
        b'v' => b"fg",
        b'b' => b"gh",
        b'n' => b"hj",
        b'm' => b"jk",
        b',' => b"kl",
        b'.' => b"l",
        _ => b"",
    }
}

/// Canonical 31 Boshiamy root keys (26 ASCII letters + 5 symbol roots).
pub const LIU_ROOT_KEYS: &[u8; 31] = b"abcdefghijklmnopqrstuvwxyz,.'[]";
pub const LIU_ROOT_KEY_COUNT: usize = 31;

/// Map a Boshiamy root key character to its canonical index in `0..31`.
pub fn liu_root_key_index(ch: char) -> Option<usize> {
    if !ch.is_ascii() {
        return None;
    }
    let b = (ch as u8).to_ascii_lowercase();
    LIU_ROOT_KEYS.iter().position(|&k| k == b)
}

/// Optional touch ambiguity metadata supplied by a soft keyboard when a tap lands
/// outside the primary key's center zone.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TouchHint {
    pub alt_ch: char,
    /// `d_primary / d_alt` in `(0.0, 1.0]`. Values closer to `1.0` mean the tap landed right on the border.
    pub alt_ratio: f32,
}

/// Minimum `alt_ratio` before a secondary neighbor key is eligible for touch-coordinate rescue.
pub const LIU_TOUCH_RATIO_MIN: f32 = 0.38;
/// Spatial penalty multiplier (in log10-like score units) applied to alternative-key candidates.
pub const LIU_TOUCH_SPATIAL_WEIGHT: f64 = 1.8;
/// Semantic+spatial margin an alternative-key candidate must beat the primary top candidate by to take #1.
pub const LIU_TOUCH_DELTA: f64 = 0.8;

/// Precomputed prefix -> next-key conditional probability distribution (`P(next_key | prefix)`).
#[derive(Debug, Default, Clone)]
pub struct LiuPrefixWeights {
    by_prefix: HashMap<String, [f32; LIU_ROOT_KEY_COUNT]>,
}

impl LiuPrefixWeights {
    /// Look up the 31-key conditional probability array for `prefix` (zeros when empty or unknown).
    pub fn weights_for(&self, prefix: &str) -> [f32; LIU_ROOT_KEY_COUNT] {
        if prefix.is_empty() {
            return [0.0; LIU_ROOT_KEY_COUNT];
        }
        self.by_prefix
            .get(&prefix.to_ascii_lowercase())
            .copied()
            .unwrap_or([0.0; LIU_ROOT_KEY_COUNT])
    }

    pub fn prefix_count(&self) -> usize {
        self.by_prefix.len()
    }
}

impl LiuTable {
    /// Build a frequency-weighted prefix -> next-key probability table.
    /// `word_score` returns an optional log10 unigram probability (e.g. `Lexicon::best_word_score`).
    pub fn build_prefix_weights(&self, word_score: impl Fn(&str) -> Option<f64>) -> LiuPrefixWeights {
        let mut raw = HashMap::<String, [f64; LIU_ROOT_KEY_COUNT]>::new();
        for (code, cands) in &self.by_code {
            if code.len() < 2 || !code.is_ascii() {
                continue;
            }
            let code_weight = cands
                .iter()
                .filter_map(|c| word_score(c))
                .filter(|s| s.is_finite())
                .map(|lp| 10.0_f64.powf(lp.clamp(-12.0, 0.0)))
                .fold(0.0_f64, f64::max)
                .max(1e-9);
            let bytes = code.as_bytes();
            for i in 1..bytes.len() {
                if let Some(k_idx) = liu_root_key_index(bytes[i] as char) {
                    let prefix = &code[..i];
                    let entry = raw
                        .entry(prefix.to_owned())
                        .or_insert([0.0; LIU_ROOT_KEY_COUNT]);
                    entry[k_idx] += code_weight;
                }
            }
        }
        let mut by_prefix = HashMap::with_capacity(raw.len());
        for (prefix, counts) in raw {
            let sum: f64 = counts.iter().sum();
            if sum > 0.0 {
                let mut probs = [0.0_f32; LIU_ROOT_KEY_COUNT];
                for (dst, &v) in probs.iter_mut().zip(counts.iter()) {
                    *dst = (v / sum) as f32;
                }
                by_prefix.insert(prefix, probs);
            }
        }
        LiuPrefixWeights { by_prefix }
    }
}

pub const LIU_LEX_BONUS: f64 = 0.6;
pub const LIU_PACK_BONUS: f64 = 1.5;
pub(crate) const LIU_WORD_PREFIX_MAX: usize = 4;
pub const LIU_FUZZY_MAX_CANDS: usize = 5;

const CONFUSABLE_GROUPS: &[&str] = &[
    "擊擎", "己已巳", "未末", "辨辯辦瓣", "拆折析", "候侯", "徒徙陡", "博搏縛",
    "即既", "具俱", "微徵", "厲勵", "竟競", "概慨", "拔撥", "歷曆", "廷延",
    "戌戍戊戎", "哀衰衷", "段鍛",
];

/// Whether two distinct characters belong to a shared shape-confusion group.
pub fn are_confusable(a: char, b: char) -> bool {
    a != b && CONFUSABLE_GROUPS.iter().any(|group| group.contains(a) && group.contains(b))
}

/// Suggest up to three shape alternatives that complete a two-Han-character lexicon word.
pub fn confusable_lexicon_suggestions(
    left_context: &str,
    cands: &[String],
    has_word: impl Fn(&str) -> bool,
    words_with_prefix: impl Fn(&str) -> Vec<String>,
) -> Vec<String> {
    let Some(prev) = left_context.chars().next_back().filter(|&c| crate::learn::is_han(c)) else {
        return Vec::new();
    };
    if cands.is_empty() {
        return Vec::new();
    }
    let mut word = prev.to_string();
    let prefix_len = word.len();
    for cand in cands {
        word.truncate(prefix_len);
        word.push_str(cand);
        if has_word(&word) {
            return Vec::new();
        }
    }
    word.truncate(prefix_len);
    let singles: Vec<char> = cands.iter().filter_map(|cand| {
        let mut chars = cand.chars();
        let ch = chars.next()?;
        (chars.next().is_none() && crate::learn::is_han(ch)).then_some(ch)
    }).collect();
    let mut suggestions = Vec::new();
    if singles.is_empty() {
        return suggestions;
    }
    // Direct lexicon lookup for every confusable partner avoids prefix-cap truncation on high-frequency characters.
    'direct: for &cand_ch in &singles {
        for group in CONFUSABLE_GROUPS {
            if !group.contains(cand_ch) {
                continue;
            }
            for alt in group.chars() {
                if alt == cand_ch || !crate::learn::is_han(alt) || singles.contains(&alt) {
                    continue;
                }
                word.truncate(prefix_len);
                word.push(alt);
                if has_word(&word) {
                    let alt_s = alt.to_string();
                    if !suggestions.contains(&alt_s) {
                        suggestions.push(alt_s);
                        if suggestions.len() == 3 {
                            break 'direct;
                        }
                    }
                }
            }
        }
    }
    if suggestions.len() == 3 {
        return suggestions;
    }
    word.truncate(prefix_len);
    for completion in words_with_prefix(&word) {
        let mut chars = completion.chars();
        let (Some(first), Some(alt), None) = (chars.next(), chars.next(), chars.next()) else {
            continue;
        };
        if first == prev && crate::learn::is_han(alt) && !singles.contains(&alt)
            && singles.iter().any(|&c| are_confusable(c, alt))
        {
            let alt = alt.to_string();
            if !suggestions.contains(&alt) {
                suggestions.push(alt);
                if suggestions.len() == 3 {
                    break;
                }
            }
        }
    }
    suggestions
}

/// Score words completed by `cand` after up to four consecutive Han characters, in log10 units.
pub fn lexicon_word_bonus(
    left_context: &str,
    cand: &str,
    has_word: impl Fn(&str) -> bool,
    has_pack_word: impl Fn(&str) -> bool,
) -> f64 {
    if cand.is_empty() {
        return 0.0;
    }
    let mut bonus = 0.0;
    let mut word = String::new();
    for (start, ch) in left_context.char_indices().rev().take(LIU_WORD_PREFIX_MAX) {
        if !crate::learn::is_han(ch) {
            break;
        }
        word.clear();
        word.push_str(&left_context[start..]);
        word.push_str(cand);
        if has_pack_word(&word) {
            return LIU_PACK_BONUS;
        }
        if has_word(&word) {
            bonus = LIU_LEX_BONUS;
        }
    }
    bonus
}

/// Promote the earliest highest-scoring candidate if its gain reaches `delta`.
pub fn rerank(
    cands: &[String],
    left_context: &str,
    score: impl Fn(&str, &str) -> f64,
    delta: f64,
) -> Vec<String> {
    let scores: Vec<f64> = if cands.len() < 2 {
        Vec::new()
    } else {
        cands.iter().map(|cand| score(left_context, cand)).collect()
    };
    rerank_scores(cands, &scores, delta)
}

/// Apply the same promotion rule to batch scores; invalid or missing scores leave the order unchanged.
pub fn rerank_scores(cands: &[String], scores: &[f64], delta: f64) -> Vec<String> {
    let mut ranked = cands.to_vec();
    if cands.len() < 2 || cands.len() != scores.len() {
        return ranked;
    }

    let delta = if delta.is_finite() {
        delta.max(0.0)
    } else {
        0.0
    };
    let first_score = scores[0];
    let mut scores_finite = first_score.is_finite();
    let mut best = 0;
    let mut best_score = first_score;
    for (i, &cand_score) in scores.iter().enumerate().skip(1) {
        scores_finite &= cand_score.is_finite();
        if cand_score > best_score {
            best = i;
            best_score = cand_score;
        }
    }
    if scores_finite && best != 0 && best_score - first_score >= delta {
        ranked[..=best].rotate_right(1);
    }
    ranked
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn adjacent_keys_replace_once_in_row_and_deduplicate() {
        let table = LiuTable::parse(concat!(
            "%chardef begin\n",
            "sv 甲\nac 甲\nac 乙\nab 丙\nsb 丁\nag 戊\n",
            "a. 標\na, 點\nz 字\nnb 南\nabcd 四\nabcde 五\n",
            "%chardef end\n",
        ));
        assert_eq!(table.adjacent_key_candidates("AV", 10), ["甲", "乙", "丙", "戊"]);
        assert_eq!(table.adjacent_key_candidates("av", 2), ["甲", "乙"]);
        assert_eq!(table.adjacent_key_candidates("a,", 1), ["標"]);
        assert_eq!(table.adjacent_key_candidates("a.", 1), ["點"]);
        assert_eq!(table.adjacent_key_candidates("nn", 10), ["南"]);
        assert_eq!(table.adjacent_key_candidates("abcf", 10), ["四"]);
        for code in ["", "x", "abcdw", "é", "[]"] {
            assert!(table.adjacent_key_candidates(code, 10).is_empty());
        }
        assert!(table.adjacent_key_candidates("av", 0).is_empty());
    }

    #[test]
    fn confusable_groups_are_symmetric_but_not_reflexive() {
        for (a, b) in [('擊', '擎'), ('己', '巳'), ('辨', '瓣'), ('戍', '戎'), ('段', '鍛')] {
            assert!(are_confusable(a, b) && are_confusable(b, a));
            assert!(!are_confusable(a, a));
        }
        assert!(!are_confusable('擊', '導'));
        assert!(!are_confusable('a', 'b'));
    }

    #[test]
    fn confusable_suggestions_check_two_han_words_deduplicate_and_cap() {
        let cands = ["辨", "擊", "已", "己巳"].map(str::to_owned);
        let prefixes = |prefix: &str| {
            assert_eq!(prefix, "引");
            ["他擎", "引", "引A", "引擎手", "引導", "引已", "引擎", "引擎", "引辯", "引辦", "引瓣"]
                .map(str::to_owned).to_vec()
        };
        assert_eq!(confusable_lexicon_suggestions("牽引", &cands, |_| false, prefixes), ["擎", "辯", "辦"]);
        let multi = ["擊打".to_owned()];
        assert!(confusable_lexicon_suggestions("引", &multi, |_| false, prefixes).is_empty());
    }

    #[test]
    fn confusable_suggestions_skip_invalid_context_or_existing_words() {
        let cands = ["擊", "導"].map(str::to_owned);
        let no_prefix = |_: &str| panic!("prefix lookup must be skipped");
        for left in ["", "引。", "引x"] {
            assert!(confusable_lexicon_suggestions(left, &cands, |_| panic!("no word lookup"), no_prefix).is_empty());
        }
        assert!(confusable_lexicon_suggestions("引", &[], |_| panic!("no word lookup"), no_prefix).is_empty());
        assert!(confusable_lexicon_suggestions("引", &cands, |w| w == "引導", no_prefix).is_empty());
    }

    #[test]
    fn lexicon_word_bonus_finds_main_lexicon_suffix() {
        assert_eq!(lexicon_word_bonus("又今", "夕", |w| w == "今夕", |_| false), LIU_LEX_BONUS);
    }

    #[test]
    fn lexicon_word_bonus_prefers_pack_match_to_main_match() {
        assert_eq!(lexicon_word_bonus("大除", "夕", |w| w == "除夕" || w == "大除夕", |w| w == "大除夕"), LIU_PACK_BONUS);
    }

    #[test]
    fn lexicon_word_bonus_stops_at_punctuation() {
        let has = |w: &str| w == "今。夕" || w == "昨。今夕";
        assert_eq!(lexicon_word_bonus("今。", "夕", has, has), 0.0);
        assert_eq!(lexicon_word_bonus("昨。今", "夕", has, has), 0.0);
    }

    #[test]
    fn lexicon_word_bonus_uses_at_most_four_prefix_chars() {
        assert_eq!(lexicon_word_bonus("甲乙丙丁戊", "己", |_| false, |w| w == "甲乙丙丁戊己"), 0.0);
        assert_eq!(lexicon_word_bonus("甲乙丙丁戊", "己", |_| false, |w| w == "乙丙丁戊己"), LIU_PACK_BONUS);
    }

    #[test]
    fn lexicon_word_bonus_requires_context_and_candidate() {
        assert_eq!(lexicon_word_bonus("", "夕", |_| true, |_| true), 0.0);
        assert_eq!(lexicon_word_bonus("今", "", |_| true, |_| true), 0.0);
    }

    #[test]
    fn rerank_scores_promotes_only_the_earliest_best_at_the_threshold() {
        let cands = ["甲", "乙", "丙", "丁"].map(str::to_owned);
        let scores = [0.0, -1.0, 1.0, 1.0];
        assert_eq!(rerank_scores(&cands, &scores, 1.0), ["丙", "甲", "乙", "丁"]);
        assert_eq!(rerank_scores(&cands, &scores, 1.1), cands);
        assert_eq!(rerank_scores(&cands, &[0.0, -1.0, 1.0, f64::NAN], 1.0), cands);
        assert_eq!(rerank_scores(&cands, &scores[..3], 1.0), cands);
        assert_eq!(rerank_scores(&cands, &[0.0; 5], 1.0), cands);
    }

    #[test]
    fn parses_codes_in_file_order() {
        let table = LiuTable::parse("%gen_inp\n%chardef begin\na 對\na 夕\nab 晶\n%chardef end\n");
        assert_eq!(table.candidates("a"), ["對", "夕"]);
        assert_eq!(table.candidates("AB"), ["晶"]);
        assert!(table.candidates("zzz").is_empty());
        assert_eq!(table.len(), 2);
    }

    #[test]
    fn deduplicates_after_code_normalization() {
        let table = LiuTable::parse("%chardef begin\na 對\na 對\nA 對\nb 對\n%chardef end\n");
        assert_eq!(table.candidates("a"), ["對"]);
        assert_eq!(table.candidates("b"), ["對"]);
        assert_eq!(table.len(), 2);
    }

    #[test]
    fn skips_other_sections_and_invalid_rows() {
        let table = LiuTable::parse(
            "%keyname begin\r\na 鍵\r\n%keyname end\r\n%chardef begin\r\n\r\n # 備註\r\nmissing\r\nempty\t \r\n\tA\t 夕\r\nb 甲 乙\r\n%chardef end\r\na 外\r\n",
        );
        assert_eq!(table.candidates("a"), ["夕"]);
        assert_eq!(table.candidates("b"), ["甲 乙"]);
        assert_eq!(table.len(), 2);
        assert_eq!(LiuTable::parse("").len(), 0);
    }

    #[test]
    fn promotes_only_at_or_above_threshold() {
        let cands = ["對", "夕"].map(str::to_owned);
        let score = |context: &str, cand: &str| {
            assert_eq!(context, "今");
            match cand {
                "對" => -3.0,
                "夕" => -1.0,
                _ => unreachable!(),
            }
        };
        assert_eq!(rerank(&cands, "今", score, 0.5), ["夕", "對"]);
        assert_eq!(rerank(&cands, "今", score, 2.0), ["夕", "對"]);
        assert_eq!(rerank(&cands, "今", score, 5.0), cands);
    }

    #[test]
    fn promotion_preserves_relative_order_of_other_candidates() {
        let cands = ["甲", "乙", "丙"].map(str::to_owned);
        let score = |_: &str, cand: &str| if cand == "丙" { -0.5 } else { -2.0 };
        assert_eq!(rerank(&cands, "", score, 0.1), ["丙", "甲", "乙"]);
    }

    #[test]
    fn ties_prefer_the_earliest_candidate() {
        let cands = ["甲", "乙", "丙"].map(str::to_owned);
        let score = |_: &str, cand: &str| if cand == "甲" { 0.0 } else { 1.0 };
        assert_eq!(rerank(&cands, "", score, 0.0), ["乙", "甲", "丙"]);
        assert_eq!(rerank(&cands, "", |_, _| 1.0, 0.0), cands);
    }

    #[test]
    fn does_not_score_empty_or_single_candidate_lists() {
        let score = |_: &str, _: &str| panic!("scorer should not be called");
        let single = ["對".to_owned()];
        assert!(rerank(&[], "今", score, 0.5).is_empty());
        assert_eq!(rerank(&single, "今", score, 0.5), single);
    }

    #[test]
    fn invalid_delta_is_zero() {
        let cands = ["對", "夕"].map(str::to_owned);
        let score = |_: &str, cand: &str| if cand == "夕" { 1.0 } else { 0.0 };
        for delta in [-1.0, f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            assert_eq!(rerank(&cands, "今", score, delta), ["夕", "對"]);
        }
    }

    #[test]
    fn non_finite_score_keeps_original_order() {
        let cands = ["甲", "乙", "丙"].map(str::to_owned);
        for invalid in [f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            let score = |_: &str, cand: &str| match cand {
                "甲" => 0.0,
                "乙" => 1.0,
                _ => invalid,
            };
            assert_eq!(rerank(&cands, "", score, 0.0), cands);
        }
    }
}

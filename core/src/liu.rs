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

    /// Return the number of distinct codes.
    pub fn len(&self) -> usize {
        self.by_code.len()
    }
}

pub const LIU_LEX_BONUS: f64 = 0.6;
pub const LIU_PACK_BONUS: f64 = 1.5;
pub(crate) const LIU_WORD_PREFIX_MAX: usize = 4;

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

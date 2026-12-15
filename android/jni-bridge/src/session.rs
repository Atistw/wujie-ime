//! Pure Rust wrapper around `core::engine::Engine` configured for Boshiamy (key scheme 3).
//! Mirrors `windows/host/src/engine.rs` (`LiuMode::load`).

use std::path::Path;
use std::sync::Arc;

use core::engine::{Engine, EngineError, Key, KeyKind, Layout, ResetMode, PACK_ALL};
use core::liu::{LiuTable, TouchHint, LIU_ROOT_KEY_COUNT};

/// Key scheme 3 = Boshiamy (嘸蝦米).
pub const KEY_SCHEME_LIU: u32 = 3;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SessionError {
    InvalidCin,
    EmptyCin,
    Engine(EngineError),
    SchemeRejected,
    InvalidKey,
}

impl From<EngineError> for SessionError {
    fn from(e: EngineError) -> Self {
        Self::Engine(e)
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct SessionOutput {
    pub commit: String,
    pub preedit: String,
    pub candidates: Vec<String>,
    pub handled: bool,
}

impl From<core::engine::Output> for SessionOutput {
    fn from(o: core::engine::Output) -> Self {
        Self {
            commit: o.commit,
            preedit: o.preedit,
            candidates: o.candidates,
            handled: o.handled,
        }
    }
}

pub struct LiuSession {
    engine: Box<Engine>,
    lm_loaded: bool,
    tinylm_loaded: bool,
}

impl LiuSession {
    /// Build a ready-to-type Boshiamy session using the lexicon (and optional packs) under `data_dir`
    /// and the `.cin` table at `liu_cin_path`. Does not load bigram/TinyLM yet so cold start stays fast;
    /// call [`Self::load_models`] (synchronously or from a background thread) to attach bigram + TinyLM.
    pub fn new(data_dir: &Path, liu_cin_path: &Path, packs_mask: u32) -> Result<Self, SessionError> {
        let text = std::fs::read_to_string(liu_cin_path).map_err(|_| SessionError::InvalidCin)?;
        if text.contains('\0') {
            return Err(SessionError::InvalidCin);
        }
        let table = LiuTable::parse(&text);
        if table.len() == 0 {
            return Err(SessionError::EmptyCin);
        }

        let mask = packs_mask & PACK_ALL;
        let packs_dir = data_dir.join("packs");
        let packs = (mask != 0 && packs_dir.is_dir()).then_some((packs_dir.as_path(), mask));

        let mut engine = Box::new(Engine::new_with_packs(
            &data_dir.join("lexicon"),
            Layout::Standard,
            packs,
        )?);
        engine.set_liu_table(Arc::new(table));
        if engine.set_key_scheme(KEY_SCHEME_LIU)?.is_none() {
            return Err(SessionError::SchemeRejected);
        }
        engine.set_english(true)?;

        Ok(Self {
            engine,
            lm_loaded: false,
            tinylm_loaded: false,
        })
    }

    /// Load `lm/bigram.sjlm` and (if bigram succeeds) `lm/tinylm.sjtl` from `data_dir`.
    /// Returns `(bigram_ok, tinylm_ok)`.
    pub fn load_models(&mut self, data_dir: &Path) -> (bool, bool) {
        let lm_dir = data_dir.join("lm");
        let bigram_ok = self.engine.load_lm(&lm_dir.join("bigram.sjlm")).is_ok();
        let tinylm_ok = if bigram_ok {
            self.engine.load_tinylm(&lm_dir.join("tinylm.sjtl")).is_ok()
        } else {
            false
        };
        self.lm_loaded = bigram_ok;
        self.tinylm_loaded = tinylm_ok;
        (bigram_ok, tinylm_ok)
    }

    pub fn lm_loaded(&self) -> bool {
        self.lm_loaded
    }

    pub fn tinylm_loaded(&self) -> bool {
        self.tinylm_loaded
    }

    /// Send one key event. `kind` uses `KeyKind` ABI codes (1 = Char, 2 = Space, 3 = Enter, 4 = Backspace, ...).
    pub fn key(&mut self, kind: u32, ch: u32) -> Result<SessionOutput, SessionError> {
        self.key_with_touch(kind, ch, 0, 0.0)
    }

    /// Send one key event with optional touch-ambiguity neighbor key (`alt_ch == 0` disables touch rescue).
    pub fn key_with_touch(
        &mut self,
        kind: u32,
        ch: u32,
        alt_ch: u32,
        alt_ratio: f32,
    ) -> Result<SessionOutput, SessionError> {
        let kind = KeyKind::from_code(kind).ok_or(SessionError::InvalidKey)?;
        let ch = if matches!(kind, KeyKind::Char | KeyKind::Keypad) {
            char::from_u32(ch).ok_or(SessionError::InvalidKey)?
        } else {
            '\0'
        };
        if kind == KeyKind::Keypad && !matches!(ch, '0'..='9' | '.' | '+' | '-' | '*' | '/' | '=') {
            return Err(SessionError::InvalidKey);
        }
        let touch = if kind == KeyKind::Char && alt_ch != 0 && alt_ratio.is_finite() && alt_ratio > 0.0 {
            char::from_u32(alt_ch).map(|c| TouchHint { alt_ch: c, alt_ratio })
        } else {
            None
        };
        let out = self.engine.key_with_touch(Key { kind, ch, modifiers: 0 }, touch)?;
        if out.preedit.is_empty() {
            self.engine.set_left_context("");
        }
        Ok(SessionOutput::from(out))
    }

    /// Return the 31-key conditional probability array for the next Boshiamy root key given current preedit.
    pub fn next_key_weights(&self) -> [f32; LIU_ROOT_KEY_COUNT] {
        self.engine.liu_next_key_weights()
    }

    /// Pick candidate at 0-based `index` from the current candidate page.
    pub fn pick(&mut self, index: usize) -> Result<Option<SessionOutput>, SessionError> {
        let out = self.engine.pick(index)?;
        if let Some(ref o) = out {
            if o.preedit.is_empty() {
                self.engine.set_left_context("");
            }
        }
        Ok(out.map(SessionOutput::from))
    }

    /// Set left-context text before the cursor (ignored if it contains NUL).
    pub fn set_left_context(&mut self, text: &str) {
        if text.contains('\0') {
            self.engine.set_left_context("");
        } else {
            self.engine.set_left_context(text);
        }
    }

    /// Discard current composition and clear candidates.
    pub fn reset(&mut self) -> SessionOutput {
        self.engine.set_left_context("");
        SessionOutput::from(self.engine.reset(ResetMode::Discard))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    static TMP_SEQ: AtomicU64 = AtomicU64::new(0);

    struct TempFixture {
        dir: PathBuf,
        liu_cin: PathBuf,
    }

    impl TempFixture {
        fn new() -> Self {
            let id = TMP_SEQ.fetch_add(1, Ordering::Relaxed);
            let dir = std::env::temp_dir().join(format!(
                "shanjie_jni_test_{}_{}",
                std::process::id(),
                id
            ));
            let _ = std::fs::remove_dir_all(&dir);
            let lex = dir.join("lexicon");
            let liu = dir.join("liu");
            std::fs::create_dir_all(&lex).unwrap();
            std::fs::create_dir_all(&liu).unwrap();

            // Minimal valid lexicon: mcbpmf-data.txt + empty demote.tsv
            std::fs::write(
                lex.join("mcbpmf-data.txt"),
                "ㄨㄛˇ 我 -1.0\nㄧㄝˋ 曳 -4.0\nㄧㄢˊ 嚴 -2.0\n",
            )
            .unwrap();
            for extra in [
                "overlay-add.tsv",
                "sandhi-add.tsv",
                "names-add.tsv",
                "variant-order.tsv",
                "rerank-protect.tsv",
                "demote.tsv",
            ] {
                std::fs::write(lex.join(extra), "").unwrap();
            }

            // Minimal liu.cin with ix -> 我, 曳 and ox -> 嚴
            let liu_cin = liu.join("liu.cin");
            std::fs::write(
                &liu_cin,
                "%gen_inp\n%ename liu\n%cname 嘸蝦米\n%keyname begin\na A\ni I\no O\nx X\n%keyname end\n%chardef begin\nix 我\nix 曳\nox 嚴\n%chardef end\n",
            )
            .unwrap();

            Self { dir, liu_cin }
        }
    }

    impl Drop for TempFixture {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.dir);
        }
    }

    #[test]
    fn type_ix_space_commits_wo() {
        let fx = TempFixture::new();
        let mut s = LiuSession::new(&fx.dir, &fx.liu_cin, 0).expect("init LiuSession");

        let o1 = s.key(KeyKind::Char as u32, 'i' as u32).unwrap();
        assert!(o1.handled);
        assert_eq!(o1.preedit, "i");

        let o2 = s.key(KeyKind::Char as u32, 'x' as u32).unwrap();
        assert!(o2.handled);
        assert_eq!(o2.preedit, "ix");
        assert!(o2.candidates.len() >= 2, "expected >=2 candidates for ix, got {:?}", o2.candidates);
        assert_eq!(o2.candidates[0], "我");

        let o3 = s.key(KeyKind::Space as u32, 0).unwrap();
        assert_eq!(o3.commit, "我");
        assert!(o3.preedit.is_empty());
    }

    #[test]
    fn pick_second_candidate_commits_second() {
        let fx = TempFixture::new();
        let mut s = LiuSession::new(&fx.dir, &fx.liu_cin, 0).expect("init LiuSession");

        s.key(KeyKind::Char as u32, 'i' as u32).unwrap();
        let o = s.key(KeyKind::Char as u32, 'x' as u32).unwrap();
        assert_eq!(o.candidates.get(1).map(String::as_str), Some("曳"));

        let picked = s.pick(1).unwrap().expect("pick(1) should produce output");
        assert_eq!(picked.commit, "曳");
        assert!(picked.preedit.is_empty());
    }

    #[test]
    fn reset_clears_preedit_and_candidates() {
        let fx = TempFixture::new();
        let mut s = LiuSession::new(&fx.dir, &fx.liu_cin, 0).expect("init LiuSession");

        s.key(KeyKind::Char as u32, 'i' as u32).unwrap();
        let o = s.key(KeyKind::Char as u32, 'x' as u32).unwrap();
        assert!(!o.preedit.is_empty());

        let r = s.reset();
        assert!(r.preedit.is_empty());
        assert!(r.candidates.is_empty());
        assert!(r.commit.is_empty());
    }
}

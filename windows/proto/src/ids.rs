//! The identity of a build: which COM class, language profile, pipe, settings key and timing folder it uses, so the development build and the
//! release build (the installer's) can be installed side by side. One build has exactly one identity, chosen by the `release-ids` feature of
//! `shanjie-win-proto` (the `shanjie-tip` and `shanjie-host` features of the same name turn it on); both sets are always compiled, so one test
//! binary can compare them. Plain data with no platform types: the GUIDs are `u128` (the Windows crates make `GUID` values from them) and the
//! module builds and is tested on every platform.
//!
//! Not part of the identity: the install folder (each exe finds its neighbours from its own path) and the candidate window's class name (a
//! class registered by a DLL is private to that module, so two DLLs in one process do not collide on it).

pub struct Ids {
    /// The text service's COM class (docs/spec/windows-tip.md §3.2).
    pub clsid: u128,
    /// The language profile (zh-TW, 0x0404).
    pub profile: u128,
    /// The display attribute of the composition (dashed underline).
    pub display_attr: u128,
    /// The display attribute of the active word/span or open English run (solid underline + highlight).
    pub display_attr_active: u128,
    /// The `ITfCandidateListUIElement` GUID for UILess mode.
    pub ui_element_cand: u128,
    /// The profile's name in the language bar and in the COM class key.
    pub profile_name: &'static str,
    /// The start of the pipe name, up to the user SID: `\\.\pipe\<prefix><user SID>-<session id>` (§5.2).
    pub pipe_prefix: &'static str,
    /// The `HKCU` subkey of the user's settings (the host reads `KeyScheme` here, §5.2).
    pub settings_key: &'static str,
    /// The folder of the numbers-only timing files under `%LOCALAPPDATA%` (`timing` feature only, §5.8).
    pub timing_dir: &'static str,
}

/// The development build (the values before the installer existed).
pub const DEV: Ids = Ids {
    clsid: 0x7962b295_2093_5bfd_94aa_dfb021f7bd13,
    profile: 0x196e4fe2_0f5d_5ba7_a753_87535a1cda05,
    display_attr: 0x2da1a466_1f78_561e_8d89_90cdbcd50479,
    display_attr_active: 0x6676549a_97b5_546b_9a7e_c48bafa6c2f6,
    ui_element_cand: 0x6beacb89_afde_59bb_92e2_04d43075311d,
    profile_name: "嘸界輸入法（開發版）",
    pipe_prefix: "wujie-dev-",
    settings_key: r"Software\wujie-dev",
    timing_dir: "wujie-dev",
};

/// The release build (installed by the MSI).
pub const RELEASE: Ids = Ids {
    clsid: 0xba485e39_1322_5bb3_94d8_f5d044a19097,
    profile: 0x883c245d_20c9_5166_9465_3c49f71fedf8,
    display_attr: 0x5fa100fb_950d_581e_8b71_25dc994198fb,
    display_attr_active: 0xe1856f55_2a36_5bd7_990c_27004bc3aa23,
    ui_element_cand: 0x8044325a_3eb8_5d9b_b81f_f17d8a5bd66c,
    profile_name: "嘸界輸入法",
    pipe_prefix: "wujie-ime-",
    settings_key: r"Software\WujieIME",
    timing_dir: "WujieIME",
};

/// The identity of this build.
#[cfg(feature = "release-ids")]
pub const IDS: Ids = RELEASE;
/// The identity of this build.
#[cfg(not(feature = "release-ids"))]
pub const IDS: Ids = DEV;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_two_identities_share_nothing() {
        let (d, r) = (&DEV, &RELEASE);
        // All 10 GUIDs across DEV and RELEASE (clsid, profile, display_attr, display_attr_active, ui_element_cand) must be pairwise disjoint (W8-06).
        let guids = [
            d.clsid,
            d.profile,
            d.display_attr,
            d.display_attr_active,
            d.ui_element_cand,
            r.clsid,
            r.profile,
            r.display_attr,
            r.display_attr_active,
            r.ui_element_cand,
        ];
        assert_eq!(guids.len(), 10);
        for i in 0..guids.len() {
            assert_ne!(guids[i], 0, "GUID {i} must be non-zero");
            for j in (i + 1)..guids.len() {
                assert_ne!(guids[i], guids[j], "GUIDs at {i} and {j} must be distinct");
            }
        }
        assert!(d.profile_name != r.profile_name, "profile name");
        assert!(d.pipe_prefix != r.pipe_prefix, "pipe prefix");
        assert!(d.settings_key != r.settings_key, "settings key");
        assert!(d.timing_dir != r.timing_dir, "timing folder");
    }

    /// The values of this build are the literals of the identity table (release and development side by side), so a changed constant is a visible edit.
    #[test]
    fn this_build_has_the_documented_literals() {
        if cfg!(feature = "release-ids") {
            assert!(IDS.pipe_prefix == "wujie-ime-" && IDS.settings_key == r"Software\WujieIME" && IDS.profile_name == "嘸界輸入法" && IDS.timing_dir == "WujieIME");
            assert_eq!(IDS.clsid, RELEASE.clsid);
        } else {
            assert!(IDS.pipe_prefix == "wujie-dev-" && IDS.settings_key == r"Software\wujie-dev" && IDS.profile_name == "嘸界輸入法（開發版）" && IDS.timing_dir == "wujie-dev");
            assert_eq!(IDS.clsid, 0x7962b295_2093_5bfd_94aa_dfb021f7bd13, "the development CLSID matches DEV");
        }
    }
}

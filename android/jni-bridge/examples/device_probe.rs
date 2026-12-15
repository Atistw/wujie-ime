//! Real-device (and host) memory + per-key latency probe for AND-001.
//!
//! Runs 3 configurations in isolated subprocesses (so Linux/Android `VmHWM` is clean per config):
//!   1. `core`   : lexicon only
//!   2. `packs`  : lexicon + all packs
//!   3. `tinylm` : lexicon + all packs + bigram + TinyLM
//!
//! Usage:
//!   device_probe --data /data/local/tmp/shanjie-data [--liu <path>] [--rounds 5] [--config all|core|packs|tinylm]

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Instant;

use core::engine::{KeyKind, PACK_ALL};
use shanjie_android::LiuSession;

// 59-character Traditional Chinese everyday sample (matching 調研 1 sample size).
const SAMPLE_TEXT: &str = "我今天早上先到公司整理會議記錄然後跟同事討論新版輸入法在手機上的效能測試結果希望記憶體與延遲都能順利達標讓大家打字更順手";

fn parse_shortest_codes(liu_cin: &Path) -> HashMap<char, String> {
    let text = std::fs::read_to_string(liu_cin).expect("read liu.cin");
    let mut in_def = false;
    let mut map: HashMap<char, String> = HashMap::new();
    for line in text.lines() {
        let l = line.trim();
        if l == "%chardef begin" {
            in_def = true;
            continue;
        }
        if l == "%chardef end" {
            break;
        }
        if !in_def || l.is_empty() || l.starts_with('#') {
            continue;
        }
        let mut it = l.split_whitespace();
        let (Some(code), Some(word)) = (it.next(), it.next()) else {
            continue;
        };
        let mut chars = word.chars();
        if let (Some(ch), None) = (chars.next(), chars.next()) {
            let replace = match map.get(&ch) {
                None => true,
                Some(prev) => code.len() < prev.len(),
            };
            if replace {
                map.insert(ch, code.to_string());
            }
        }
    }
    map
}

fn build_keystrokes(sample: &str, codes: &HashMap<char, String>) -> Vec<(u32, u32)> {
    let mut keys = Vec::new();
    for ch in sample.chars() {
        if let Some(code) = codes.get(&ch) {
            for k in code.chars() {
                keys.push((KeyKind::Char as u32, k as u32));
            }
            keys.push((KeyKind::Space as u32, 0));
        }
    }
    keys
}

fn read_vm_hwm_kib() -> Option<u64> {
    let status = std::fs::read_to_string("/proc/self/status").ok()?;
    for line in status.lines() {
        if let Some(rest) = line.strip_prefix("VmHWM:") {
            return rest.split_whitespace().next()?.parse::<u64>().ok();
        }
    }
    None
}

fn percentile(sorted: &[f64], p: f64) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    let idx = ((sorted.len() as f64 - 1.0) * p).round() as usize;
    sorted[idx.min(sorted.len() - 1)]
}

fn run_single(config: &str, data_dir: &Path, liu_cin: &Path, rounds: usize) {
    let codes = parse_shortest_codes(liu_cin);
    let keys = build_keystrokes(SAMPLE_TEXT, &codes);
    assert!(!keys.is_empty(), "no keystrokes built from liu.cin");

    let packs_mask = match config {
        "core" => 0,
        "packs" | "tinylm" => PACK_ALL,
        other => panic!("unknown config: {other}"),
    };

    let t0 = Instant::now();
    let mut session = LiuSession::new(data_dir, liu_cin, packs_mask).expect("LiuSession::new");
    let ready_ms = t0.elapsed().as_secs_f64() * 1000.0;

    let (lm_ms, bigram_ok, tinylm_ok) = if config == "tinylm" {
        let t_lm = Instant::now();
        let (b, t) = session.load_models(data_dir);
        (t_lm.elapsed().as_secs_f64() * 1000.0, b, t)
    } else {
        (0.0, false, false)
    };

    let mut samples_ms: Vec<f64> = Vec::with_capacity(keys.len() * rounds.saturating_sub(1).max(1));
    for r in 0..rounds {
        let _ = session.reset();
        for &(kind, ch) in &keys {
            let tk = Instant::now();
            let _ = session.key(kind, ch).expect("session.key");
            let dt = tk.elapsed().as_secs_f64() * 1000.0;
            if rounds == 1 || r > 0 {
                samples_ms.push(dt);
            }
        }
    }

    samples_ms.sort_by(|a, b| a.total_cmp(b));
    let p50 = percentile(&samples_ms, 0.50);
    let p95 = percentile(&samples_ms, 0.95);
    let p99 = percentile(&samples_ms, 0.99);
    let max = samples_ms.last().copied().unwrap_or(0.0);
    let hwm_str = match read_vm_hwm_kib() {
        Some(kib) => format!("{:.1} MB", kib as f64 / 1024.0),
        None => "N/A".to_string(),
    };

    println!(
        "config={config:<6} ready={ready_ms:7.1}ms lm={lm_ms:7.1}ms (bigram={bigram_ok},tinylm={tinylm_ok}) keys={} p50={p50:6.3}ms p95={p95:6.3}ms p99={p99:6.3}ms max={max:6.3}ms VmHWM={hwm_str}",
        samples_ms.len()
    );
}

fn main() {
    let mut data_dir = PathBuf::from("/data/local/tmp/shanjie-data");
    let mut liu_cin: Option<PathBuf> = None;
    let mut rounds: usize = 5;
    let mut config = String::from("all");

    let mut args = std::env::args().skip(1);
    while let Some(a) = args.next() {
        match a.as_str() {
            "--data" => data_dir = PathBuf::from(args.next().expect("--data value")),
            "--liu" => liu_cin = Some(PathBuf::from(args.next().expect("--liu value"))),
            "--rounds" => rounds = args.next().expect("--rounds value").parse().expect("rounds int"),
            "--config" => config = args.next().expect("--config value"),
            other => panic!("unknown arg: {other}"),
        }
    }
    let liu_cin = liu_cin.unwrap_or_else(|| data_dir.join("liu").join("liu.cin"));

    if config == "all" {
        let exe = std::env::current_exe().expect("current_exe");
        println!(
            "=== Shanjie Android Device Probe (sample={} chars, rounds={} [1st warmup]) ===",
            SAMPLE_TEXT.chars().count(),
            rounds
        );
        for c in ["core", "packs", "tinylm"] {
            let status = Command::new(&exe)
                .arg("--data")
                .arg(&data_dir)
                .arg("--liu")
                .arg(&liu_cin)
                .arg("--rounds")
                .arg(rounds.to_string())
                .arg("--config")
                .arg(c)
                .status()
                .expect("spawn child probe");
            assert!(status.success(), "child probe failed for {c}");
        }
    } else {
        run_single(&config, &data_dir, &liu_cin, rounds);
    }
}

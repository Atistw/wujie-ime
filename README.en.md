<p align="center">
  <img src="docs/assets/wujie-logo.png" alt="Wujie IME Logo" width="160" />
</p>

# Wujie IME (嘸界輸入法)

[繁體中文](README.md) · English

**Stop hunting 1–4 candidate keys. Let the keyboard adapt to your fingers instead.**

Traditional Boshiamy typing constantly breaks flow—after finishing a code, your eyes still jump to the candidate bar to press 1–4 for homophones. With on-device language-model reranking, most characters now commit cleanly on Space so you can nearly touch-type straight through. That near-blind selection magic comes from **[BopoMola (善解輸入法)](https://github.com/Nanako0129/BopoMola)** by **[Nanako0129](https://github.com/Nanako0129)**.

Built on BopoMola's local decoding and reranking engine, **Wujie IME** adds bring-your-own-table Boshiamy support across **Windows, macOS, and Android**, focusing on the frontier most IMEs ignore: **true personalization for how your fingers actually tap**.

---

## Flagship Highlight: The Keyboard Adapts to You

Very few IMEs personalize at all—and when they do, it is usually limited to custom dictionaries or lookup efficiency rather than physical typing habits.

**Wujie IME for Android introduces a built-in 30-Second Personal Blind-Typing Calibration**:  
Spend half a minute tapping 30 prompts at your natural grip and rhythm. Without changing how the keyboard looks, Wujie learns your per-row vertical bias and left/right-hand horizontal drift (stored separately for portrait and landscape). Combined with **dual-thumb rollover**, **dynamic invisible hitboxes**, and **edge-tap coordinate rescue**, touch-typing on a phone finally locks into your personal sweet spot.

---

## Platforms & Downloads

Download ready-to-install packages from [Releases](https://github.com/Atistw/wujie-ime/releases):

- **Windows (x64)**: Native Text Services Framework integration with tray controller.
- **macOS (Apple Silicon)**: Native Input Method Kit bundle with cloud build support and local table import.
- **Android (Phone & Tablet)**: Purpose-built for touch blind-typing and Bluetooth keyboards, with built-in GitHub release update checks. 64-bit ARM devices only (arm64-v8a).

> **Table Notice**: This repository does **not** bundle any proprietary or copyrighted Boshiamy table (`liu.cin`). Users must supply and import their own table via Settings.

---

## Shared Core Across All Three Platforms

- **Context-Aware Reranking**: Inherits BopoMola's local language model and Taiwan domain lexicons to promote the right character to #1 automatically.
- **Seamless Mixed Chinese / English / Numbers**: Type English words and digits inline with automatic spacing—no mode-switch gymnastics.
- **Two-Layer Typo Tolerance**: 2D adjacent-key rescue (left/right/up/down) for invalid codes, plus look-alike character hints from context.

---

## Android Exclusives

- **30-Second Personal Blind-Typing Calibration**: Learns your real fingertip landing offsets per orientation; re-calibrate, pause, or reset anytime.
- **Dual-Thumb Rollover Engine**: Fast two-thumb alternation commits cleanly without dropping Space or stuttering.
- **Dynamic Hitboxes & Dual-Key Edge Rescue**: Probabilistically adjusts key hit zones mid-code and rescues borderline taps with anti-false-positive damping.
- **Swipe Gestures & Seamless Hardware Keyboards**: Swipe up/down for digits and full-width punctuation; connecting a Bluetooth keyboard collapses the soft keyboard into a compact bottom candidate strip.
- **Candidate Bar Quick Tools**: One-tap English passthrough, Traditional/Simplified toggle, clipboard paste, next-word predictions, and custom phrase store.
- **Resilient Voice Input & Auto-Updater**: Multi-engine fallback speech recognition (tested on tablets with sideloaded Google services), one-tap diagnostics, and built-in release update checks.

---

## Quick Start (Android)

1. Download and install the latest APK from [Releases](https://github.com/Atistw/wujie-ime/releases).
2. Open Wujie IME Settings, import your own `.cin` table, and enable the IME in system settings.
3. Take 30 seconds to run **Personal Blind-Typing Calibration**—the difference is immediate.

---

## Upstream Attribution, Disclaimer & Licensing

- Independent derivative of [BopoMola (善解輸入法)](https://github.com/Nanako0129/BopoMola) under [Apache License 2.0](LICENSE); unaffiliated with the upstream author. Report issues in **this** repository—**do not bother the upstream author**.
- If you enjoy the on-device reranking engine, please support the upstream author: [BopoMola GitHub](https://github.com/Nanako0129/BopoMola) · [Patreon (Nanako0129)](https://www.patreon.com/Nanako0129).
- Derivative modifications are documented in [NOTICE](NOTICE); dictionary, model, and third-party notices are preserved in [`LICENSES/`](LICENSES/) and [`LICENSES/data.md`](LICENSES/data.md).

# Wujie IME (嘸界輸入法)

[繁體中文](README.md) · English

> **Upstream Attribution & Disclaimer**
>
> This project is an independent derivative of **[BopoMola (善解輸入法)](https://github.com/Nanako0129/BopoMola)** by [Nanako0129](https://github.com/Nanako0129), licensed under the Apache License 2.0. It adds user-supplied Boshiamy (`.cin`) table support and an Android IME tailored for both touch and Bluetooth keyboards.
>
> - This is an **unofficial derivative** and is not affiliated with or endorsed by the upstream author.
> - Please report any bugs or issues in **this** repository—do not bother the upstream author with derivative-specific issues.
> - If you appreciate the core decoding and reranking engine, please consider supporting the upstream author: [BopoMola on GitHub](https://github.com/Nanako0129/BopoMola) · [Support Nanako0129 on Patreon](https://www.patreon.com/Nanako0129).

---

## Key Additions in This Derivative

- **Bring-Your-Own-Table Boshiamy Mode**: Import your own `.cin` table locally and combine it with on-device language-model reranking.
- **Android IME (`io.github.atistw.wujie.ime`)**:
  - **Bluetooth / Hardware Keyboard Support**: Compact bottom candidate bar with zero stray composing keys, plus `Shift + Space` / `Ctrl + Space` for instant Chinese/English toggling.
  - **Candidate Bar Quick Actions**: One-tap Chinese/English (`中/英`), Traditional/Simplified (`繁/简`), clipboard Paste (`貼上`), and Voice Input (`語音`).
  - **Next-Word Prediction & Custom Phrase Store**: Built-in and user-editable phrase predictions after committing a character.
  - **Resilient Voice Input**: Direct system speech recognizer intent with fallback routing and an in-app diagnostics panel (tested on tablets with sideloaded Google services).
  - **Ergonomics**: Swapped `123` and `,` keys, extra bottom clearance for system navigation/IME-switcher buttons, and dynamic touch hitbox rescue.

> **Table Notice**: This repository does **not** bundle any proprietary or copyrighted Boshiamy `.cin` tables. Users must supply and import their own table files.

---

## Licensing & Third-Party Notices

- Source code is licensed under **[Apache License 2.0](LICENSE)**. See [NOTICE](NOTICE) for the summary of derivative changes required under Section 4(b).
- All original dictionary, language-model, and third-party notices are preserved in [`LICENSES/`](LICENSES/) and [`LICENSES/data.md`](LICENSES/data.md).

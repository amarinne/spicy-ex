# Features

Most options are available in **Spicy EX settings** inside Spotify.

- **Lyrics:** fullscreen, multi-line now-playing theater, and single-line synced lyrics with animated timing.
- **Sources:** Spotify, Apple Music, AMLL, LRCLIB, QQ Music, NetEase, SpicyLyrics.org, and local TTML import.
- **Readings:** Japanese, Chinese, Korean, Cyrillic, and Greek ([readings and transliteration](TRANSLITERATION.md)).
- **Translation:** Google or [AI](#ai).
- **Android Auto:** lyrics appear in the player and dashboard; tap a displayed synced lyric on Cielo media cards to expand when the dock can show mini-player controls. Root and LSPosed are required.
- **Appearance:** typography, layout, animation, spacing, and grouped background effects (Artwork, Fluid, Material, Geometry, Minimal, or custom Random).
- **Integration:** synchronized lyrics for HyperGlow lockscreen/AOD.

Installation and troubleshooting: [FAQ](FAQ.md).

## AI

Use your own API key with Gemini, OpenAI, OpenRouter, DeepSeek, or a custom OpenAI-compatible endpoint.

Translation modes:

- **AI only:** AI translates the original lyrics.
- **Google preview:** Google supplies a temporary translation while AI translates the original lyrics independently.
- **Google draft:** AI refines a Google translation with the original lyrics.

For pronunciation, offline readings take priority. AI can use the original lyrics or refine an available Google reading for uncovered languages.

Translation and pronunciation have separate manual or automatic triggers and custom instructions.

Spicy EX saves results locally and reuses them for the same lyrics and AI configuration.

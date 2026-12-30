<div align="center">
  <img src="https://raw.githubusercontent.com/YoMitsuApp/.github/main/assets/yomitsu-app-logo.png" width="96" height="96" alt="YoMiTsu Digital Neko App Logo" />
  <h1>YoMiTsu-NovelTranslator</h1>
  <p>HTML-preserving novel translation SDK with PUA glossary shielding for the <b>YoMitsuApp</b> ecosystem.</p>
  <p>
    <a href="https://oneshadowak.github.io"><img src="https://img.shields.io/badge/website-oneshadowak.github.io-6e56cf?style=flat&logo=googlechrome&logoColor=white&labelColor=555555" alt="Website" /></a>
    <a href="https://github.com/sponsors/OneShadowAK"><img src="https://img.shields.io/badge/sponsor-OneShadowAK-b85d8e?style=flat&logo=githubsponsors&logoColor=white&labelColor=555555" alt="Sponsor" /></a>
    <a href="https://github.com/YoMitsuApp/YoMiTsu"><img src="https://img.shields.io/badge/app repo-YoMiTsu-6e56cf?style=flat&logo=kotlin&logoColor=white&labelColor=555555" alt="YoMiTsu Repo" /></a>
    <a href="https://github.com/YoMitsuApp/YoMiTsu/releases"><img src="https://img.shields.io/endpoint?url=https://raw.githubusercontent.com/YoMitsuApp/.github/main/stats/live-installs.json&style=flat" alt="Live Device Installs" /></a>
    <a href="https://t.me/+ZmskPRQo9RFmMTI1"><img src="https://img.shields.io/badge/telegram-community-3b82b6?style=flat&logo=telegram&logoColor=white&labelColor=555555" alt="Telegram" /></a>
  </p>
</div>

---

## About

Translates serialized web-novel chapters while preserving HTML structure, bilingual paragraph alignment, and consistent cultivation/character glossaries via BMP Private Use Area token shielding.

<p>
  <a href="https://github.com/topics/novel-reader"><img src="https://img.shields.io/badge/novel--reader-3b6ea5?style=flat&labelColor=555555" alt="novel-reader" /></a>
  <a href="https://github.com/topics/translation"><img src="https://img.shields.io/badge/translation-3b6ea5?style=flat" alt="translation" /></a>
  <a href="https://github.com/topics/yomitsu"><img src="https://img.shields.io/badge/yomitsu-3b6ea5?style=flat" alt="yomitsu" /></a>
</p>

## Features

- Free keyless Google Translate lane (zero API keys required) + optional BYO-key Gemini / OpenAI-compatible lanes
- Pure-Kotlin JVM SDK in [`kotlin/`](kotlin/) (`io.github.yomitsuapp:yomitsu-translate:1.0.0`) with zero-config failover: Google `translate_a/single?client=gtx` → Google `clients5` → MyMemory → optional Lingva / SimplyTranslate mirrors → optional offline ML Kit fallback
- Script/language auto-detection for Chrome-style top auto-translation banners across catalogs, series details, chapter lists, and readers
- HTML-preserving paragraph batch translation (`translateBatch` / `translateHtml`)
- BMP Private Use Area glossary shielding (longest-term-first matching)
- HTML tag marker preservation (`[[TAG_N]]`) &amp; bilingual `TranslatedParagraph` output

<p>
  <a href="https://github.com/lncrawl/translator"><img src="https://img.shields.io/badge/inspired by-lncrawl%2Ftranslator-6e56cf?style=flat&logo=github&logoColor=white&labelColor=555555" alt="lncrawl/translator" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-3fb950?style=flat&labelColor=555555" alt="MIT License" /></a>
</p>

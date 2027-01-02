# [English](English.md) | [中文](README.md)

<div align="center">
<img width="125" height="125" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="LegadoT"/>

**LegadoT / 阅读T**
<br>
An enhanced Android fork of open-source [Legado](https://github.com/gedoor/legado)
</div>

> **LegadoT** extends Legado with single-file ES6+ JavaScript book sources, a built-in MCP server, Cron scheduled tasks, Material Design 3 theming, highlights, Nostr paragraph comments, and enhanced audio playback.
>
> [Releases](https://github.com/skybbk1001/legadoT/releases) · [Beta Builds](https://github.com/skybbk1001/legadoT/releases/tag/beta) · [Release Notes (中文)](CHANGELOG.md) · [Update History (中文)](app/src/main/assets/updateLog.md) · [User Guide (中文)](app/src/main/assets/web/help/md/appHelp.md) · [API / MCP Guide (中文)](api.md) · [Contributing (中文)](CONTRIBUTING.md)
>
> ⚠️ **Back up your data before upgrading.** Database migrations run automatically on first launch and cannot be directly read by older versions.

> **New users:** LegadoT is a reader and parser only—it **does not ship with built-in books or sources**. Import book sources, RSS feeds, or local ebooks before getting started.

## Core Features

* **Custom Book & RSS Sources**: Declarative CSS / XPath / JSONPath / Regex / JS rules plus single-file JS sources (`search`, `getChapters`, `getContent`, `explore`, `login`, `getReviewSummary`/`getReviewDetail`), request-isolated `jsLib`, and experimental sandboxed WebAssembly (`java.wasm` powered by WAMR Fast Interpreter).
* **Local E-Books**: Supports **TXT**, **EPUB**, **UMD**, **PDF**, **MOBI**, **AZW3**, and **AZW** with customizable TOC rules and WebDAV book sync.
* **Customizable Reader**: Custom fonts (TTF/OTF), 15+ preset MD3 themes with dynamic color (Android 12+), day/night palettes, text highlights & regex highlight rules, custom text selection action bar, header/footer templates, and multiple page animations.
* **Text-to-Speech & Audio**: System TTS and custom HttpTTS engines (`jsLib`, CookieJar), media-session chapter switching, per-book playback speed presets (`0.5x`–`3x`), intro/outro skip, floating capsule controls, and stop-by-chapter timer.
* **Built-in Web & MCP Services**: Manage bookshelves and edit sources in the browser, or connect AI assistants via Streamable HTTP MCP (`/mcp`, 29 tools + `legado://help/<name>` resources) with Bearer Token auth.
* **Automation & Privacy**: Cron-driven JS scheduled tasks (`refreshToc` / `notify`) with isolated cookies and Android 15+ wake recovery, isolated proxy web login, WebDAV backups, and optional Nostr paragraph comments (NIP-46/NIP-55).

## API & Deep-Link Import

* Provides **Web API**, **Content Provider**, and **MCP** endpoints; see [api.md](api.md) and [mcpHelp.md](app/src/main/assets/web/help/md/mcpHelp.md).
* One-click import URL scheme: `legado://import/{path}?src={url}`
  * Supported `path` values: `bookSource`, `rssSource`, `replaceRule`, `textTocRule`, `httpTTS`, `theme`, `readConfig`, `dictRule`, [addToBookshelf](app/src/main/java/io/legado/app/ui/association/AddToBookshelfDialog.kt).

## Legal & Documentation

* **Disclaimers & License**: [Disclaimer](app/src/main/assets/disclaimer.md) · [Privacy Policy](app/src/main/assets/privacyPolicy.md) · [GPLv3 License](LICENSE)
* **In-App Help Docs (Chinese)**: [User Guide](app/src/main/assets/web/help/md/appHelp.md) · [JS Source Spec](app/src/main/assets/web/help/md/jsSourceHelp.md) · [MCP Guide](app/src/main/assets/web/help/md/mcpHelp.md) · [Rule Reference](app/src/main/assets/web/help/md/ruleHelp.md) · [JS API](app/src/main/assets/web/help/md/jsHelp.md) · [AI Source Skill](https://github.com/skybbk1001/legado-source-skill)
* **Upstream**: [gedoor/legado](https://github.com/gedoor/legado) · [Telegram](https://t.me/yueduguanfang) · [Discord](https://discord.gg/VtUfRyzRXn)

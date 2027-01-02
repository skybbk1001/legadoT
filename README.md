# [English](English.md) | [中文](README.md)

<div align="center">
<img width="125" height="125" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="LegadoT"/>

**阅读T / LegadoT**
<br>
基于开源阅读（[gedoor/legado](https://github.com/gedoor/legado)）的 Android 增强分支
</div>

> 本仓库为 **阅读T（LegadoT）**：在经典开源阅读基础上扩展 JS 书源、内置 MCP 服务、定时任务、Material Design 3 主题、高亮/段评/听书增强等能力。
>
> [版本下载](https://github.com/skybbk1001/legadoT/releases) · [测试版下载](https://github.com/skybbk1001/legadoT/releases/tag/beta) · [更新说明](CHANGELOG.md) · [完整更新历史](app/src/main/assets/updateLog.md) · [使用帮助](app/src/main/assets/web/help/md/appHelp.md) · [JS 书源规范](app/src/main/assets/web/help/md/jsSourceHelp.md) · [API / MCP 文档](api.md) · [贡献指南](CONTRIBUTING.md)
>
> ⚠️ **升级或切换分支前请务必先备份数据**，以免数据库迁移或版本变动导致本地数据无法回退。

> 新用户提醒：阅读T 仅作为内容解析与阅读工具，**本身不内置任何书籍或书源**，使用前需自行导入书源、订阅源或添加本地电子书（详见 [使用帮助](app/src/main/assets/web/help/md/appHelp.md)）。

## 主要功能

1. **自定义书源与订阅**：支持声明式规则（CSS / XPath / JSONPath / 正则 / JS）与 JS 书源，自定义搜索、发现与网页订阅。
2. **多形态书架**：列表书架与网格书架自由切换，支持分组与更新提醒。
3. **本地电子书阅读**：支持 **TXT**、**EPUB**、**UMD**、**PDF**、**MOBI**、**AZW3**、**AZW** 本地导入、目录规则识别与 WebDAV 书籍同步。
4. **高度可定制阅读体验**：自定义字体（TTF/OTF）、配色主题、行距/段距/边距、简繁转换、替换净化与多种翻页动画（覆盖、仿真、滑动、滚动等）。
5. **纯洁无广告**：开源免费，本地优先，支持本地及 WebDAV 云备份。

## 阅读T 增强特性

### 书源生态与登录
* **JS 书源**：使用单个 `.js` 脚本提供 `search` / `getChapters` / `getContent` 等函数，支持发现、登录、文件源与段评；配套 CodeMirror 编辑器、单文件 `.js` 导出分享及专属规范文档（[JS 书源规范](app/src/main/assets/web/help/md/jsSourceHelp.md)）。
* **JS 引擎升级与 WASM 扩展**：内置 `htmlunit-core-js`（`5.3.0-legado.5`，支持 `let`/`const`、箭头函数、模板字符串、解构、剩余参数等 ES6+ 语法）与 `CryptoJS`，`jsLib` 按业务请求隔离变量、复用编译结果并支持 `source.refreshJSLib()`；新增实验性 `java.wasm`（基于 WAMR Fast Interpreter），支持在受限沙箱内调用 `.wasm` 算法模块（详见 [JS 扩展 API](app/src/main/assets/web/help/md/jsHelp.md)）；书源加密兼容层改用 Android/JDK 原生加密 API。
* **登录 UI v2 与代理网页登录**：支持状态循环、倒计时、下拉选择、toggle 开关及清除凭据；支持独立进程代理网页登录与代理认证。
* **书源网页会话与回调事件**：可信书源网页会话支持访问全局缓存、书源数据与登录凭据；`callBackJs` 可监听 17 种用户交互事件并执行自定义 JS。
* **规则与 RSS 增强**：URL 参数支持 `timeout` / `followRedirects` / `resolveIp`，`java.get/post/head` 支持 JSON 字符串请求头；新增 `java.showBrowser` / `copyText` / `singleFlight` / `lock` / `tick`；支持 RSS 远程搜索、单对象导入及 `java.open("sort", ...)`。

### 内置 MCP 服务与自动化
* **内置 MCP 服务**：提供 Streamable HTTP（`/mcp`，默认端口 `1236`）与 Bearer Token 鉴权，共注册 **29 个工具**，AI 助手可直连 App 管理书源、调试/校验、查看日志与 Cookie、操作发现容器卡片、定时任务及在线朗读引擎，并读取内置帮助资源（[MCP 服务文档](app/src/main/assets/web/help/md/mcpHelp.md)）；配合独立的 [legado-source-skill](https://github.com/skybbk1001/legado-source-skill) 可获得网页抓包、APK 逆向、反爬排查与离线校验工作流。
* **定时任务（AutoTask）**：Cron 表达式驱动 JS 脚本执行 `refreshToc` / `notify`，支持配置任务并发数、独立 Cookie 隔离、WebView Profile、持久诊断日志与 Android 15+ 后台唤醒恢复。

### 视觉与主题
* **Material Design 3 界面重做**：主书架、详情页、音频页、阅读器菜单全面焕新。
* **主题与沉浸式**：内置 15 套预设主题，支持 Android 12+ 动态取色、日夜双联自定义配色及沉浸式操作栏。
* **容器化发现页**：卡片流 + 缓存优先加载，支持换一批、多分组筛选、批量管理，同时保留可选旧版发现页开关。

### 阅读、段评与听书
* **高亮与自定义选字菜单**：选中文字高亮与正则/关键词高亮规则，5 种背景形态 + 阴影发光；选字浮动条支持自定义排序与分组。
* **段评与 Nostr 段评**：支持书源原生段评与自定义 SVG 段评图标库；可选 Nostr 段落评论（支持 NIP-46 远程 / NIP-55 本机签名器、点赞与嵌套回复、最热/最新排序、草稿保存与重发）。
* **阅读体验细节**：支持图片 URL 内联 `style`（`TEXT`/`FULL`/`SINGLE`/`DEFAULT` 及宽高）、页眉页脚自定义模板与填充式电量图标、目录分卷折叠与瞬时倒序切换、阅读记录保存作者/封面快照并按 URL 区分同名书。
* **听书增强**：媒体会话上下集切章、按书籍独立记忆倍速（含 `0.5x`～`3x` 预设）与跳过片头片尾、翻页不打断朗读与悬浮胶囊回位、按集数定时停止、有声书本地缓存与 HttpTTS `jsLib`/CookieJar。

### 导出、分享与调试
* **安全缓存导出**：导出 TXT / EPUB / PDF 时按字符类别清洗书名、作者与章节目录中的非法符号（可视符号转全角、控制符清理、保留名与 UTF-8 字节截断防护），自动转义 WebDAV 上传路径。
* **口令分享与备份**：书源、订阅源、替换规则、目录规则、字典规则、朗读引擎、定时任务与底栏图集均可导出/生成口令分享；备份涵盖定时任务、Nostr 账号、封面与阅读背景图。
* **开发调试与文档**：应用内 HTTP 请求日志与分类彩条日志面板；WebView 代码编辑器支持补全、语法检查、格式化与 cURL 转换；全套应用内帮助文档支持全文搜索与两级目录抽屉。

## API 与导入协议

* 阅读T 对外提供三类接口：**Web API**、**Content Provider** 与 **MCP 服务**，详见 [API / MCP 文档](api.md)。
* 支持通过 URL Scheme 一键唤起导入，格式：`legado://import/{path}?src={url}`
  * 支持的 `path`：`bookSource`（书源）、`rssSource`（订阅源）、`replaceRule`（替换规则）、`textTocRule`（本地 TXT 目录规则）、`httpTTS`（在线朗读引擎）、`theme`（主题）、`readConfig`（阅读排版）、`dictRule`（字典规则）、[addToBookshelf](app/src/main/java/io/legado/app/ui/association/AddToBookshelfDialog.kt)（添加到书架）。

## 社区与相关文档

* **声明与协议**：[免责声明](app/src/main/assets/disclaimer.md) · [隐私声明](app/src/main/assets/privacyPolicy.md) · [开源协议（GPLv3）](LICENSE)
* **项目文档**：[应用内使用帮助](app/src/main/assets/web/help/md/appHelp.md) · [MCP 服务文档](app/src/main/assets/web/help/md/mcpHelp.md) · [JS 书源规范](app/src/main/assets/web/help/md/jsSourceHelp.md) · [书源规则说明](app/src/main/assets/web/help/md/ruleHelp.md) · [JS 扩展 API](app/src/main/assets/web/help/md/jsHelp.md) · [AI 写源 Skill](https://github.com/skybbk1001/legado-source-skill)
* **上游社区与生态参考**：[gedoor/legado](https://github.com/gedoor/legado) · [书源规则教程](https://mgz0227.github.io/The-tutorial-of-Legado/) · [Telegram 群组](https://t.me/yueduguanfang) · [Discord](https://discord.gg/VtUfRyzRXn)

## 致谢（核心开源依赖）

* `org.jsoup:jsoup` / `cn.wanghaomiao:JsoupXpath` / `com.jayway.jsonpath:json-path`
* `htmlunit-core-js`（ES6+ Rhino 运行时） / `wasm-micro-runtime`（WAMR Fast Interpreter）
* `com.squareup.okhttp3:okhttp` / `io.ktor:*` / `io.modelcontextprotocol:kotlin-sdk`
* `androidx.media3:media3-exoplayer` / `com.github.bumptech.glide:glide`
* `org.nanohttpd:nanohttpd` / `org.nanohttpd:nanohttpd-websocket`
* `io.noties.markwon:core` / `io.noties.markwon:image-glide`
* `com.hankcs:hanlp` / `com.positiondev.epublib:epublib-core` / `com.github.jenly1314:zxing-lite`

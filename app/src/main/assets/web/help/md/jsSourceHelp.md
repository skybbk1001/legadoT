# JS 书源规范

> 阅读T 支持直接用单个 `.js` 脚本编写完整书源（无需手写 JSON 与声明式规则）。支持 ES6+ 语法（`let`/`const`、箭头函数、模板字符串、解构、剩余参数等），配套内置 CodeMirror 编辑器、`.js` 原文导出分享及 MCP 调试。

## 文件结构与 config 配置

顶层只放两类声明：一个 `config` 配置对象与若干顶层 `function` 函数声明。函数由应用按固定名称调用，无需 `export` 或额外注册（运行时 `source` 固定指向当前书源实体）：

```javascript
const config = {
  bookSourceName: "示例 JS 源",
  bookSourceUrl: "https://example.com",
  bookSourceType: 0, // 0=文本 1=音频 2=图片 3=文件
  bookSourceGroup: "示例",
  bookSourceComment: "顶层只放 config 配置与函数声明",
  lastUpdateTime: 0,
  concurrentRate: "",
  header: "",
  // 发现分类：推荐数组 [{ title, url?, style? }]，也支持名称::url 文本行
  exploreUrl: [
    { title: "热门", url: "https://example.com/hot?page={{page}}" },
  ],
  // 表单登录（与顶层函数 loginUi(state)/loginAction(...) 二选一）
  loginUi: [],
};
```

### 常用配置键

| 键名 | 说明 |
|---|---|
| `bookSourceUrl` | 必填，书源唯一标识；修改它相当于新建一个源（旧记录会被删除） |
| `bookSourceName` | 必填，书源显示名称 |
| `bookSourceType` | `0` 文本 / `1` 音频 / `2` 图片 / `3` 文件下载站，决定 `book.type` 缺省值与详情/播放界面 |
| `bookSourceGroup` | 分组名称，可留空 |
| `bookSourceComment` | 书源注释/说明 |
| `lastUpdateTime` | 毫秒时间戳；App 内编辑器有实质改动保存时自动更新，外部维护新版时调大该值（同 URL 导入大于库内值才提示更新） |
| `header` | 请求头 JSON 字符串，写法同规则书源 |
| `loginUrl` | WebView 登录页地址；设置后管理列表菜单显示「登录」入口，手动登录后自动存取 Cookie |
| `loginUi` | 表单登录数组（RowUi，也接受 JSON 字符串）；声明非空数组时须实现顶层 `login()` 函数 |
| `exploreUrl` | 发现分类，首选数组 `[{ title, url?, style? }]`（省略 `url` 渲染为分区标题，可带 `style` 网格样式），也接受 `名称::url` 文本或 JSON 数组文本；非空时须实现 `explore(url, page)` |
| `concurrentRate` | 并发限制，写法同规则书源 |
| `enabledCookieJar` | 是否启用独立 CookieJar |
| `jsLib` | 共享给本源各函数调用的公共 JS 库文本 |

### 声明与继承边界

* **顶层作用域限制**：导入与校验预览阶段会执行脚本顶层代码，此时**不注入** `java`、`source`、`cookie`、`cache` 及 `CryptoJS`，禁止在顶层直接发起网络请求或 IO 调用。
* **空数组语义**：`exploreUrl` 或 `loginUi` 传入空数组 `[]` 时视为未声明，不会触发配对函数校验；非空数组每项必须含非空 `title`（`exploreUrl`）或 `name`（`loginUi`）。
* **声明式字段剥离**：`mainJs`、`ruleSearch`、`ruleExplore`、`ruleBookInfo`、`ruleToc`、`ruleContent`、`ruleReview` 若误写在 `config` 中会被自动剥离。
* **用户态继承**：`enabled`、`customOrder`、`weight`、`respondTime` 等用户态与统计字段不受脚本控制，保存时自动继承库内已有记录。

## 必备与可选函数

### 必备与配对规则

* **常规书源（文本 / 音频 / 图片）**：必须实现 `search(key, page)`、`getChapters(book)`、`getContent(chapter, book, nextChapterUrl)`，缺一在导入或保存时报错。
* **文件源（`bookSourceType: 3`）**：必须实现 `search(key, page)` 与 `getBookInfo(book)`，详情页按 `downloadUrls` 弹出下载列表，不走目录与正文函数（`getChapters` / `getContent` 可省略）。
* **可选与成对约束**：
  * `getBookInfo(book)` 对常规书源可选，未实现时沿用搜索阶段字段；
  * `exploreUrl` 非空时必须实现 `explore(url, page)`；
  * `config.loginUi` 非空时必须实现 `login()`；
  * 动态登录 UI v2 中 `loginUi(state)` 与 `loginAction(action, state, form)` 必须成对出现；
  * 段评 `getReviewSummary` 与 `getReviewDetail` 必须成对出现。

### 全阶段函数签名

| 函数 | 阶段 | 入参说明与职责 |
|---|---|---|
| `search(key, page)` | 搜索（必填） | `key` 为搜索词、`page` 从 `1` 起；返回书籍数组（或 JSON 字符串） |
| `explore(url, page)` | 发现（按需必填） | `url` 原样传入分类项地址、`page` 从 `1` 起；返回结构同 `search` |
| `getBookInfo(book)` | 详情（文件源必填） | `book` 含搜索阶段字段；返回需补全/覆写的字段对象 |
| `getChapters(book)` | 目录（常规源必填） | 返回章节数组；`book.tocUrl` 未填时自动回退为 `book.bookUrl` |
| `getContent(chapter, book, nextChapterUrl)` | 正文（常规源必填） | 返回正文文本；音频/图片源按协议返回音频地址或 `<img>` HTML |
| `login()` | 表单登录（按需必填） | 提交 `config.loginUi` 表单时触发，用 `source.getLoginInfo()` 读表单；`throw` 即失败提示 |
| `loginUi(state)` / `loginAction(action, state, form)` | 动态登录 UI v2 | 与 `config.loginUi` 互斥，按状态机渲染多步登录表单与动作 |
| `getReviewSummary(chapter, book)` / `getReviewDetail(chapter, book, paraIndex, paraData, page)` | 段评（成对启用） | 分别提供章节段落评论计数与单段评论分页列表 |
| `callBackJs` | 交互回调（可选） | 在 `config.eventListener` 启用后监听阅读/详情交互事件 |

## 返回值契约

所有返回数组或对象的函数，直接 `return` JS 对象/数组与 `return JSON.stringify(...)` 等价（正文 `getContent` 直接返回字符串）。

* **书籍列表（`search` / `explore`）**：
  * 必填 `name` 与 `bookUrl`（缺一仅丢弃该条目，不影响其余项）；
  * 常用可选：`author`、`coverUrl`、`intro`、`kind`、`wordCount`（字符串）、`latestChapterTitle`、`tocUrl`、`type`；
  * `origin`、`originName`、`originOrder` 由应用注入，无需也不能覆盖。
* **详情（`getBookInfo`）**：
  * 仅白名单字段生效：`name`、`author`、`intro`、`coverUrl`、`kind`、`wordCount`、`latestChapterTitle`、`tocUrl`、`variable`、`type`、`downloadUrls`；其余键（含 `bookUrl` 与用户阅读状态字段）一律忽略；
  * 未返回 `tocUrl` 时回退使用 `book.bookUrl`；
  * `variable` 必须是 **JSON 字符串**（如 `"{\"k\":\"v\"}"`），直接写对象字面量会被忽略并记录调试日志；
  * `downloadUrls` 为字符串数组（相对地址按 `book.bookUrl` 补全），文件源必填。
* **目录（`getChapters`）**：
  * 必填 `title` 与 `url`（缺一丢弃）；可选 `isVolume`、`isVip`、`isPay`、`tag`、`updateTime`、`wordCount`、`resourceUrl`；
  * 相对 `url` 会按 `book.tocUrl` 自动补全为绝对地址；
  * **分卷占位行**：设置 `isVolume: true` 且 `url == title`，引擎会保留原值并在打开时展示居中的卷名分隔页，不请求正文。
* **正文（`getContent`）**：
  * 阅读器按纯文本分段排版并渲染内嵌 `<img src>`，可用 `\n` 拼接段落，或用 `java.htmlFormat(html, chapter.url)` 清洗正文节点 HTML（保留 `<img>` 并补全相对地址）。
* **`type` 位值覆写**：`search` 与 `getBookInfo` 均支持返回 `type` 覆盖 `BookType`：文本=`8`、音频=`32`、图片=`64`、只提供下载=`128`；缺省或非法时回退使用 `bookSourceType` 的默认换算值。

## 登录（WebView / 表单 / 动态 UI v2）

三种登录模式各自独立（动态 UI 与表单二选一；表单/动态 UI 与 `loginUrl` 同时存在时优先使用表单界面）：

### 1. WebView 登录

在 `config.loginUrl` 填写登录页 URL。用户在内置网页手动完成后，Cookie 会自动保存并在后续请求中自动携带。

### 2. 表单登录

配置 `config.loginUi` 并实现顶层 `login()` 函数：

```javascript
const config = {
  // ...
  loginUi: [
    { name: "账号", type: "text" },
    { name: "密码", type: "password" },
    { name: "发送验证码", type: "button", action: "sendCaptcha(result)" },
  ],
};

function login() {
  const info = JSON.parse(source.getLoginInfo()); // {"账号":"...","密码":"..."}
  const resp = java.post(`${config.bookSourceUrl}/api/login`, JSON.stringify(info), {});
  if (!String(resp.body()).includes("ok")) throw "账号或密码错误";
  source.putLoginHeader(JSON.stringify({ Cookie: String(cookie.getCookie(baseUrl)) }));
}

function sendCaptcha(result) {
  // 按钮 action 在脚本作用域执行，可调顶层函数；result 为当前表单对象
  java.ajax(`${config.bookSourceUrl}/api/captcha?phone=${result["账号"]}`);
}
```

* **提交流程**：点「确定」→ 表单数据 AES 加密保存 → 调用 `login()`；`throw` 的字符串作为错误提示弹出，未抛异常即成功。表单全空点「确定」会清除已存登录信息。
* **`loginUi` 项规范**：`name` 必填（兼作输入标签与数据键）；`type` 支持 `text` / `password` / `button`；`button` 项的 `action` 为 JS 表达式（注入 `result` 表示当前表单）或直接填 `http(s)` 地址打开浏览器。
* **凭据 API**（登录与普通阶段函数均可调用）：`source.getLoginInfo()` / `source.getLoginInfoMap()`、`source.putLoginHeader(headerJson)`（含 `Cookie` 键时同步写入 CookieStore）、`source.getLoginHeaderMap()`、`source.removeLoginHeader()`。
* **`loginCheckJs` 不适用**：JS 书源的请求由脚本自行发出，登录态失效时由脚本在函数内自行检测处理（重登或 `throw` 提示）。

### 3. 动态登录 UI（v2）

顶层声明 `loginUi(state)` 与 `loginAction(action, state, form)` 即自动启用（保存时自动标记 `{"version": 2}`），适合短信验证码与多步状态流：

```javascript
function loginUi(state) {
  if (!state.step) {
    return {
      rows: [
        { key: "phone", name: "手机号", type: "text" },
        { name: "发送验证码", type: "button", action: "sendCode", countdown: 60 },
      ],
    };
  }
  return {
    rows: [
      { name: `验证码已发送至 ${state.phone}`, type: "label" },
      { key: "code", name: "验证码", type: "text" },
      { name: "重新发送", type: "button", action: "sendCode", countdown: 60 },
      { name: "登录", type: "button", action: "verify" },
    ],
  };
}

function loginAction(action, state, form) {
  if (action === "sendCode") {
    const r = JSON.parse(java.ajax(`${config.bookSourceUrl}/sms?phone=${form.phone}`));
    if (!r.ok) return { error: { phone: r.msg || "发送失败" } };
    return { state: { step: "code", phone: form.phone } };
  }
  if (action === "verify") {
    const r = JSON.parse(
      java.ajax(`${config.bookSourceUrl}/verify?phone=${state.phone}&code=${form.code}`),
    );
    if (!r.ok) return { error: { code: r.msg || "验证码错误" } };
    source.putLoginHeader(JSON.stringify({ Authorization: `Bearer ${r.token}` }));
    return { login: { phone: state.phone }, close: true };
  }
}
```

* **控制流**：首次打开 `state` 为 `{}`，调用 `loginUi(state)` 渲染 `{ rows: [...] }`；按钮触发 `loginAction(action, state, form)` 并按返回命令更新界面或凭据。`loginUi` 只负责描述 UI，网络与存储放在 `loginAction` 中。
* **行类型（`rows`）**：

| type | 字段说明 | 说明 |
|---|---|---|
| `text` | `name` 必填；数据行需 `key`；可选 `hint` / `value` | 单行输入框（`name` 为标签，`hint` 为占位文本） |
| `password` | 同 `text` | 密码输入框，带明文切换 |
| `label` | `name` | 只读提示文字 |
| `select` | `name`、`options`；数据行需 `key` | 点击弹出单选框，结果为选中字符串 |
| `button` | `name`、`action` 必填；可选 `countdown`（秒） | 点击派发 `action`；无 `error` 返回时启动跨重渲染倒计时 |
| `toggle` | `name` 必填；数据行需 `key`；可选 `value`、`action` | 开关（值与 `value` 均为字符串 `"true"`/`"false"`，非布尔）；配 `action` 时切换即派发 |

* **`key` 与回填规则**：仅当前页带 `key` 的输入类行会进入 `form`（`{ key: 当前值 }`）；切页后跨步所需数据应存入 `state`。回填优先级：`value` 属性 > 本次弹窗已输入 > 已存登录信息同 `key` 值（`value: ""` 强制清空）。
* **命令对象**（仅以下 4 个键生效，返回空对象 `{}` 表示纯副作用，抛异常弹窗提示）：

| 键 | 行为 |
|---|---|
| `state`（对象） | 整体替换状态并重渲染界面 |
| `error`（`{ key: 消息 }`） | `key` 匹配输入行显示字段红字，不匹配（如 `_form`）则 Toast 提示 |
| `login`（对象） | 整体覆盖 AES 登录信息（后续认证头仍需调用 `source.putLoginHeader(json)`） |
| `close: true` | 关闭登录弹窗（与 `state` 同返时只关窗） |

* **特殊交互与菜单**：弹窗中可调用 `java.toast(msg)`、`java.startBrowser(url, title)`、`java.getVerificationCode(imageUrl)`；v2 弹窗无「确定」按钮，工具栏提供「清除登录信息」同时清空登录信息与登录头。

## 段评

段评由一对顶层函数承载——须同时声明才启用，缺一在导入或保存时报错：

```javascript
function getReviewSummary(chapter, book) {
  const json = JSON.parse(java.ajax(`${config.bookSourceUrl}/review/summary?cid=${chapter.url}`));
  // paraIndex: 1-based 段落序号；count: 评论数（<=0 不显示图标）；paraData: 可选，透传给 detail
  return json.map((it) => ({
    paraIndex: it.para,
    count: it.num,
    paraData: it.token,
  }));
}

function getReviewDetail(chapter, book, paraIndex, paraData, page) {
  const json = JSON.parse(
    java.ajax(`${config.bookSourceUrl}/review/detail?para=${paraIndex}&data=${paraData}&page=${page}`),
  );
  const items = json.list.map((it) => ({
    content: it.text, // 必填，缺失条目会被丢弃
    id: it.id, // 建议提供，翻页时用于去重
    name: it.user,
    avatar: it.head,
    badge: it.tag,
    replies: (it.reply || []).map((r) => ({ content: r.text, name: r.user, id: r.id })),
  }));
  return { items, nextPageUrl: page < json.totalPage ? "more" : null };
}
```

* **`getReviewSummary(chapter, book)`**：章节加载后调用一次，返回 `[{ paraIndex, count, paraData? }]`。`paraIndex` 从 `1` 开始；`count <= 0` 的项会被忽略；`paraData` 省略时默认透传 `paraIndex` 的字符串形式。
* **`getReviewDetail(chapter, book, paraIndex, paraData, page)`**：点击段落评论时调用，返回 `{ items, nextPageUrl? }`。`items` 每项仅 `content` 必填；`replies` 支持嵌套回复（UI 最多展示两层，更深层级平铺）。
* **翻页与错误**：`nextPageUrl` 非空即允许继续翻页（翻页时由引擎递增 `page` 后再调一次，不会把 `nextPageUrl` 回传给函数）；严重错误可用 `throw "错误信息"` 弹窗提示，无评论直接返回空数组或空 `items`。

## 运行环境与语法边界

* **可用绑定**：阶段函数运行在独立隔离作用域内，可直接访问 `java`（`java.ajax`/`java.get`/`java.post`/`java.head`/`java.wasm`/`java.showBrowser`/`java.log` 等）、`source`、`cookie`、`cache`、`baseUrl`、`CryptoJS`，且各函数形参（`key`、`page`、`book`、`chapter`、`nextChapterUrl` 等）同时注入同名绑定；`jsLib` 中定义的辅助函数如需这些参数须显式传参。
* **Java 字符串互操作**：`key` 等裸参数是原生 JS 字符串；`book.bookUrl`、`chapter.url`、Jsoup `.text()` / `.attr()`、`java.ajax()` 等返回值为 Java 包装字符串（`typeof` 为 `"object"`、空串在布尔判断中为真值、正则 `replace` 可能报重载不明确）。用作 JS 正则、判空或 `===` 比较前，请先用 `String(val)` 转换。
* **并发与持久化**：并发由协程层调度，函数按同步写法编写即可；同一书源的多个函数可能并发执行，切勿在顶层可变变量中保存跨调用状态——跨请求缓存请用 `cache.put/get` 或 `source.setVariable/getVariable`。
* **ES6+ 语法边界**：基于 Rhino（`htmlunit-core-js`），支持 `let`/`const`、箭头函数、模板字符串、`for-of`、解构与剩余解构、`默认参数`/`剩余参数`、数组/对象字面量展开（`[...arr]`/`{...obj}`）、可选链 `?.`、空值合并 `??`；**不支持** `class`、`async`/`await`、`Promise`（无事件循环）、函数调用展开 `f(...arr)` 与 `import`/`export`。

## 最小示例

```javascript
const config = {
  bookSourceName: "示例 JS 源",
  bookSourceUrl: "https://example.com",
  bookSourceType: 0,
};

function search(key, page) {
  const html = java.ajax(`https://example.com/search?q=${encodeURIComponent(key)}&p=${page}`);
  // 解析 HTML 并返回数组
  return [
    {
      name: "示例书名",
      author: "示例作者",
      bookUrl: "https://example.com/book/1",
    },
  ];
}

function getBookInfo(book) {
  return {
    intro: "书籍简介",
    tocUrl: book.bookUrl,
  };
}

function getChapters(book) {
  return [
    { title: "第一章 初遇", url: "https://example.com/book/1/1" },
  ];
}

function getContent(chapter, book, nextChapterUrl) {
  const html = java.ajax(chapter.url);
  return java.getString("#content@text", html);
}
```

## 调试、导入与分享

* **编辑器与调试**：在「JS 源编辑器」工具栏点击「调试」或「登录」时，会先校验并静默保存脚本，再按库内版本执行；离开编辑器若有未保存改动会弹出确认框。
* **调试源码位**：搜索/发现返回值写入调试源码 `10`，详情写入 `20`，目录写入 `30`，正文写入 `40`，方便对照转换前后的结构。
* **导入与分享**：支持剪贴板粘贴、本地/系统文件管理器打开 `.js` 文件、网络 URL 直链导入。在书源管理单选 JS 源或编辑器内点击分享可产出 `.js` 原文；多选或与规则书源混选时打包为 JSON 容器。
* **完整扩展 API**：`java.*`、`cache`、`cookie`、`CryptoJS` 与网络请求参数详表请查阅帮助文档「JS 帮助」（`jsHelp`）。

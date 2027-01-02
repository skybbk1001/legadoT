# js变量和函数

> 阅读使用 htmlunit-core-js 作为 JavaScript 引擎（支持 ES6+ 语法），以便[调用Java类和方法](https://m.jb51.net/article/92138.htm)，查看[ECMAScript兼容性表格](https://mozilla.github.io/rhino/compat/engines.html)。JS 书源的 `config` 配置、必备函数与登录/段评规范请另见「JS 书源规范」（`jsSourceHelp`）。
> [Rhino运行时](https://github.com/HtmlUnit/htmlunit-core-js/blob/master/src/repackaged-rhino/java/org/htmlunit/corejs/javascript/ScriptRuntime.java)懒加载导入 Java 类和方法

| 构造函数     | 函数                      | 对象                    | 调用类                                                                                                                                                              | 简要说明                     |
| ------------ | ------------------------- | ----------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------- |
| JavaImporter | importClass importPackage |                         | [ImporterTopLevel](https://github.com/HtmlUnit/htmlunit-core-js/blob/master/src/repackaged-rhino/java/org/htmlunit/corejs/javascript/ImporterTopLevel.java)         | 导入Java类到JavaScript       |
|              | getClass                  | Packages java javax ... | [NativeJavaTopPackage](https://github.com/HtmlUnit/htmlunit-core-js/blob/master/src/repackaged-rhino/java/org/htmlunit/corejs/javascript/NativeJavaTopPackage.java) | 默认导入JavaScript中的Java类 |
| JavaAdapter  |                           |                         | [JavaAdapter](https://github.com/HtmlUnit/htmlunit-core-js/blob/master/src/repackaged-rhino/java/org/htmlunit/corejs/javascript/JavaAdapter.java)                   | 继承Java类                   |

> 注意 `java` 变量的指向已被阅读修改，如需调用 `java.*` 下的包，请使用 `Packages.java.*`

> 在书源规则中使用 `@js`/`<js>`/`{{}}` 时，可调用阅读内置的部分 Java 类和方法

> 注意：为了安全，阅读会屏蔽部分 Java 类调用，见[RhinoClassShutter](https://github.com/skybbk1001/legadoT/blob/master/modules/rhino/src/commonMain/kotlin/com/script/rhino/RhinoClassShutter.kt)

> 不同书源规则中可调用的 Java 类和方法可能不同

| 变量名         | 调用类                                                                                                                 |
| -------------- | ---------------------------------------------------------------------------------------------------------------------- |
| java           | 当前类                                                                                                                 |
| baseUrl        | 当前 url（String）                                                                                                     |
| result         | 上一步的结果                                                                                                           |
| book           | [书籍类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/data/entities/Book.kt)           |
| rssArticle     | [Article类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/data/entities/RssArticle.kt)  |
| chapter        | [章节类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/data/entities/BookChapter.kt)    |
| source         | [基础书源类](https://github.com/skybbk1001/legadoT/blob/master/app/src/main/java/io/legado/app/data/entities/BaseSource.kt) |
| cookie         | [cookie操作类](https://github.com/skybbk1001/legadoT/blob/master/app/src/main/java/io/legado/app/help/http/CookieStore.kt)  |
| cache          | [缓存操作类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/help/CacheManager.kt)        |
| title          | 当前章节标题（String）                                                                                                 |
| src            | 请求返回的源码                                                                                                         |
| nextChapterUrl | 下一章节 url                                                                                                           |

## 当前类对象可使用的部分方法

### [RssJsExtensions](https://github.com/skybbk1001/legadoT/blob/master/app/src/main/java/io/legado/app/ui/rss/read/RssJsExtensions.kt)

> 只能在订阅源 `shouldOverrideUrlLoading` 规则中使用：绑定 `url` 变量，`js` 返回 `true` 拦截跳转，可通过 js 打开 url  
> 该规则不能执行耗时操作  
> 讨论参考：https://github.com/gedoor/legado/discussions/3259

- 调用阅读搜索

```js
java.searchBook(bookName: String)
```

- 添加书架

```js
java.addBook(bookUrl: String)
```

- 订阅阅读页中的跳转调度

以下方法绑定于订阅阅读页的 `shouldOverrideUrlLoading` 规则。书源交互回调和登录 UI 使用同名方法，`name` 与参数含义一致，见下一节。

```js
java.open(name: String, url?: String, title?: String, origin?: String)
// name: login=源登录页 rss=订阅阅读页 sort=订阅分类页 search=书籍搜索 explore=发现结果页
// url: rss=文章链接(空则开列表/单页源) sort=分类链接(空则开完整分类列表) explore=发现地址
// title: 页面标题; search 时为搜索词; sort 时为分类标签名
// origin: 指定目标源(书源url/订阅源url), 缺省当前源
java.open("login")                                  // 当前源登录页
java.open("rss", "https://example.com/a/1", "文章") // 打开文章
java.open("sort", "https://example.com/list/1", "书单") // 打开指定分类
java.open("search", null, "关键词")                 // 按关键词搜书
java.open("explore", exploreUrl, "分类名", source.getKey()) // 打开发现结果页, 指定书源url
```

- `sort` 的 `url` 可传 `{"标题":"链接"}` 形式的 JSON 同时打开多个分类；`url` 为空则展示该订阅源的完整分类列表。两种情况下都会沿用目标订阅源的请求头、Cookie 与解析规则。

### 交互回调与登录 UI 的页面跳转

书源交互事件的 `callBackJs`、v1 登录 UI（动态渲染、按钮 action、最终 `login()`）及 v2 的 `loginUi` / `loginAction` 使用页面绑定的 `java` 扩展。`source` 仍代表源对象，可继续调用 `source.getLoginInfo()`、`source.putLoginHeader()` 等源方法。

```js
java.open("login"); // 当前源登录页
java.open("search", null, "关键词");
java.open("explore", "https://book.example/hot", "热门", "https://book.example");
// 第四参必须是已导入订阅源的 sourceUrl，不是它的显示名称
java.open("rss", "https://news.example/article/1", "文章标题", "https://rss.example/source");
// url 为空：普通订阅源打开分类列表；单页源按其配置打开内容/外部地址
java.open("rss", null, null, "https://rss.example/source");
// 打开指定分类, 分类名作为标签/标题
java.open("sort", "https://news.example/list/1", "书单", "https://rss.example/source");
// sort 的 url 也可传 {"标题":"链接"} 形式的 JSON 同时打开多个分类
java.open("sort", '{"书单":"https://news.example/list/1"}', null, "https://rss.example/source");
// sort 的 url 为空时展示完整分类列表
java.open("sort", null, null, "https://rss.example/source");
```

- 此上下文支持 `login` / `rss` / `sort` / `search` / `explore`。`sort` 打开订阅源分类页：`url` 为分类链接（空则展示完整分类列表），`title` 为分类标签名，也可用 `{"标题":"链接"}` 形式的 JSON 一次打开多个分类。传入其它 `name` 时会提示「不支持的页面类型」并写入日志，不再静默忽略。
- 从书源跳到订阅源时必须传第四参；只有当前源本来就是订阅源时，RSS 的目标源才可省略。源必须已导入，方法不会自动下载或创建订阅源。
- RSS 阅读沿用目标订阅源的请求头、Cookie 配置及正文规则。显式文章链接可进入未缓存文章的加载链路，已有文章不会被空记录覆盖；网站能否登录和解析正文仍取决于源规则。
- 导航是异步操作，只在发起调用的原页面仍可交互时执行；原页面已退出、停止或保存状态时可能不跳转，不会借用其它前台页面。
- 通知类回调不注入页面导航扩展，仍保留 `java=source`；后台通知事件不能依赖 `java.open`。

### [AnalyzeUrl](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/model/analyzeRule/AnalyzeUrl.kt) 部分函数

> js 中通过 java. 调用，只在 `登录检查JS` 规则中有效

```js
initUrl() //重新解析url,可以用于登录检测js登录后重新解析url重新访问
getHeaderMap().putAll(source.getHeaderMap(true)) //重新设置登录头
getStrResponse(jsStr: String? = null, sourceRegex: String? = null)
// 返回访问结果(文本类型),书源内部重新登录后可调用此方法重新返回结果
getResponse(): Response
// 返回访问结果;网络朗读引擎采用这个,调用登录后再调用此方法可以重新访问,参考阿里云登录检测
```

### [AnalyzeRule](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/model/analyzeRule/AnalyzeRule.kt) 部分函数

- 获取文本/文本列表

  `mContent`：待解析内容，默认为当前页面；`isUrl`：内容是否为链接，默认为 `false`

```js
java.getString(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
java.getStringList(ruleStr: String?, mContent: Any? = null, isUrl: Boolean = false)
```

- 设置解析内容

```js
java.setContent(content: Any?, baseUrl: String? = null)
```

- 获取Element/Element列表

  如果要改变解析源代码，请先使用`java.setContent`

```js
java.getElement(ruleStr: String)
java.getElements(ruleStr: String)
```

- 重新搜索书籍/重新获取目录url

  只能在刷新目录之前使用,有些书源书籍地址和目录url会变

```js
java.reGetBook();
java.refreshTocUrl();
```

- 变量存取

```js
java.get(key);
java.put(key, value);
```

- 并发合并(single-flight)

  同一 name 并发时只有一个线程跑 action，其余等它完成后跳过、自行读结果；action 失败由下个线程重试；等待超过 timeoutMs（默认 15000）抛异常。
  jsLib 里的函数如需调用 java/source 等对象需绑定 this：fn.bind(this)。

```js
java.singleFlight(name: String, action: Function, timeoutMs: Long = 15000)
```

- 互斥锁(串行化)

  同一 name 并发时逐个排队、每个都执行（与 single-flight 跳过相反），把整段读-改-写包进 action 避免并发丢失更新；超时与 this 绑定规则同 single-flight。

```js
java.lock(name: String, action: Function, timeoutMs: Long = 15000)
```

- 轮询计数器

  进程内原子自增计数器，返回非负序号，同 name 跨线程/执行共享；重启归零。

```js
java.tick(name: String): Int
```

### [js 扩展类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/help/JsExtensions.kt) 部分函数

- 链接解析[JsURL](https://github.com/skybbk1001/legadoT/blob/master/app/src/main/java/io/legado/app/utils/JsURL.kt)

```js
java.toURL(url): JsURL
java.toURL(url, baseUrl): JsURL
```

- 获取SystemWebView User-Agent

```js
java.getWebViewUA(): String
```

- 网络请求

```js
java.ajax(urlStr): String
java.ajaxAll(urlList: Array<String>): Array<StrResponse>
//返回StrResponse 方法body() code() message() headers() raw() toString()
java.connect(urlStr): StrResponse

java.post(url: String, body: String, headerMap: Map<String, String>): Connection.Response
java.post(url: String, body: String, headerJson: String?): Connection.Response

java.get(url: String, headerMap: Map<String, String>): Connection.Response
java.get(url: String, headerJson: String?): Connection.Response

java.head(url: String, headerMap: Map<String, String>): Connection.Response
java.head(url: String, headerJson: String?): Connection.Response

// 使用webView访问网络
// @param html 直接用webView载入的html, 如果html为空直接访问url
// @param url html内如果有相对路径的资源不传入url访问不了
// @param js 用来取返回值的js语句, 没有就返回整个源代码
// @return 返回js获取的内容
java.webView(html: String?, url: String?, js: String?): String?

// 使用webView获取跳转url
java.webViewGetOverrideUrl(html: String?, url: String?, js: String?, overrideUrlRegex: String): String?

// 使用webView获取资源url
java.webViewGetSource(html: String?, url: String?, js: String?, sourceRegex: String): String?

// 使用内置浏览器打开链接，可用于获取验证码 手动验证网站防爬
// @param url 要打开的链接
// @param title 浏览器的标题
java.startBrowser(url: String, title: String)

// 使用内置浏览器打开链接，并等待网页结果 .body()获取网页内容
java.startBrowserAwait(url: String, title: String, refetchAfterSuccess: Boolean? = true): StrResponse
```

- 调试

```js
java.log(msg)
java.logType(var)
```

- 获取用户输入的验证码

```js
java.getVerificationCode(imageUrl);
```

- 弹窗提示

```js
java.longToast(msg: Any?)
java.toast(msg: Any?)
```

- 从网络（由 java.cacheFile 实现）或本地读取 JavaScript 文件；读取后不自动执行，需手动 `eval(String(...))` 导入上下文

```js
java.importScript(url);
//相对路径支持android/data/{package}/cache
java.importScript(relativePath);
java.importScript(absolutePath);
```

- 缓存网络文件

```js
// 获取（缓存网络文件，返回文件路径）
java.cacheFile(url);
java.cacheFile(url, saveTime);
// 执行内容
eval(String(java.cacheFile(url)));
// 使缓存失效
cache.delete(java.md5Encode16(url));
```

- 获取网络压缩文件内指定路径的数据（* 可替换为 Zip/Rar/7Z）

```js
java.get*StringContent(url: String, path: String): String

java.get*StringContent(url: String, path: String, charsetName: String): String

java.get*ByteArrayContent(url: String, path: String): ByteArray?

```

- URI编码

```js
java.encodeURI(str: String) //默认enc="UTF-8"
java.encodeURI(str: String, enc: String)
```

- base64

  flags参数可省略，默认Base64.NO_WRAP，查看[flags参数说明](https://blog.csdn.net/zcmain/article/details/97051870)

```js
java.base64Decode(str: String)
java.base64Decode(str: String, charset: String)
java.base64DecodeToByteArray(str: String, flags: Int)
java.base64Encode(str: String, flags: Int)
```

- ByteArray

```js
Str转Bytes
java.strToBytes(str: String)
java.strToBytes(str: String, charset: String)
Bytes转Str
java.bytesToStr(bytes: ByteArray)
java.bytesToStr(bytes: ByteArray, charset: String)
```

- Hex

```js
HexString 解码为字节数组
java.hexDecodeToByteArray(hex: String)
hexString 解码为utf8String
java.hexDecodeToString(hex: String)
utf8 编码为hexString
java.hexEncodeToString(utf8: String)
```

- 标识id

```js
java.randomUUID();
java.androidId();
```

- 繁简转换

```js
将文本转换为简体
java.t2s(text: String): String
将文本转换为繁体
java.s2t(text: String): String
```

- 时间格式化

```js
java.timeFormatUTC(time: Long, format: String, sh: Int): String?
java.timeFormat(time: Long): String
```

- html格式化

```js
java.htmlFormat(str: String): String
```

- 文件

  所有对于文件的读写删操作都是相对路径,只能操作阅读缓存/android/data/{package}/cache/内的文件

```js
//文件下载 url用于生成文件名，返回文件路径
java.downloadFile(url: String): String
//文件解压,zipPath为压缩文件路径，返回解压路径
java.unArchiveFile(zipPath: String): String
java.unzipFile(zipPath: String): String
java.unrarFile(zipPath: String): String
java.un7zFile(zipPath: String): String
//文件夹内所有文件读取
java.getTxtInFolder(unzipPath: String): String
//读取文本文件
java.readTxtFile(path: String): String
//删除文件
java.deleteFile(path: String)
```

### [WebAssembly（实验性）](https://github.com/skybbk1001/legadoT/blob/master/app/src/main/java/io/legado/app/help/wasm/WasmJsApi.kt)

> 书源 JS 可通过内置 WAMR Fast Interpreter（`java.wasm`）调用受限 WASM 导出函数。WASM 模块不提供 WASI、文件/网络/环境变量或任何 Java 宿主导入，仅能通过下方数值与线性内存 API 交换数据。模块实例与线性内存按单次 JS 请求隔离，请求结束自动关闭，也可随时调用 `close()` 提前释放。

```js
// 1) 从应用缓存目录加载（仅允许 android/data/{package}/cache/ 内相对路径，禁止 .. 越界）
var wasmPath = java.downloadFile("https://example.com/algorithm.wasm");
var wasmModule = java.wasm.load(wasmPath);

// 2) 也可从内联数据加载：loadBase64(标准 Base64，不含换行/空白) 或 loadBytes(ByteArray)
var inlineByB64 = java.wasm.loadBase64(cleanStandardBase64);
var binary = java.base64DecodeToByteArray(base64Text);
var inlineByBytes = java.wasm.loadBytes(binary);

// 低层标量调用
var sum32 = wasmModule.callI32("add", 20, 22);                         // (i32, i32) -> i32
var sum64 = wasmModule.callI64("add64", "9007199254740997", "2");      // (i64, i64) -> i64（返回十进制字符串）
var f32 = wasmModule.callF32("addf32", 1.5, 2.5);                      // (f32, f32) -> f32
var f64 = wasmModule.callF64("calc", 1.25, 2.0);                       // (f64, f64) -> f64
wasmModule.callVoid("reset");                                          // (...) -> void

// 导出查询与线性内存读写
var exports = wasmModule.exports();                                    // 仅返回函数导出名数组
var byteCount = wasmModule.memorySize();                               // 当前线性内存字节数
var written = wasmModule.writeUtf8(256, "hello");                      // 返回写入字节数
var text = wasmModule.readUtf8(256, written);
wasmModule.writeBytes(512, java.strToBytes("abc"));                    // 返回写入字节数
var raw = wasmModule.readBytes(512, 3);                                // 返回 ByteArray

// 高层字节 / 字符串 / JSON ABI
var outBytes = wasmModule.callBytes("transform", java.strToBytes("data"));
var outText = wasmModule.callString("transform", "书源输入");
var outObj = wasmModule.callJson("transform_json", { query: "book" }); // Gson 反序列化结果
// 如需原生 JS 对象，可用 JSON.parse(wasmModule.callString("transform_json", JSON.stringify({ query: "book" })))

wasmModule.close();
```

- **低层调用规则**：`callI32` / `callI64` / `callF32` / `callF64` / `callVoid(name, ...args)` 每次最多传 16 个参数，且参数个数与 WASM 导出签名必须完全匹配。
  - `callI32` / `callI64` / `callF32` / `callF64` 会把全部参数按各自标量类型校验转换：`callI32` 要求 32 位有符号整数；`callI64` 接受十进制字符串或 JS 安全整数（`|n| <= 9007199254740991`），返回值始终为十进制字符串，避免 JavaScript 53 位精度丢失。
  - `callVoid` 按实参映射类型（32 位整数→`i32`，其余浮点数→`f64`，十进制字符串→`i64`）；若函数带返回值且参数类型混合，推荐改用线性内存或高层字节 ABI。
  - `readBytes(offset, length)`、`writeBytes(offset, bytes)`、`readUtf8(offset, length)`、`writeUtf8(offset, text)` 均做线性内存越界检查；`writeBytes` / `writeUtf8` 返回实际写入字节数；`readUtf8` 使用严格 UTF-8 解码。`exports()` 仅返回函数类型的导出名。
- **高层字节 ABI**：模块需导出 `alloc(i32)->i32`、`dealloc(i32)->void` 及业务函数 `(inputPtr:i32, inputLen:i32)->i64`；业务返回值按位打包为 `((outputPtr as u32) << 32) | (outputLen as u32)`。
  - 非空输入时 `alloc` 必须返回大于 `0` 的合法偏移（返回 `0` 或负数会被拒绝）。运行时先分配并写入输入、调用业务函数、校验边界并读取输出，最后在 `finally` 中调用 `dealloc(inputPtr)`；若 `outputPtr != inputPtr` 也会调用 `dealloc(outputPtr)`。
  - 输入与输出上限均为 8 MiB，模块必须确保返回区间落在当前线性内存范围内。`callBytes` 返回 `ByteArray`；`callString` 使用严格 UTF-8；`callJson` 经 Gson 序列化入参并反序列化返回值为 Java Map/List/基础类型（如需原生 JS 对象请配合 `JSON.parse(wasmModule.callString(...))`）。
- **Rust (`wasm32-unknown-unknown`) 最小示例**（演示同一 ABI，实际算法应按需检查容量并管理内存分配）：

```rust
use core::ptr;
#[no_mangle] pub extern "C" fn alloc(_len: i32) -> i32 { 1024 }
#[no_mangle] pub extern "C" fn dealloc(_ptr: i32) {}
#[no_mangle] pub unsafe extern "C" fn echo_pair(ptr_in: i32, len: i32) -> i64 {
    let out = 4096i32;
    ptr::copy((ptr_in as u32 as usize) as *const u8, out as *mut u8, len as usize);
    ((out as u64) << 32 | len as u32 as u64) as i64
}
```

```sh
rustc --target wasm32-unknown-unknown --crate-type cdylib -C opt-level=z -C panic=abort echo.rs -o echo.wasm
```

- **沙箱与资源限制**：
  - 模块体积限制为 1 字节～4 MiB（仅支持 WASM v1）；最多声明 1 个非共享 32-bit 线性内存，最大 128 页（8 MiB，含 `memory.grow`）；最多声明 1 个 table 且必须显式声明不超过 4096 项的上限；调用栈 96 KiB，WAMR host-managed heap 为 0。
  - 禁止包含 imports、`start` section、WASI，以及隐式初始化导出（`__post_instantiate`、`__wasm_call_ctors`、`_initialize`）。
  - 单次调用默认最多执行 50,000,000 条指令且墙钟超时 2 秒；触发超时或协程取消后会终止该实例，使其不可再复用（需重新加载）。
  - 每个 JS 请求最多同时持有 16 个实例，全进程上限 16 个活跃实例（线性内存最坏总占用不超过 128 MiB）；底层按内容 SHA-256 + 长度缓存最多 8 个已解析不可变模块（总计 16 MiB），各实例与线性内存严格隔离。
  - 安全建议：仅加载可信来源的算法模块，远程下载 `.wasm` 时请自行校验来源或 SHA-256 哈希。

### [js加解密类](https://github.com/skybbk1001/legadoT/blob/master/shared/src/commonMain/kotlin/io/legado/app/help/JsEncodeUtils.kt) 部分函数

> 规则中可直接使用 `CryptoJS`（如 `CryptoJS.MD5(...)`），也可按下方方法使用 `java.*` 加解密函数。

> 提供在 JavaScript 环境中快捷调用加解密算法的函数，底层使用 Android/JDK 原生加密能力。

> 注意：参数不是 UTF-8 字符串时，可先调用 `java.hexDecodeToByteArray`/`java.base64DecodeToByteArray` 转成 ByteArray

- 对称加密

  输入参数key iv 支持ByteArray|**Utf8String**

```js
// 创建Cipher
java.createSymmetricCrypto(transformation, key, iv);
```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data);
cipher.decryptStr(data);
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data);
cipher.encryptBase64(data);
cipher.encryptHex(data);
```

- 非对称加密

  输入参数 key支持ByteArray|**Utf8String**

```js
//创建cipher
java
  .createAsymmetricCrypto(transformation)
  //设置密钥
  .setPublicKey(key)
  .setPrivateKey(key);
```

> 解密加密参数 data支持ByteArray|Base64String|HexString|InputStream

```js
//解密为ByteArray String
cipher.decrypt(data, usePublicKey: Boolean? = true)
cipher.decryptStr(data, usePublicKey: Boolean? = true)
//加密为ByteArray Base64字符 HEX字符
cipher.encrypt(data, usePublicKey: Boolean? = true)
cipher.encryptBase64(data, usePublicKey: Boolean? = true)
cipher.encryptHex(data, usePublicKey: Boolean? = true)
```

- 签名

  输入参数 key 支持ByteArray|**Utf8String**

```js
//创建Sign
java
  .createSign(algorithm)
  //设置密钥
  .setPublicKey(key)
  .setPrivateKey(key);
```

> 签名参数 data支持ByteArray|inputStream|String

```js
//签名输出 ByteArray HexString
sign.sign(data);
sign.signHex(data);
```

- 摘要

```js
java.digestHex(data: String, algorithm: String): String?

java.digestBase64Str(data: String, algorithm: String): String?
```

- md5

```js
java.md5Encode(str);
java.md5Encode16(str);
```

- HMac

```js
java.HMacHex(data: String, algorithm: String, key: String): String

java.HMacBase64(data: String, algorithm: String, key: String): String
```

## book对象的可用属性

### 属性

> 使用方法: 在js中或{{}}中使用book.属性的方式即可获取.如在正文内容后加上 ##{{book.name+"正文卷"+title}} 可以净化 书名+正文卷+章节名称（如 我是大明星正文卷第二章我爸是豪门总裁） 这一类的字符.

```js
bookUrl; // 详情页Url(本地书源存储完整文件路径)
tocUrl; // 目录页Url (toc=table of Contents)
origin; // 书源URL(默认BookType.local)
originName; //书源名称 or 本地书籍文件名
name; // 书籍名称(书源获取)
author; // 作者名称(书源获取)
kind; // 分类信息(书源获取)
customTag; // 分类信息(用户修改)
coverUrl; // 封面Url(书源获取)
customCoverUrl; // 封面Url(用户修改)
intro; // 简介内容(书源获取)
customIntro; // 简介内容(用户修改)
charset; // 自定义字符集名称(仅适用于本地书籍)
type; // 0:text 1:audio
group; // 自定义分组索引号
latestChapterTitle; // 最新章节标题
latestChapterTime; // 最新章节标题更新时间
lastCheckTime; // 最近一次更新书籍信息的时间
lastCheckCount; // 最近一次发现新章节的数量
totalChapterNum; // 书籍目录总数
durChapterTitle; // 当前章节名称
durChapterIndex; // 当前章节索引
durChapterPos; // 当前阅读的进度(首行字符的索引位置)
durChapterTime; // 最近一次阅读书籍的时间(打开正文的时间)
canUpdate; // 刷新书架时更新书籍信息
order; // 手动排序
originOrder; //书源排序
variable; // 自定义书籍变量信息(用于书源规则检索书籍信息)
```

## chapter对象的部分可用属性

> 使用方法: 在js中或{{}}中使用chapter.属性的方式即可获取.如在正文内容后加上 ##{{chapter.title+chapter.index}} 可以净化 章节标题+序号(如 第二章 天仙下凡2) 这一类的字符.

```js
url; // 章节地址
title; // 章节标题
baseUrl; //用来拼接相对url
bookUrl; // 书籍地址
index; // 章节序号
resourceUrl; // 音频真实URL
tag; //
start; // 章节起始位置
end; // 章节终止位置
variable; //变量
```

## source对象的部分可用函数

- 获取书源url

```js
source.getKey();
```

- 刷新公共 JS 库（在后台规则中调用）。清除编译缓存及当前 `jsLib` 引用的远程文件缓存；已初始化的请求继续使用原库，下次请求重新下载。引用相同地址的其他书源也会重新加载。不要在每次搜索时无条件调用。

```js
source.refreshJSLib();
```

- 书源变量存取

```js
source.setVariable(variable: String?)
source.getVariable()
```

- 登录头操作

```js
获取登录头
source.getLoginHeader()
获取登录头某一键值
source.getLoginHeaderMap().get(key: String)
保存登录头
source.putLoginHeader(header: String)
清除登录头
source.removeLoginHeader()
```

- 用户登录信息操作

  使用`登录UI`规则成功登录后，阅读自动加密保存除 type 为 button 外的字段

```js
login函数获取登录信息
source.getLoginInfo()
login函数获取登录信息键值
source.getLoginInfoMap().get(key: String)
清除登录信息
source.removeLoginInfo()
```

## cookie对象的部分可用函数

```js
获取全部cookie;
cookie.getCookie(url);
获取cookie某一键值;
cookie.getKey(url, key);
设置cookie;
cookie.setCookie(url, cookie);
替换cookie;
cookie.replaceCookie(url, cookie);
删除cookie;
cookie.removeCookie(url);
```

## cache对象的部分可用函数

> saveTime单位:秒，可省略  
> 保存至数据库和缓存文件(50M)，保存的内容较大时请使用`getFile putFile`

```js
保存
cache.put(key: String, value: String, saveTime: Int)
读取数据库
cache.get(key: String): String?
删除
cache.delete(key: String)
缓存文件内容
cache.putFile(key: String, value: String, saveTime: Int)
读取文件内容
cache.getFile(key: String): String?
保存到内存
cache.putMemory(key: String, value: Any)
读取内存
cache.getFromMemory(key: String): Any?
删除内存
cache.deleteMemory(key: String)
```

## 跳转外部链接/应用函数

```js
// 跳转外部链接，传入http链接或者scheme跳转到浏览器或其他应用
java.openUrl(url:String)
// 指定mimeType，可以跳转指定类型应用，例如（video/*）
java.openUrl(url:String,mimeType:String)
// legado:// 或 yuedu:// 导入链接直开应用内导入页(导入页自带确认)
```

## JS 书源

> JS 书源使用单个 `.js` 脚本编写完整书源（无需 JSON 与规则字段），在「书源管理」点击「新建JS源」即可创建。

* JS 书源与声明式书源里的 `<js>` / `{{}}` 共用本文档所述的 `java.*`、`source`、`cookie`、`cache`、`baseUrl` 与 `CryptoJS` 能力；
* 顶层 `config` 配置对象、必备阶段函数（`search` / `explore` / `getBookInfo` / `getChapters` / `getContent`）、返回值契约、登录 UI（表单 / 动态 v2）、段评及 Rhino 语法边界，已统一整理至「JS 书源编辑器」帮助（`jsSourceHelp` / `jsSourceHelp.md`），避免两处重复维护。

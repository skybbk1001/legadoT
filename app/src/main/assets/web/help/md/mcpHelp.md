# 内置 MCP 服务文档

> 阅读T 内置 Streamable HTTP MCP 服务，允许 AI 助手（如 Claude Code、Cursor 等）在局域网内直连 App 编写、调试与管理书源、发现容器、定时任务及在线朗读引擎。

## 连接与认证

1. 在「**我的**」——「**其他设置**」中开启「**MCP 服务**」，并在「**MCP Token**」中查看或复制访问令牌（重新生成后立即生效）。
2. MCP 服务与「**Web 服务**」相互独立，关闭 Web 服务不影响 MCP 使用。
3. 服务端点为 `http://<手机IP>:1236/mcp`（默认端口 `1236`，可在其他设置中修改），所有请求必须携带请求头：

```text
Authorization: Bearer <Token>
```

> 安全提示：MCP 具备读写书源、执行 JS 与操作 Cookie 的能力，切勿向不可信的客户端或他人泄露 Token。

MCP 是用户主动开启的局域网服务，运行期间使用 Android 前台服务通知。Android 14 及以上按 `specialUse` 前台服务类型声明其本机 MCP 用途；这不是绕过后台限制或保证进程常驻的机制。系统拒绝启动、网络不可用或服务不可恢复失败时，服务状态会同步为已停止/不可用；设备厂商的后台策略仍可能限制网络和进程。

### 服务悬浮胶囊

「服务悬浮胶囊」默认关闭，开启前需要用户手动授予系统悬浮窗权限。它只会在 **MCP 正在运行**、「**定时任务**」总开关已启用、**朗读服务正在运行**或**听书服务正在运行**时显示；这些模块都未启用时不会常驻显示。

悬浮胶囊不会常驻展示明文 MCP Token。需要使用 Token 时，必须由用户执行明确的复制操作后再粘贴到可信客户端，避免令牌长期暴露在屏幕上。

点开胶囊后，面板按当前活跃模块动态显示。朗读可暂停/继续、切换上一段/下一段、返回阅读页或停止；听书可暂停/继续、切换上一章/下一章、返回听书页或停止。阅读页和听书页内不会因为进入对应页面而自动隐藏胶囊，阅读页原有朗读条显示逻辑保持独立。

在 Android 15 及以上版本中，系统可见的悬浮窗在**当前可见状态**下可能提高前台服务获得启动豁免的机会，但这只是系统调度条件之一，并不保证一定允许启动，也不能绕过 Doze 深度休眠、强行停止、后台冻结或其他系统后台限制。

以 Claude Code 为例，在电脑端注册 MCP 服务：

```text
claude mcp add legado --scope user --transport http --header "Authorization: Bearer <Token>" http://<手机IP>:1236/mcp
```

## 工具总览

当前共注册 29 个工具，全部复用 `/mcp` 端点，不另设独立 HTTP / WebSocket 接口。

单次请求体上限为 **16 MiB**，按整个 JSON-RPC 请求编码后的 UTF-8 字节数计算（含转义字符和参数），超限返回 HTTP 413。`save_source` 的 `source` 参数仍为完整脚本或 JSON 字符串，`get_source` 返回完整 JSON，不按字符数截断。

### 书源、调试与运行环境（14 个）

| 工具名 | 用途说明 |
|---|---|
| `list_sources` | 列出书源摘要（名称 / URL / 分组 / 启用状态 / 是否 JS 源），支持名称或 URL 子串过滤 |
| `get_source` | 按 `bookSourceUrl` 读取完整书源 JSON（JS 源脚本全文位于 `mainJs` 字段） |
| `save_source` | 保存或更新单个书源（JS 源直接传脚本原文，App 侧校验并提取元数据） |
| `delete_sources` | 按 `bookSourceUrl` 批量删除书源 |
| `debug_source` | 在 App 内运行真实书源调试管线并返回逐步日志（支持搜索 / 发现 / 详情 / `++` 目录 / `--` 正文） |
| `check_source` | 批量校验书源，与 App 内「校验书源」同管线 |
| `eval_js` | 在真实书源 JS 环境中执行一段脚本，返回求值结果与 `java.log` 输出 |
| `get_http_logs` | 拉取 App 端 HTTP 请求日志摘要（最新在前，内存上限 50 条） |
| `get_http_log` | 按 `id` 读取单条 HTTP 请求与响应详情（正文截断至 4096 字符） |
| `set_http_log_recording` | 远程开关 App 设置页的「记录 HTTP 日志」 |
| `get_app_logs` | 拉取 App 应用日志（最新在前，内存上限 300 条，含调试管线外的 `java.log`） |
| `get_cookies` | 读取指定域名的合并 Cookie（持久层 + 会话层） |
| `set_cookie` | 写入指定域名的 Cookie（按键合并，不覆盖同域已有其它键） |
| `clear_cookies` | 清除指定域名的全部 Cookie（持久层 + 会话层 + WebView） |

### 发现页容器（5 个）

| 工具名 | 用途说明 |
|---|---|
| `list_explore_containers` | 列出发现页容器卡片摘要，支持 `search` 子串与 `enabled` 布尔过滤 |
| `add_explore_container` | 新增单张发现卡片 |
| `add_explore_containers` | 批量新增发现卡片（1～50 项，严格原子事务写入） |
| `update_explore_container` | 按 `id` 全量更新单张发现卡片 |
| `delete_explore_container` | 按 `ids` 数组删除发现卡片并清理其书籍缓存 |

### 定时任务（5 个）

| 工具名 | 用途说明 |
|---|---|
| `list_auto_tasks` | 列出定时任务摘要（支持名称子串过滤） |
| `get_auto_task` | 按 `id` 获取完整定时任务 JSON |
| `save_auto_task` | 保存或覆盖定时任务（建议先 `get_auto_task` 取回修改后再传） |
| `delete_auto_tasks` | 按 `id` 删除定时任务 |
| `run_auto_task` | 立即执行一次定时任务并返回动作执行摘要 |

### 在线朗读引擎（5 个）

| 工具名 | 用途说明 |
|---|---|
| `list_tts` | 列出在线朗读引擎（HttpTTS）摘要，支持名称子串过滤 |
| `get_tts` | 按 `id` 获取完整 HttpTTS JSON |
| `save_tts` | 保存或覆盖 HttpTTS（`id` 缺失时自动生成） |
| `delete_tts` | 按 `id` 删除在线朗读引擎 |
| `test_tts` | 使用样本文本真实请求一次朗读引擎，返回音频字节数与耗时 |

## 发现容器参数与示例

这 5 个工具管理新版发现页的卡片配置，不直接抓取书籍。新增和更新均要求书源已导入 App、启用发现且存在有效发现分类。

### 核心字段说明

* `container`（`add_explore_container` / `update_explore_container`）：类型为 **JSON 对象字符串**。
  * `update_explore_container` 必须传入含正整数 `id` 的**完整配置对象**，漏传字段将回退默认值，请先列出当前配置修改后完整传回（摘要里的 `title` / `styleName` 无需传入）。
  * 仅书源目标或分类变化时清理卡片书籍缓存；只改标题、样式、数量、分组、启用或排序不主动清缓存。
* `sourceUrl`：必填，对应书源的 `bookSourceUrl`；`sourceName` 由 App 自动回填。
* 单分类用 `kindTitle` / `kindUrl`；多分类用逗号分隔字符串 `kindTitles` / `kindUrls`（非数组）。`kindUrls` 可省略，但不能脱离 `kindTitles` 单独传入。未指定分类时取首个有效分类。
* `allKinds:true` 保存当前全部分类快照；`dynamic:true` 运行时展示全部有效分类。两者互斥且不能与四个分类字段同时传入。分类名或 URL 含中英文逗号/分号时会自动转动态全部分类，避免快照被拆错。更新时保留动态模式需传 `dynamic:true` 并省略四个分类字段。
* `customTitle`：自定义标题（空白或 `null` 时使用分类名）；`groupName`：分组名，默认空串；`style`：`0` 横滑（默认）或 `1` 列表；`listCount`：`1`～`20`（默认 `3`，仅列表样式使用）；`enabled`：默认 `true`。
* 新增操作忽略传入的 `id` / `sortOrder`，自动按顺序追加到末尾；更新时需保留或显式修改 `sortOrder`。

### 批量约束（`add_explore_containers`）

* `containers`（JSON 数组字符串）与 `sourceUrls`（原生 JSON 字符串数组）二选一，每批必须 `1`～`50` 项（去重前检查）。
* `sourceUrls` 模式仅在**本次请求内**对去空白后的 URL 去重并保留首次顺序，可在顶层共用 `groupName`、`customTitle`、`style`、`listCount`、`enabled` 及 `dynamic:true`。
* `containers` 模式不自动去重，各配置独立；顶层 `allKinds` / `dynamic` 可统一分类模式，但不能与各项的模式或分类选择冲突。
* 批量采用**严格原子事务（strict atomic）**：任一项书源不存在、未启用发现、无有效分类或参数非法均整批报错回滚，不静默跳过。

### 调用示例（MCP `tools/call` `params`）

列出启用的卡片：

```json
{"name":"list_explore_containers","arguments":{"enabled":true}}
```

新增单张指定分类卡片（`container` 为 JSON 字符串）：

```json
{"name":"add_explore_container","arguments":{"container":"{\"sourceUrl\":\"https://example.com\",\"kindTitle\":\"热门\",\"style\":1,\"listCount\":8,\"groupName\":\"榜单\"}"}}
```

按配置批量新增（`containers` 为 JSON 数组字符串）：

```json
{"name":"add_explore_containers","arguments":{"containers":"[{\"sourceUrl\":\"https://example.com\"},{\"sourceUrl\":\"https://example.org\",\"allKinds\":true}]"}}
```

按书源批量新增动态全部分类卡（`sourceUrls` 为原生字符串数组）：

```json
{"name":"add_explore_containers","arguments":{"sourceUrls":["https://example.com","https://example.org"],"dynamic":true,"groupName":"榜单","style":1,"listCount":8}}
```

更新现有卡片的完整配置：

```json
{"name":"update_explore_container","arguments":{"container":"{\"id\":42,\"sourceUrl\":\"https://example.com\",\"sourceName\":\"示例书源\",\"kindTitle\":\"热门\",\"kindUrl\":\"https://example.com/hot\",\"kindTitles\":\"热门\",\"kindUrls\":\"https://example.com/hot\",\"customTitle\":\"本周热门\",\"style\":1,\"listCount\":8,\"sortOrder\":7,\"enabled\":true,\"groupName\":\"榜单\"}"}}
```

按 ID 数组删除卡片：

```json
{"name":"delete_explore_container","arguments":{"ids":[42,43]}}
```

## 内置帮助资源

MCP 同时将 `app/src/main/assets/web/help/md/` 下的全部帮助文档注册为只读 Resource，URI 格式为：

```text
legado://help/<文档名>
```

例如 `legado://help/jsSourceHelp`、`legado://help/jsHelp`、`legado://help/ruleHelp`、`legado://help/autoTaskHelp`、`legado://help/httpTTSHelp`、`legado://help/mcpHelp`。

> 配套 AI 技能：如需网页抓包、APK 逆向、反爬分级与离线静态校验等系统化写源工作流，可额外安装独立仓库 [legado-source-skill](https://github.com/skybbk1001/legado-source-skill) 与本 MCP 服务配合使用。

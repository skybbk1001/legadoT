# 阅读T 更新说明

> ⚠️ **更新前请先备份数据。** 跨版本数据库迁移会在首次启动时自动完成；旧版应用不能直接读取迁移后的数据库，如需回退请使用升级前备份，切勿直接覆盖安装旧版 APK。

## 书源、JS 引擎、登录与 RSS
- **书源 WebAssembly 支持（实验性）**：内置 WAMR Fast Interpreter（`java.wasm`），支持在无 WASI / 无宿主导入的受限沙箱中加载并调用 `.wasm` 算法模块，提供标量、线性内存及 `callBytes`/`callString`/`callJson` 高层 ABI，并受指令预算、超时、内存上限与请求级隔离保护。
- **JS 引擎与 `jsLib` 隔离**：升级 `htmlunit-core-js` 至 `5.3.0-legado.5`；`jsLib` 改为按业务请求隔离运行态并复用编译结果（允许安全更新 `let`/`var` 变量且并发互不覆盖），新增 `source.refreshJSLib()` 刷新远程库缓存。
- **独立进程代理网页登录**：支持在独立进程 WebView 中使用代理及代理认证进行网页登录，并在保存登录态时校验大小上限。
- **JS 书源与登录完善**：修复阅读页内 JS 源登录入口、JS 源目录/正文调试链路，以及登录 UI v2 的开关状态保留与 `java.open` 页面跳转。
- **订阅源增强**：支持远程搜索、单对象 JSON 导入、`java.open("sort", ...)` 分类深链，以及对齐书源风格的搜索框标签。

## 定时任务可靠性
- **并发与隔离**：支持配置定时任务并发执行数；每个任务拥有独立 Cookie 隔离与 WebView Profile，修复 JS 桥接兼容性与 `getKey`/`removeCookie`。
- **后台唤醒与诊断**：完善 Android 15+ 定时闹钟与恢复重试、代次校验、进程重建/升级恢复与有界执行续跑；新增持久诊断日志（可通过「关于 → 保存日志」导出）。

## 阅读、段评、听书与导出
- **Nostr 段评与交互打磨**：支持 NIP-46 远程 / NIP-55 本机签名器（默认关闭）、最热/最新排序、草稿落盘重发与未定位章末气泡；段评弹窗支持夜间模式、阅读页跟随配色与阅读亮度同步（#60）；移除长按段落时段尾出现的临时空白段评图标，统一通过选字浮动菜单「段评」入口评论。
- **阅读记录与界面**：阅读记录保存作者与封面快照并按书源 URL 区分同名书，旧备份幂等合并；修复封面圆角裁切、大字体下时间重叠及弹窗尺寸与输入框可读性。
- **听书**：音频页新增 `0.5x`～`3x` 播放速度预设并保留 `±0.1` 微调。
- **缓存导出文件名清洗**：导出 TXT / EPUB / PDF 及图片子目录时对书名、作者与章节标题中的非法字符自动映射为全角符号、清理控制字符与首尾点号、规避保留设备名并限制 UTF-8 字节长度；修复分卷导出默认命名跳过清洗及 WebDAV 上传 URL 未转义的问题。

## 发现页与 MCP 服务
- **发现页**：新增可选「使用旧版发现页」开关（设置 → 其它设置），默认维持新版容器卡片页。
- **MCP 增强**：单次请求体上限提升至 16 MiB 并支持大书源完整保存、覆盖与事务分块读回；新增 `list_explore_containers`、`add_explore_container`、`add_explore_containers`（支持 1～50 项严格原子批量创建）、`update_explore_container` 与 `delete_explore_container`，内置工具增至 29 个。

## 文档与工程规范
- **帮助文档重构**：全面重写应用内帮助文档，独立拆分 [MCP 服务文档](app/src/main/assets/web/help/md/mcpHelp.md) 与 [JS 书源规范](app/src/main/assets/web/help/md/jsSourceHelp.md)，修复失效链接并新增源码契约测试。
- **工程与 CI/CD**：引入 Conventional Commits / Commitlint 提交校验，重构 GitHub Actions 流水线并统一 R8 反射契约检查与单测门禁。

---

[完整更新历史](app/src/main/assets/updateLog.md) · [使用帮助](app/src/main/assets/web/help/md/appHelp.md) · [API / MCP 文档](api.md) · [贡献指南](CONTRIBUTING.md)

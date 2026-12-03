# 在线朗读引擎（HttpTTS）说明

> 在线朗读引擎通过 HTTP 请求将文本合成为可播放的音频流，支持 GET / POST、自定义请求头、CookieJar、登录认证及 `jsLib` 脚本复用。

## 工作原理与内置变量

每次朗读片段请求时，URL 规则会注入以下内置变量（在 `{{...}}` 或 `@js:` 中使用）：

| 变量 | 类型 | 说明 |
|---|---|---|
| `speakText` | `String` | 当前待朗读的文本内容 |
| `speakSpeed` | `Int` | 当前朗读语速，取值范围 `5`～`50`（对应 `0.5x`～`5.0x` 等比例换算） |

## 字段说明

| 字段 | 说明 |
|---|---|
| `name`（名称） | 朗读引擎显示名称 |
| `url`（请求规则） | 支持完整书源 URL 协议（`method`、`body`、`headers`、`charset`、`webView` 等 Option） |
| `contentType`（Content-Type） | 服务端返回的音频 MIME 类型，如 `audio/mpeg`、`audio/ogg`、`audio/wav` |
| `concurrentRate`（并发率） | 请求间隔限制，格式同书源（如 `500` 或 `10/60000`） |
| `header`（请求头） | 全局请求头 JSON 对象字符串 |
| `jsLib`（JS 库） | 供当前引擎所有 JS（含 `url` 与 `loginCheckJs`）共享的公共函数库；函数内需通过 `this` 访问 `java` / `source` 等绑定 |
| `loginUrl` / `loginUi` / `loginCheckJs` | 与书源完全一致的登录协议与凭据检查脚本 |
| `enabledCookieJar`（启用 CookieJar） | 请求时自动保存和携带 Cookie，需要会话鉴权的接口建议开启 |
| `pauseDuration`（段落间隔） | 段落之间插入的静音等待时长（毫秒） |

## 配置示例

### 1. HTTPS GET 模板
```text
https://tts.example.com/speak?text={{java.encodeURI(speakText)}}&rate={{speakSpeed}}
```

### 2. HTTPS POST JSON 模板
```text
https://tts.example.com/v1/synthesize,{
  "method": "POST",
  "headers": {
    "Content-Type": "application/json",
    "Authorization": "Bearer {{source.getLoginInfoMap().get('token')}}"
  },
  "body": {
    "text": "{{speakText}}",
    "speed": {{speakSpeed / 10}}
  }
}
```

## 调试与注意事项

* 如果文本可能包含换行或特殊标点，请使用 `java.encodeURI(speakText)` 编码，或在 `body` JSON 中结合 `JSON.stringify` 处理引号转义；
* 若服务端接口要求特定 `Accept` 或鉴权 Token，建议配置 `loginUi` + `loginUrl`，避免把密钥硬编码进分享的引擎规则；
* 开启 MCP 服务后，可通过 `save_tts` 与 `test_tts` 工具用样本文本直接实测引擎返回的音频字节数与耗时。

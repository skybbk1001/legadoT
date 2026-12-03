# 字典规则说明

> 字典规则用于阅读界面长按选中文字后点击「**字典**」（查词 / 翻译）时，向指定网页或接口发起查询并提取展示结果。

## 字典规则简介

* 选中正文词句并点击浮动菜单中的「**字典**」时，App 会依次使用已启用的字典规则发起请求；
* 在「**字典规则**」管理页可切换规则启停、拖动排序或导入导出分享规则。

## 字段说明

| 字段 | 必填 | 说明 |
|---|---|---|
| `name`（名称） | ✓ | 规则名称，同时作为主键（同名规则导入会覆盖） |
| `urlRule`（请求规则） | ✓ | 请求地址规则，写法与书源 URL 规则一致；内置变量 `key` 代表当前选中的查询文本，可用 `{{key}}` 或 `{{java.encodeURI(key)}}` 拼接 |
| `showRule`（展示规则） | | 从返回体中提取需要显示在弹窗中的文本，支持默认 CSS、XPath（`@XPath:` / `//`）、JsonPath（`@Json:` / `$.`）与 `@js:`；**留空时直接展示原始响应正文** |
| `enabled`（启用） | | 是否参与查词；停用后不会在字典弹窗中请求该规则 |

## 编写示例

### 1. 查询 JSON API
* **urlRule**：
  ```text
  https://api.example.com/dict?word={{java.encodeURI(key)}}
  ```
* **showRule**：
  ```text
  $.data.explanation
  ```

### 2. 查询网页并用 JS 拼接多字段结果
* **urlRule**：
  ```text
  https://dict.example.com/search?q={{java.encodeURI(key)}}
  ```
* **showRule**：
  ```js
  @js:
  const phonetic = java.getString(".phonetic@text");
  const meaning = java.getString(".meaning@text");
  `${phonetic}\n${meaning}`.trim();
  ```

## 管理与导入

* 字典规则管理页右上角菜单支持**新建规则**、**本地导入**、**网络导入**、**二维码导入**、**恢复默认规则**及**口令/文件导出分享**；
* 复制带有字典规则的分享口令后打开 App 也可直接识别导入。

# 提交规范

本项目使用 [Conventional Commits](https://www.conventionalcommits.org/) 规范提交信息，并通过 Commitizen 生成、Commitlint 校验。

## 快速提交

首次安装依赖（需要 Node.js 18 或更高版本）：

```bash
npm install
```

交互式创建提交：

```bash
npm run commit
```

提交时会自动运行本地 `commit-msg` hook。手动校验最近一次提交：

```bash
npm run commitlint
```

仓库已有部分历史提交不符合新格式，因此在这些提交上运行该命令可能会报告错误；它不会自动改写历史。新提交请使用 `npm run commit`，提交时的 hook 会阻止不符合规范的标题。

## 格式

```text
<type>(<scope>): <简短描述>
```

常用 `type`：

- `feat`：新增功能
- `fix`：修复问题
- `refactor`：重构，不改变外部行为
- `docs`：文档
- `test`：测试
- `ui`：界面调整（项目扩展类型）
- `build` / `ci` / `chore`：构建、持续集成或杂项

示例：

```text
fix(login): 保留登录 v2 开关状态 #58
feat(rss): 支持订阅源单对象导入
ci: 校验提交信息格式
```

描述可以使用中文；issue 或 PR 编号可以放在末尾，例如 `#58`。历史提交不会被自动改写，规范从新提交开始生效。

Pull Request 的 CI 只校验该 PR 相对目标分支新增的提交（`base.sha..head.sha`）。如果功能分支中保留了规范启用前的旧格式提交，需要在合并前压缩或改写这些提交；目标分支已有的历史提交不会因此被重新检查。

## 本地验证与 CI

首次构建或更新 JS 引擎后，需要把[配套的 HtmlUnit 引擎](https://github.com/skybbk1001/htmlunit-core-js/releases/tag/5.3.0-legado.5)安装到本地 Maven 仓库。CI 会自动执行这一步。本地使用 JDK 21 和 Maven 3.9 从同名标签构建：

```bash
(
  set -eu
  work=$(mktemp -d)
  for repo in htmlunit-rhino-fork htmlunit-core-js; do
    git clone --depth 1 --branch 5.3.0-legado.5 "https://github.com/skybbk1001/$repo.git" "$work/$repo"
  done
  mvn -B -f "$work/htmlunit-core-js/pom.xml" clean install \
    -Dmaven.test.skip=true -Dgpg.skip=true -Dmaven.javadoc.skip=true
)
```

提交前建议在本地完成以下检查（[CI 流水线](.github/workflows/ci.yml) 会对 `master` 的推送与 Pull Request 自动执行同类检查）：

```bash
# 1. 运行 Android JVM 单元测试（包含文档契约、书源 JS、导出清洗等测试）
./gradlew :app:testAppDebugUnitTest

# 2. 运行 R8 反射契约单测与阅读记录迁移 SQL 验证
python3 -m unittest discover -s .github/scripts -p 'test_check_r8_mapping.py'
python3 .github/scripts/check_read_records.py
```

此外，[Commit Message 校验](.github/workflows/commitlint.yml) 会在 PR 上检查提交标题是否符合 Conventional Commits；仅修改文档或 Web 前端时，`ci.yml` 会按路径规则跳过冗余的 Android 构建，[Build Web](.github/workflows/web.yml) 负责前端资源构建。

### 书源 WASM 原生运行时

WASM 运行时固定使用 WAMR `WAMR-2.4.6`（commit `0fa421193212b3fb45c7f59ec53662cc2851fcc7`）。Android 构建在 `app/build.gradle` 中固定使用 NDK `28.2.13676358`、CMake `3.22.1` 和 API 26；CI 直接使用 runner 预装的 Android SDK `sdkmanager` 安装上述工具链并缓存该版本源码。首次本地构建需安装对应 Android SDK 包：

```bash
sdkmanager "ndk;28.2.13676358" "cmake;3.22.1"
```

Gradle 首次构建时会将精确 WAMR checkout 放到已被 `.gitignore` 忽略的 `wasm-micro-runtime`，之后离线构建复用该目录。也可通过 Gradle 属性 `-PWAMR_SOURCE_DIR=/path/to/wasm-micro-runtime` 或同名环境变量 `WAMR_SOURCE_DIR` 指向已缓存 checkout；配置阶段会校验 HEAD 必须与上述 SHA 完全一致。桌面 JVM WASM 单测依赖本机 C 编译工具链（`gcc`/`clang` 与 `make`）及 Android SDK 的 CMake `3.22.1`，构建时会自动编译桌面 JNI `.so`，无需手动复制二进制；Android `.so` 产物随对应 ABI 的 APK 打包。

```bash
./gradlew :app:testAppDebugUnitTest
./gradlew :app:assembleAppDebug :app:assembleAppRelease
```

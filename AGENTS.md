# AutoJs6 JetBrains 插件 (AGENTS.md)

本仓库是 AutoJs6 的 JetBrains IDE 开发插件 (Marketplace 名称 `AutoJs6 Official`, 插件 id `io.github.supermonster003.autojs6.jetbrains`). 路线图与全部决策见 `ROADMAP.md`, 它是本仓库唯一的路线图. 工作区公共约定见 `D:/idea-projects/COMMON_AGENTS.md` 与 `D:/idea-projects/.claude/rules/`. 本仓库不是 AutoJs6 宿主插件 (不是 APK), `AUTOJS6_PLUGIN_*_AGENTS.md` 不适用.

## 1. 结构

| 路径 | 内容 |
|---|---|
| `protocol/` | 纯 JVM 库 (包 `io.github.supermonster003.autojs6.devprotocol`): 开发连接协议, 同步算法, ADB 与 mDNS 封装. 只用 JDK, Kotlin stdlib 与 Gson, 全部 `compileOnly` (运行时由 IDE 提供); 不依赖 IntelliJ 平台, 不用协程 (T1) |
| `plugin/` | IntelliJ 平台插件 (包 `io.github.supermonster003.autojs6.jetbrains`), 打包 `protocol` 的 jar |
| `plugin/src/main/resources/META-INF/plugin.xml` | 插件描述符. 硬依赖只有 `com.intellij.modules.platform`; 可选依赖 `JavaScript` 与 `com.intellij.modules.json` 各有配置文件 (T3) |
| `plugin/src/main/resources/META-INF/autojs6-*.xml` | 按功能拆分的配置文件, 由 `plugin.xml` 用 `xi:include` 引入 (T30): connection, run, log, project, remotefs, extras |
| `plugin/src/main/resources/messages/` | `AutoJs6Bundle.properties` (英文) 与 `AutoJs6Bundle_zh_CN.properties` (简体中文) |
| `plugin/src/main/resources/icons/`, `expui/autojs6/`, `AutoJs6IconMappings.json` | 经典界面图标, 新界面工具窗口图标与映射 (P0.7) |
| `.changelog/`, `.readme/`, `.python/` | changelog 与 README 的十种语言源文件, 模板, 生成脚本与其测试 (T27) |
| `.github/workflows/` | `build.yml` (构建, 测试, Plugin Verifier), `markdown.yml` (生成文件一致性), `release.yml` (tag 发布与手动演练, `docs/releasing.md`) |

## 2. 构建与测试

需要 JDK 21 (`JAVA_HOME`) 与 Python 3.10+. 命令在仓库根目录运行 (Windows 用 `gradlew.bat` 或 Git Bash 的 `./gradlew`).

```shell
./gradlew build                                   # 编译, protocol 单测 (JUnit 5), plugin 单测与平台测试, protocol 独立性断言
./gradlew :plugin:buildPlugin                     # 产物 plugin/build/distributions/autojs6-jetbrains-plugin-<版本>.zip
./gradlew :plugin:verifyPluginProjectConfiguration
./gradlew :plugin:verifyPlugin                    # Plugin Verifier 日常档: 2024.2 (编译目标) + 最新正式版
./gradlew :plugin:verifyPlugin -PverifyMatrix=full  # 发布前全矩阵: 242 起每个大版本的最新正式版 (P8.1)
./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=262 -PverifyUntil=263.*  # 只跑全矩阵的一段 (T187)
./gradlew :plugin:printProductsReleases           # 列出全矩阵包含的 IDE, 不下载 (同样接受 -PverifySince / -PverifyUntil)
python .python/generate_markdown.py               # 由 JSON 与模板重新生成 README 与 CHANGELOG
python .python/generate_markdown.py --check       # 只读校验 (CI 同样执行)
python -m unittest discover -s .python/tests
```

- 版本: Gradle Wrapper 9.8.2, IntelliJ Platform Gradle Plugin 2.20.1 (`settings.gradle.kts`), Kotlin 2.3.21, JVM 21. 编译与测试的目标平台是 IntelliJ IDEA Ultimate 2024.2.6 (`gradle.properties` 的 `platformType` / `platformVersion`, T40), since-build 242, 不设 until-build (D4).
- Kotlin 停在 2.3.x (T41): 2024.2 自带的 Kotlin stdlib 是 1.9.24, 两个模块都用 `apiVersion = 1.9` 编译, 不会调用更新的 stdlib API; Kotlin 2.4 已不支持 API 1.9. 编译时的 "API version 1.9 is deprecated" 警告是预期的. 只有 since-build 提高到 243 及以上时才升级 Kotlin.
- `kotlin.stdlib.default.dependency = false`: 插件不打包 Kotlin stdlib, 也不得自带 kotlinx.coroutines.
- `protocol` 的构建脚本带断言任务 `verifyPlatformIndependence` (挂在 `check` 上): 不得应用 IntelliJ 平台 Gradle 插件, compileClasspath 只能有 kotlin-stdlib, annotations, gson, runtimeClasspath 必须为空, 源码不得 import `com.intellij` 等平台包.
- 平台测试 (`BasePlatformTestCase`, JUnit 4) 在测试 IDE 里加载插件, 用来确认描述符与全部 `xi:include` 能加载. 不要运行 `runIde` (会在维护者桌面弹出 IDE 窗口); 从磁盘安装并目检属 E4, 由维护者操作.
- 首次构建要下载 IntelliJ IDEA 2024.2.6 (约 1.4 GB, 解压后约 3.8 GB), `verifyPlugin` 还要下载被校验的 IDE. 它们在 Gradle 缓存里, 不算会话的临时文件, 不要删除. Plugin Verifier 自己的缓存在 `plugin/build/pluginVerifier` (T187; 默认的 `~/.pluginVerifier` 在全矩阵时会涨到约 15 GB), `-PpluginVerifierHome=<目录>` 可以改位置.
- Gradle 守护进程: 会话结束前按 PID 结束自己启动的守护进程 (先确认它只服务过本会话的构建), 不用 `gradlew --stop`. 构建时可加 `-Pkotlin.compiler.execution.strategy=in-process`, 避免另起 Kotlin 守护进程.

## 3. 文案, 标点与多语言

- 全部文案只用 ASCII 标点 (`COMMON_AGENTS.md`): 代码注释与字符串, bundle, README 与 changelog 的十种语言, ROADMAP 与本文件.
- 界面文案: `AutoJs6Bundle.properties` 与 `_zh_CN` 两种语言同时写全, 键的集合, 顺序与占位符一致, 键按功能前缀分段 (`common.`, `connection.`, `run.`, `log.`, `project.`, `remotefs.`, `extras.`, `settings.`). `BundleConventionsTest` 检查键, 占位符与标点.
- README 与 changelog: 十种语言 (zh-Hans, zh-Hant-HK, zh-Hant-TW, en, fr, es, ja, ko, ru, ar) 一次写全并翻译, 不留给维护者 (`.claude/rules/all-languages.md`). 只改 `.readme/lang_*.json`, `.readme/common.json`, `.readme/template_readme.md` 与 `.changelog/lang_*.json`, 然后运行生成脚本, 不直接改生成的 Markdown. 根目录 `README.md` 是简体中文版.
- changelog: 简体中文是源, 各语言条目数, 顺序与分类一致; 标签与句式按 `D:/idea-projects/AUTOJS6_CHANGELOG_RELEASE_ISSUE_AGENTS.md` 第 8 节. 最新版本号必须等于 `gradle.properties` 的 `pluginVersion` (生成脚本检查). 未发布版本的 `released_date` 写当前日期, 发布时 (P8.6) 改为发布日期.
- `plugin.xml` 的 `change-notes` 在构建时由 `.changelog/lang_en.json` 生成 (`plugin/build.gradle.kts`), 不要手写.
- 繁体中文按香港与台湾用词分别转换 (例如 設備 / 裝置, 項目 / 專案, 插件 / 外掛), 不是字形转换.

## 4. 图标

- 插件图标 `META-INF/pluginIcon.svg` 与 `pluginIcon_dark.svg`: 40x40, 可见部分在 36x36 内, 单色 (亮 `#272727`, 暗 `#D8D8D8`), 小于 3 KB.
- 工具窗口: 经典界面 `icons/toolWindow*.svg` 13x13 (`#6E6E6E` / `#AFB1B3`); 新界面 `expui/autojs6/toolWindow*@20x20.svg` 20x20 与紧凑模式 `expui/autojs6/toolWindow*.svg` 16x16 (`#6C707E` / `#CED0D6`), 由 `AutoJs6IconMappings.json` 映射.
- 其他自定义图标 16x16 (`#6C707E` / `#CED0D6`); 动作图标优先用平台自带的 `AllIcons`.
- 每个图标都有 `_dark` 版本, 名称用 lowerCamelCase, 只用路径与基础图形 (不用 text, image, style, use). `IconConventionsTest` 检查尺寸, 命名, 颜色与映射.
- 图案以 AutoJs6 标志为底 (`AutoJs6-VSCode-Extension/assets/icons/autojs6.svg`, T24).

## 5. 提交与文件边界

- 提交身份用仓库级 `SuperMonster003 <30370009+SuperMonster003@users.noreply.github.com>` (已写入 `.git/config`), 提交前用 `git config user.email` 核对. 提交信息不加 attribution 行.
- 只在 master 上本地提交; 推送, 建仓, 发布与上架都要维护者逐次指示 (T32). 1.0.0 已于 2026-11-26 发布, 仓库变量 `MARKETPLACE_PUBLISH` 已删: 推送 `v*` tag 会直接上传到 Marketplace 并建 GitHub Release (`docs/releasing.md` 第 6 节).
- 同一时刻最多两个子会话写本仓库 (T30), 各自只提交自己的文件与自己的 hunk: `plugin` 模块按功能分包 (`connection`, `run`, `log`, `project`, `remotefs`, `extras`), 功能配置写进对应的 `autojs6-*.xml`, bundle 只改自己功能前缀的分段. 共享文件 (`plugin.xml`, `gradle.properties`, 构建脚本, `.changelog/lang_*.json`) 有他人未提交改动时只暂存自己的 hunk.
- 不改其他仓库: VSCode 扩展, 宿主与命令行仓库在本仓库的条目里只读 (宿主配套属 P7, 由宿主子会话做).

## 6. 路线图的维护

- 每完成一个条目, 在条目下追加 "结果 (日期, 提交): ..." 并勾选, 同时更新第 0 节与第 6.1 节的状态列 (附录 G).
- 需要维护者拍板的事项登记到附录 F 与看板 `D:/idea-projects/.claude/boards/jetbrains.md` 的 "待决事项" 区: 编号, 问题, 选项 (标出推荐项与是否已先行), 影响的条目, 改选的返工量. 不阻塞的按推荐项先行.
- 编号: 固定决策 D1 - D18 不重问, 其中维护者亲自选的非推荐项 (D5, D7, D11, D14, D15) 不要建议改回; 派生决策与待决事项按看板分配的号段续编.
- 已发布条目编号 (P0 - P9 及其子条目) 被看板, 卡片与 3-Probe 的看板引用, 不要重新编号; 新增工作追加新编号.

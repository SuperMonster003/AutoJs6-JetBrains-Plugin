# 平台 API 用法清单 (内部, 实验性, 弃用)

本文件是 ROADMAP P8.1 的交付: Plugin Verifier 在 since-build 242 至当时最新的全部大版本上报出的内部 API, 实验性 API 与弃用 API 用法, 以及保留它们的理由. 在这 8 个大版本上, 1.0.0 没有 compatibility problems, 没有内部 API 用法, 也没有计划移除 (scheduled for removal) 的 API 用法; 下面只有实验性与弃用两类, Plugin Verifier 都只记为提示, 不判失败.

核对命令 (发布前跑全矩阵, 日常的 `./gradlew :plugin:verifyPlugin` 只跑 242 与最新版):

```shell
./gradlew :plugin:printProductsReleases :plugin:verifyPlugin -PverifyMatrix=full
```

报告在 `plugin/build/reports/pluginVerifier/<IDE>/report.html`. 首次结果与环境见 `docs/evidence/verify-2026-11-20.md` (`ba92008`); 发布前对最终包的复核见 `docs/evidence/verify-2026-11-23.md` (`a7532b2`, T212), 8 个版本报出的用法与本文件第 2 - 4 节完全相同, Q97 = B (T209) 新用的 `TextConsoleBuilderImpl.setUsePredefinedMessageFilter` 与 `UrlFilter` 是公开 API, 没有报出.

## 1. 原则

- 只用公开 API. 内部 API (`@ApiStatus.Internal`, `com.intellij.openapi.*.impl` 里未公开的类等) 会让 verifyPlugin 判失败, 开发过程中遇到的都已换成公开 API (T128 `Application.isExitInProgress()` 改 `AppLifecycleListener`, T139 `StartupManager.runAfterOpened` 改 `postStartupActivity`).
- 新版本才有的替代 API 在 242 上不存在时, 保留旧写法, 记在这里; 等 since-build 提高到替代 API 出现的版本时再换.
- 在 242 上就有替代的弃用调用不保留 (T128 去掉的 `ReadAction.compute`, `Disposer.isDisposed`; P9 去掉的 2 处).
- 构建脚本的 `jvmDefault = JvmDefaultMode.NO_COMPATIBILITY` (T70) 让 Kotlin 不给平台接口生成桥方法, 否则 Plugin Verifier 会把桥方法也算作 "覆盖并调用" 平台方法, 报出一批代码里并不存在的内部或弃用用法. 去掉这一行之前先跑一次全矩阵.

## 2. 实验性 API

| 用法 | 位置 | 报出的版本 | 理由 |
|---|---|---|---|
| 接口 `com.intellij.openapi.project.ProjectCloseListener` (引用 1 处, 覆盖 `projectClosing` 与 `projectClosed` 各 1 处, 共 3 处) | `plugin/.../remotefs/copies/RemoteCopyExtensions.kt` 的 `RemoteCopyProjectListener`, 在 `autojs6-remotefs.xml` 登记为监听器 | 242, 243, 251 | 远程文件副本 (P5.2) 要区分 "用户关闭了标签" 与 "关闭项目连带关掉了标签": 后者的副本要保留, 项目重新打开时标签恢复. 它在项目关闭前后各通知一次, 并且只在 242 至 251 标为实验性, 252 起是正式 API (T128 记为 263 已转正), 用法不需要改 |

## 3. 弃用 API

| 用法 | 位置 | 报出的版本 | 理由与替代 |
|---|---|---|---|
| `FileEditorManager.openFile(VirtualFile, boolean)` | `plugin/.../remotefs/copies/RemoteCopyOpener.kt` (`open` 的 `onSuccess`) | 263 | 打开从设备取回的副本. 263 把同步的 `openFile` 重载都标为弃用, 替代的是挂起函数 `openFile(file, FileEditorOpenRequest)`, 242 没有. since-build 提高到有该函数的版本后改用它 |
| 覆盖 `EditorTabTitleProvider.getEditorTabTooltipText(Project, VirtualFile)` | `plugin/.../remotefs/copies/RemoteCopyExtensions.kt` 的 `RemoteCopyTabTitle` | 262 起 | 副本标签的提示显示设备名与设备上的路径. 替代的 `getEditorTabTooltipHtml` 242 没有 |
| 覆盖 `ProjectGeneratorPeer.getComponent()` | `plugin/.../project/AutoJs6ProjectGenerator.kt` 的 `Peer` | 243 起 | 新建项目向导 (P4.2) 的设置面板. 242 上它是接口里必须实现的方法, 不实现就不能在 242 上编译和运行; 本插件没有自己的设置项, 返回空面板 |
| 构造函数 `FileSaverDescriptor(String, String, String...)` | `plugin/.../companion/CompanionDialogs.kt` 的 `chooseOutput` | 251 起 | "制作伴生包" (P9.4) 的保存对话框, 限定 `.aj6pack` 扩展名. 251 起弃用了这个构造函数, 但 242 没有能限定扩展名的替代写法 (P9 实测), 所以保留 |

## 4. 各版本报出的情况

由第 2 节与第 3 节的用法组成, 每个版本报出其中哪些 (数字是 Plugin Verifier 计的处数):

| 版本 | 实验性 | 弃用 | 报出的用法 |
|---|---|---|---|
| 242 (2024.2.6) | 3 | 0 | `ProjectCloseListener` (3 处) |
| 243 (2024.3.7.1) | 3 | 1 | `ProjectCloseListener` (3 处); `ProjectGeneratorPeer.getComponent` |
| 251 (2025.1.7.2) | 3 | 2 | `ProjectCloseListener` (3 处); `ProjectGeneratorPeer.getComponent`, `FileSaverDescriptor` 三参数构造函数 |
| 252 (2025.2.6.4) | 0 | 2 | `ProjectGeneratorPeer.getComponent`, `FileSaverDescriptor` 三参数构造函数 |
| 253 (2025.3.6.2) | 0 | 2 | 同 252 |
| 261 (2026.1.5.1) | 0 | 2 | 同 252 |
| 262 (2026.2.5) | 0 | 3 | 同 252, 加覆盖 `getEditorTabTooltipText` |
| 263 (2026.3) | 0 | 4 | 同 262, 加 `FileEditorManager.openFile` |

262 与 263 是分段补跑的结果 (缓存写满 C 盘之后, 见 `docs/evidence/verify-2026-11-20.md` 第 3 节). 2026-11-23 的复核每个大版本单独一段, 结果同上表.

## 5. 以后的处理

- 新增平台 API 用法时, 先跑 `-PverifyMatrix=full`: 出现内部 API 就换掉; 只是实验性或弃用并且 242 没有替代时, 登记进本文件 (位置, 版本, 理由).
- since-build 提高时 (例如改为 243 或 251), 逐条看本文件的 "替代" 是否已经可用, 能换的换掉并删去对应行.
- 某个版本把这里的用法列为计划移除 (scheduled for removal) 或直接删除时, Plugin Verifier 会报 compatibility problems, 这时要在发布前改掉, 必要时提高 since-build.

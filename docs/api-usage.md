# 平台 API 用法清单 (内部, 实验性, 弃用)

本文件是 ROADMAP P8.1 的交付: Plugin Verifier 在 since-build 242 至当时最新的全部大版本上报出的内部 API, 实验性 API 与弃用 API 用法, 以及保留它们的理由. 在这 8 个大版本上, 1.0.0 与 1.1.0 (加了 3-Probe P9 的调试) 都没有 compatibility problems, 没有内部 API 用法, 也没有计划移除 (scheduled for removal) 的 API 用法; 下面只有实验性与弃用两类, Plugin Verifier 都只记为提示, 不判失败.

核对命令 (发布前跑全矩阵, 日常的 `./gradlew :plugin:verifyPlugin` 只跑 242 与最新版). 1.1.0 起每次都跑两种环境: 默认的 `with` (IDE 自带 JavaScript 与 JavaScript Debugger, 并从 Marketplace 解析可选依赖 LSP4IJ) 与 `-PverifyOptional=without` (离线, 不解析 LSP4IJ; 2025.2 及以前用 Community 版, 所以也没有 JavaScript):

```shell
./gradlew :plugin:printProductsReleases :plugin:verifyPlugin -PverifyMatrix=full
./gradlew :plugin:printProductsReleases :plugin:verifyPlugin -PverifyMatrix=full -PverifyOptional=without
```

报告在 `plugin/build/reports/pluginVerifier/<IDE>/report.html`. 首次结果与环境见 `docs/evidence/verify-2026-11-20.md` (`6689950`); 发布前对最终包的复核见 `docs/evidence/verify-2026-11-23.md` (`d17dd85`, T212), 8 个版本报出的用法与 1.0.0 的清单完全相同, Q97 = B (T209) 新用的 `TextConsoleBuilderImpl.setUsePredefinedMessageFilter` 与 `UrlFilter` 是公开 API, 没有报出. 1.1.0 候选两种环境的全矩阵见 `docs/evidence/verify-2026-11-27.md` (3-Probe P9.4).

## 1. 原则

- 只用公开 API. 内部 API (`@ApiStatus.Internal`, `com.intellij.openapi.*.impl` 里未公开的类等) 会让 verifyPlugin 判失败, 开发过程中遇到的都已换成公开 API (T128 `Application.isExitInProgress()` 改 `AppLifecycleListener`, T139 `StartupManager.runAfterOpened` 改 `postStartupActivity`).
- 新版本才有的替代 API 在 242 上不存在时, 保留旧写法, 记在这里; 等 since-build 提高到替代 API 出现的版本时再换.
- 在 242 上就有替代的弃用调用不保留 (T128 去掉的 `ReadAction.compute`, `Disposer.isDisposed`; P9 去掉的 2 处).
- 1.1.0 候选 (3-Probe P9.4) 的全矩阵报出的 5 处调试代码已换掉: 内部 API `PluginManagerCore.getLoadedPlugins` (263 起; 改为查 id 为 `javascript` 的行断点类型), 计划移除的 `SimpleListCellRenderer.create` (263; 改用仓库的 `TextListRenderer`), 弃用的 `Messages.showChooseDialog` (242 起; 改为 `DialogBuilder` + `ComboBox`), `ReadAction.compute` (261 起; 改为 `Application.runReadAction`), `XDebugSession.getRunContentDescriptor` (261 起; 改为按控制台查 `XDebuggerManager.getDebugSession(ExecutionConsole)`).
- 构建脚本的 `jvmDefault = JvmDefaultMode.NO_COMPATIBILITY` (T70) 让 Kotlin 不给平台接口生成桥方法, 否则 Plugin Verifier 会把桥方法也算作 "覆盖并调用" 平台方法, 报出一批代码里并不存在的内部或弃用用法. 去掉这一行之前先跑一次全矩阵.

## 2. 实验性 API

| 用法 | 位置 | 报出的版本 | 理由 |
|---|---|---|---|
| 接口 `com.intellij.openapi.project.ProjectCloseListener` (引用 1 处, 覆盖 `projectClosing` 与 `projectClosed` 各 1 处, 共 3 处) | `plugin/.../remotefs/copies/RemoteCopyExtensions.kt` 的 `RemoteCopyProjectListener`, 在 `autojs6-remotefs.xml` 登记为监听器 | 242, 243, 251 | 远程文件副本 (P5.2) 要区分 "用户关闭了标签" 与 "关闭项目连带关掉了标签": 后者的副本要保留, 项目重新打开时标签恢复. 它在项目关闭前后各通知一次, 并且只在 242 至 251 标为实验性, 252 起是正式 API (T128 记为 263 已转正), 用法不需要改 |
| LSP4IJ 的类 `com.redhat.devtools.lsp4ij.dap.descriptors.DebugAdapterDescriptorFactory` (引用与构造各 1 处, 调用 `getServerDefinition` 1 处, 覆盖 `canRun`, `isDebuggableFile`, `prepareConfiguration`, `supportsBreakpointType`, `createDebugAdapterDescriptor` 各 1 处, 共 9 处) | `plugin/.../debug/lsp4ij/AutoJs6DebugAdapterFactory.kt`, 在可选依赖配置 `autojs6-debug-lsp4ij.xml` 登记为 LSP4IJ 的 `debugAdapterServer` | 只在 `with` 环境 (解析到 LSP4IJ 时), 242 - 263 全部 | 调试 (3-Probe P9.2, Q33 = A) 经 LSP4IJ 的 DAP 支持接入, 这个工厂类是唯一的入口, LSP4IJ 自己把它标为实验性 (`@ApiStatus.Experimental`), 没有正式的替代. LSP4IJ 是可选依赖, 下限 0.30.0 (T220); 它改动这些方法时, 在 `DebugLsp4ijTest` 与 Plugin Verifier 的 `with` 环境里会先暴露 |

## 3. 弃用 API

| 用法 | 位置 | 报出的版本 | 理由与替代 |
|---|---|---|---|
| `FileEditorManager.openFile(VirtualFile, boolean)` | `plugin/.../remotefs/copies/RemoteCopyOpener.kt` (`open` 的 `onSuccess`) | 263 | 打开从设备取回的副本. 263 把同步的 `openFile` 重载都标为弃用, 替代的是挂起函数 `openFile(file, FileEditorOpenRequest)`, 242 没有. since-build 提高到有该函数的版本后改用它 |
| 覆盖 `EditorTabTitleProvider.getEditorTabTooltipText(Project, VirtualFile)` | `plugin/.../remotefs/copies/RemoteCopyExtensions.kt` 的 `RemoteCopyTabTitle` | 262 起 | 副本标签的提示显示设备名与设备上的路径. 替代的 `getEditorTabTooltipHtml` 242 没有 |
| 覆盖 `ProjectGeneratorPeer.getComponent()` | `plugin/.../project/AutoJs6ProjectGenerator.kt` 的 `Peer` | 243 起 | 新建项目向导 (P4.2) 的设置面板. 242 上它是接口里必须实现的方法, 不实现就不能在 242 上编译和运行; 本插件没有自己的设置项, 返回空面板 |
| 构造函数 `FileSaverDescriptor(String, String, String...)` | `plugin/.../companion/CompanionDialogs.kt` 的 `chooseOutput` | 251 起 | "制作伴生包" (P9.4) 的保存对话框, 限定 `.aj6pack` 扩展名. 251 起弃用了这个构造函数, 但 242 没有能限定扩展名的替代写法 (P9 实测), 所以保留 |
| 构造函数 `CredentialAttributes(serviceName, userName, requestor, isPasswordMemoryOnly)` 的默认参数版本 (Kotlin 写 `CredentialAttributes(serviceName)` 时调用合成的 `<init>(String, String, Class, boolean, int, DefaultConstructorMarker)`) | `plugin/.../debug/AutoJs6DebugSession.kt` 的 `pairingAttributes` | 243 起 | 局域网调试的配对密钥存进 PasswordSafe (3-Probe P9.2, Q122 B). 243 弃用了所有带 `requestor` 的构造函数, 替代的 `CredentialAttributes(String, String?, Boolean, Boolean)` 等 242 没有 (242 上 Kotlin 能用的构造函数都带 `requestor`). since-build 提高到 243 后改用它 |

## 4. 各版本报出的情况

由第 2 节与第 3 节的用法组成, 每个版本报出其中哪些 (数字是 Plugin Verifier 计的处数). 1.1.0 候选 (2026-11-27, `docs/evidence/verify-2026-11-27.md`):

| 版本 | `with` 实验性 | `with` 弃用 | `without` 实验性 | `without` 弃用 | 报出的用法 |
|---|---|---|---|---|---|
| 242 (2024.2.6) | 12 | 0 | 3 | 0 | `ProjectCloseListener` (3 处); LSP4IJ 工厂类 (9 处, 只在 `with`) |
| 243 (2024.3.7.1) | 12 | 2 | 3 | 2 | 同 242; `ProjectGeneratorPeer.getComponent`, `CredentialAttributes` 默认参数构造函数 |
| 251 (2025.1.7.2) | 12 | 3 | 3 | 3 | 同 243, 加 `FileSaverDescriptor` 三参数构造函数 |
| 252 (2025.2.6.5) | 9 | 3 | 0 | 3 | LSP4IJ 工厂类 (9 处, 只在 `with`); 弃用同 251 |
| 253 (2025.3.6.3) | 9 | 3 | 0 | 3 | 同 252 |
| 261 (2026.1.5.2) | 9 | 3 | 0 | 3 | 同 252 |
| 262 (2026.2.5.1) | 9 | 4 | 0 | 4 | 同 252, 加覆盖 `getEditorTabTooltipText` |
| 263 (2026.3.0.1) | 9 | 5 | 0 | 5 | 同 262, 加 `FileEditorManager.openFile` |

1.0.0 (2026-11-20 / 23, 只有一种环境, 当时没有调试代码) 少了 LSP4IJ 工厂类与 `CredentialAttributes` 两项: 实验性 242 - 251 各 3, 252 起 0; 弃用 242 至 263 依次为 0, 1, 2, 2, 2, 2, 3, 4. 当时的 262 与 263 是分段补跑的结果 (缓存写满 C 盘之后, 见 `docs/evidence/verify-2026-11-20.md` 第 3 节); 2026-11-23 的复核每个大版本单独一段, 结果相同.

## 5. 以后的处理

- 新增平台 API 用法时, 先跑 `-PverifyMatrix=full` (两种环境): 出现内部 API 就换掉; 只是实验性或弃用并且 242 没有替代时, 登记进本文件 (位置, 版本, 理由).
- since-build 提高时 (例如改为 243 或 251), 逐条看本文件的 "替代" 是否已经可用, 能换的换掉并删去对应行.
- 某个版本把这里的用法列为计划移除 (scheduled for removal) 或直接删除时, Plugin Verifier 会报 compatibility problems, 这时要在发布前改掉, 必要时提高 since-build.

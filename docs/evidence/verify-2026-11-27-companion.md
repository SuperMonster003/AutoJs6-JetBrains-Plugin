# Plugin Verifier 全矩阵 (1.1.0 候选, 补伴生包后, 两种环境, 2026-11-27)

ROADMAP P10.4 (Q102 = 伴生包补齐并入 1.1.0): 1.1.0 的调试部分由 3-Probe P9.4 打过候选并校验 (`verify-2026-11-27.md`, `f032696`). P10 在同一版本上加了伴生包的插件列表, 按设备进度与安全取消 (`cfbd567`), 所以对最终代码重打候选 zip, 按同样的分段与两种环境重跑全矩阵. 做法与环境的说明见 `verify-2026-11-27.md` 第 1 节与 `docs/releasing.md`, 这里只写这一次的结果.

## 1. 候选与环境

- 插件: `io.github.supermonster003.autojs6.jetbrains` 1.1.0 (候选, 未签名, 未上传): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5136366 字节, SHA-256 `eb9d64fc09cfa5b1618ce6769a3b41f5743a40a260a56987e2e3d7cb5f2912e3`. 由 `cfbd567` (master, 基点 `1b29f1f` 之上只有伴生包的提交) 构建: 先在构建工作机上 `:plugin:check :plugin:compileUiTestKotlin :plugin:buildPlugin` (16:42 - 16:45), 校验时本机重打一次, 两次的 zip 逐字节相同 (zip 条目的时间戳固定). 与 3-Probe 的候选 (5084470 字节, `eeca3341...`) 相比多了伴生包的代码与文案.
- 同一份代码的单测与平台测试 (工作机, IU 2024.2.6, LSP4IJ 0.30.0): `:plugin:test` 309 个用例 (跳过 4, 都是 `CompanionRealCliTest`, 没有设命令行的环境变量; 它在本机另跑, 4 / 4 通过), `testWithoutJavaScript` 5, `testWithoutLsp4ij` 295 (跳过 4), 失败 0.
- Plugin Verifier 1.411, IntelliJ Platform Gradle Plugin 2.20.1, Gradle 9.8.2, JDK 21.
- 矩阵: `printProductsReleases -PverifyMatrix=full` 仍是 8 个版本: 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.5, 2025.3.6.3, 2026.1.5.2, 2026.2.5.1, 2026.3.0.1 (与 3-Probe 那一次相同).
- 命令 (经构建闸门, 本机, 两种环境, 每次之后检查 C 盘与 E 盘; `with` 的 262 与 263 分开跑, 原因见 `verify-2026-11-27.md` 第 2 节):

  ```shell
  ./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=<大版本> -PverifyUntil=<大版本>.* -PverifyOptional=with|without -PpluginVerifierHome=E:/.cache/jb-p10-verifier --no-daemon
  ```

## 2. 结论

16 次校验都是 Compatible: 没有 compatibility problems, 没有内部 API, 没有计划移除的 API. 每个版本的弃用与实验性用法数与 3-Probe 的候选完全相同, 伴生包的改动没有新增任何平台 API 用法 (实验性的仍是 LSP4IJ 的 `DebugAdapterDescriptorFactory`, 只在 `with` 环境; 弃用的见 `docs/api-usage.md` 第 4 节). `without` 环境里 LSP4IJ 为 `com.redhat.devtools.lsp4ij (optional): Unavailable`.

| 版本 | `with` 的 IDE | 弃用 | 实验性 | `without` 的 IDE | 弃用 | 实验性 |
|---|---|---|---|---|---|---|
| 242 (2024.2.6) | IU-242.26775.15 | 0 | 12 | IC-242.26775.15 | 0 | 3 |
| 243 (2024.3.7.1) | IU-243.28141.41 | 2 | 12 | IC-243.28141.41 | 2 | 3 |
| 251 (2025.1.7.2) | IU-251.29188.72 | 3 | 12 | IC-251.29188.72 | 3 | 3 |
| 252 (2025.2.6.5) | IU-252.28539.166 | 3 | 9 | IC-252.28539.166 | 3 | 0 |
| 253 (2025.3.6.3) | IU-253.33813.120 | 3 | 9 | 同左 | 3 | 0 |
| 261 (2026.1.5.2) | IU-261.27258.169 | 3 | 9 | 同左 | 3 | 0 |
| 262 (2026.2.5.1) | IU-262.12573.58 | 4 | 9 | 同左 | 4 | 0 |
| 263 (2026.3.0.1) | IU-263.7307.353 | 5 | 9 | 同左 | 5 | 0 |

用时 (每次的总用时, 含 Gradle 启动与 IDE 准备): `with` 242 - 243 152 s (含本机重打候选), 251 - 252 212 s, 253 - 261 475 s, 262 444 s, 263 921 s (后三次主要是 Plugin Verifier 从 Marketplace 下载依赖插件, 缓存是新建的); `without` 四次 39 s, 52 s, 65 s, 78 s (离线, 不下载). 全部在 16:46 - 17:27 之间依次运行, 一次通过.

## 3. 磁盘

- Plugin Verifier 的缓存 `E:/.cache/jb-p10-verifier` 跑完是 3.3 GB, `-without` 是 0; 两个目录在会话结束时删除.
- 被校验的 IDE 已在 Gradle 缓存里 (3-Probe 当天下载), 这次没有新下载. C 盘全程 20 GB (本机下限 10 GB), E 盘在 89 - 96 GB 之间 (同时还有其他会话在用), 其中 3.3 GB 是上面的 Plugin Verifier 缓存.

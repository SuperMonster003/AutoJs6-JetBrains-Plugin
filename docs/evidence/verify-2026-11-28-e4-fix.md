# Plugin Verifier 全矩阵 (1.1.0 候选, 目检修正后, 两种环境, 2026-11-28)

3-Probe 批次 21 卡片 B (probe-jb-e4-fix): 维护者 2026-11-27 在 Sony XQ-DQ72 上目检 1.1.0 候选 (`4e1197e`, [目检记录](../../../AutoJs6-Plugin-Three-Probe-Debugger/docs/dev/evidence/jb-manual-e4-20261127/results.md)) 后, 调试部分修了 7 处 (3-Probe ROADMAP T310 - T316, 本仓库 `53129ab`), 加了真机 E3 用例 (`6133e03`) 与两项协议单测 (`e92d0bd`). 对 `6133e03` 重打 1.1.0 候选 zip, 按 `verify-2026-11-27-companion.md` 第 1 节同样的分段与两种环境重跑全矩阵. 做法与环境的说明见 `verify-2026-11-27.md` 第 1 节与 `docs/releasing.md`, 这里只写这一次的结果. 此前的候选 (`4e1197e`, 5137035 字节, SHA-256 `b60a513b1e90e53571d09535db4e9242091c4ccb01410ac23a1e0e9e532f1715`) 作废.

## 1. 候选与环境

- 插件: `io.github.supermonster003.autojs6.jetbrains` 1.1.0 (候选, 未签名, 未上传): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5150782 字节, SHA-256 `f8ee5b30d6a8e8894909282e45beafa285cd765a85f3f03c1468d8cd9e0cea20`. 由 `6133e03` 在本机 `:plugin:buildPlugin` 构建 (2026-11-28 09:29); `e92d0bd` 只改 `protocol` 的测试, 不影响 zip. `unzip -t` 通过 (CRC 无误); 包内描述符: id `io.github.supermonster003.autojs6.jetbrains`, 版本 1.1.0, since-build 242, 可选依赖 JavaScript, JSON 与 LSP4IJ; 包内 bundle 含本轮的新文案 (配对被拒 / 超时, chrome://inspect, 项目保存进度). 每段校验前核对 SHA-256, 全程不变.
- 同一份代码的测试 (本机, IU 2024.2.6, LSP4IJ 0.30.0, `6133e03`): `:plugin:test` 315 个用例 (跳过 4, 都是 `CompanionRealCliTest`, 没有设命令行的环境变量), `testWithoutJavaScript` 6, `testWithoutLsp4ij` 295 (跳过 4), `:protocol:test` 144 (跳过 1), 失败 0. 构建工作机上同一条命令两次在开始前报 "Could not connect to the Gradle daemon" (守护进程已启动, 客户端连不上, 闸门没有当作环境问题改在本机重跑), 所以改用 `BUILD_GATE_LOCAL=1` 在本机跑. 补了两项协议单测后 (`e92d0bd`), `:protocol:test` 在工作机上 146 项, 失败 0.
- Linux: 构建工作机的 WSL (Ubuntu 24.04, Temurin 21.0.13, `53129ab` 的导出副本) 直接跑 `:protocol:test` 两次都是 144 项中 5 项失败, 失败的用例每次不同, 全是 `Harness.connect` 连 127.0.0.1 的新监听端口时 1000 ms 超时. 用不依赖本仓库代码的 Python 探测确认是环境: 这台 WSL 是 `networkingMode=mirrored`, 对新开的回环监听端口连接, 500 次里 55 次超过 1 秒; 对同一个监听端口连 2000 次没有一次超时; 放进私有网络命名空间 (`unshare -rn`) 后 500 次 0 超时. 在私有网络命名空间里跑 `:protocol:test --offline`: 144 项, 143 通过, 1 跳过 (`ProjectSyncTest` 的大小写不敏感文件系统用例, Linux 上本应跳过), 0 失败. GitHub Actions 的 Ubuntu 运行 46025666831 (`881fcb4`) 全部通过; `881fcb4` 的 `awaitLoopbackPortClosed` 改的是测试的假设 (Linux 上关闭的监听套接字要稍后才拒绝新连接), 不是中继的缺陷.
- 真机 E3 (G8441 `BH900ASK9E`, Android 9; AutoJs6 6.8.1 (6642) 的隔离构建, 含宿主 `c9a3a53fc`; 3-Probe Debugger 1.1.0 debug `85cbd6e`; TypeScript Engine 0.7.1; Node.js 运行时插件 2.2.0 (415)): `DebugRealDeviceE3Test` (`AUTOJS6_E3_TS=1`) 64 / 64 PASS, `DebugRealDeviceE3WithoutJavaScriptTest` 26 / 26 PASS. 覆盖与手测清单的分工见 3-Probe 看板笔记 `notes/3-probe/jb-debug-manual-checklist.md` 与 `jb-node-rel-manual-checklist.md`. 跑完设备装回原宿主 (sha256 与备份一致), 卸载了测试装的 3-Probe Debugger 与 TypeScript Engine.
- Plugin Verifier 1.411, IntelliJ Platform Gradle Plugin 2.20.1, Gradle 9.8.2, JDK 21.
- 矩阵: 与 2026-11-27 相同的 8 个版本: 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.5, 2025.3.6.3, 2026.1.5.2, 2026.2.5.1, 2026.3.0.1.
- 命令 (经构建闸门, 本机, 两种环境依次运行, 每段之后检查 C 盘与 E 盘; `with` 的 262 与 263 分开跑):

  ```shell
  ./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=<大版本> -PverifyUntil=<大版本>.* -PverifyOptional=with|without -PpluginVerifierHome=E:/.cache/probe-jb-e4-fix-verifier --no-daemon
  ```

## 2. 结论

16 次校验都是 Compatible: 没有 compatibility problems, 没有内部 API, 没有计划移除的 API. 每个版本的弃用与实验性用法数与 `4e1197e` 的候选逐格相同, 本轮的修正没有新增平台 API 用法 (实验性的仍是 LSP4IJ 的 `DebugAdapterDescriptorFactory`, 只在 `with` 环境; 弃用的见 `docs/api-usage.md` 第 4 节). 8 份 `with` 报告的 `dependencies.txt` 都解析到 LSP4IJ 0.30.1, 8 份 `without` 报告都是 `com.redhat.devtools.lsp4ij (optional): Unavailable`.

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

用时 (每段的 Gradle 总用时): `with` 242 - 243 1m35s, 251 - 252 2m37s, 253 - 261 6m45s, 262 8m18s, 263 7m30s (后三段主要是 Plugin Verifier 从 Marketplace 下载依赖插件, 缓存是新建的); `without` 四段 34s, 43s, 53s, 1m11s (离线, 不下载). 全部在 09:29 - 10:00 之间依次运行, 一次通过.

## 3. 磁盘

- Plugin Verifier 的缓存 `E:/.cache/probe-jb-e4-fix-verifier` 跑完是 3.0 GB, `-without` 是 0; 两个目录在会话结束时删除.
- 被校验的 IDE 已在 Gradle 缓存里, 这次没有新下载. C 盘全程 18.9 GB (本机下限 10 GB), E 盘在 95.6 - 98.8 GB 之间.

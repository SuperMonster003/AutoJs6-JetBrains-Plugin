# Plugin Verifier 全矩阵 (1.1.0 候选, 发送大帧时的心跳与折叠通知修正后, 两种环境, 2026-11-30)

3-Probe 批次 24 卡片 A (probe-jb-ci-requests): 上一个候选 (`0ea6bc8`, 见 `verify-2026-11-30-node-wait.md`) 之后有两处产品改动: 折叠的 Node.js 通知第一句就是 chrome://inspect 的操作, 脚本名再长也不会把它挤出去 (Codex, `78a6ce6`, 维护者在 G8441 上复测通过), 以及发送大帧时设备还在收就不按失联断开 (3-Probe ROADMAP Q239, T325, `a9f2879`). `1a7c3ca` 只改测试 (ubuntu CI 间歇失败的修复, T323 / T324). 对 `a9f2879` 重打 1.1.0 候选 zip, 按 `verify-2026-11-27-companion.md` 第 1 节同样的分段与两种环境重跑全矩阵. 做法与环境的说明见 `verify-2026-11-27.md` 第 1 节与 `docs/releasing.md`, 这里只写这一次的结果. 此前的候选 (`0ea6bc8`, 5154161 字节, SHA-256 `6b26f939699da2e5931916ff94fda6935ebe691a343a6d1450173aefa4d356f7`, 留在 `plugin/build/manual-candidates/1.1.0-6b26f939/`) 与复测用的手测包 (`plugin/build/manual-candidates/1.1.0-d6fc2069/`, `78a6ce6`, 5154063 字节, SHA-256 `d6fc20694a8dd6aa338beaf8213abb608f33b213a94d746785915b5a942d7794`, 没有跑过 Verifier) 都被取代.

## 1. 候选与环境

- 插件: `io.github.supermonster003.autojs6.jetbrains` 1.1.0 (候选, 未签名, 未上传): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5156847 字节, SHA-256 `6f2c41d79a2726c5e15e8dc6bb39e7d2501bf92e7acb4a0f6fc410550a0ef0c2`. 由 `a9f2879` 在本机 `:plugin:buildPlugin` 构建 (2026-11-30 14:13). `unzip -t` 通过 (CRC 无误); 包内描述符: id `io.github.supermonster003.autojs6.jetbrains`, 版本 1.1.0, since-build 242, 可选依赖 JavaScript, JSON 与 LSP4IJ; `change-notes` 含本轮的修复一条, 包内 bundle 含 `78a6ce6` 的新文案. 每段校验之后核对 SHA-256, 全程不变.
- 同一份代码的测试 (本机, 与 CI 相同的 `build :plugin:buildPlugin :plugin:verifyPluginProjectConfiguration`, 不用构建缓存, IU 2024.2.6, LSP4IJ 0.30.0): `:protocol:test` 150 个用例 (跳过 1, 大小写敏感文件系统的一项), `:plugin:test` 317 (跳过 4, 都是 `CompanionRealCliTest`, 没有设命令行的环境变量), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 296 (跳过 4), 失败 0. Linux (Ubuntu 24.04, Zulu 21.0.13, 与 CI 相同) 上 `:protocol:test` 3 轮各 150 (跳过 1), 失败 0; 此前间歇失败的 `DeviceRequestsTest.withoutChunkedSupportFilesGoInOneRequest` 空闲与负载 (4 核加 8 个忙循环) 各 50 / 50 通过 (修复前负载下 50 次 18 次失败). `generate_markdown.py --check` (10 种语言, 21 个文件) 与 `.python/tests` 13 项通过.
- 真机 E3 (G8441 `BH900ASK9E`, Android 9, AutoJs6 6.8.1 (6642), 不装包, 无点按, 设备状态还原):
  - `SlowLinkRealDeviceE3Test` 13 / 13 PASS: adb forward 加测试内的中转, 往设备方向 1 MiB/s; 36 MiB 不可压缩的项目 36 秒传完, 连接保持, 一个 ping 排在归档之后, 设备上的文件 md5 一致, 之后心跳照常. 修复前的代码 (`1a7c3ca`) 在同一台设备上第 29 秒以 `HeartbeatTimeout` 断开 (已传 29790 KiB).
  - `ProjectRealDeviceE3Test` 36 / 36 PASS, `RealDeviceE3Test` 28 / 28 PASS (两种连接方式, 配对, 重连, `bye`; 这一项补上了插件版本, T188, 否则 6.8.1 的宿主在客户端模式拒绝测试环境的 `unknown`).
- Plugin Verifier 1.411, IntelliJ Platform Gradle Plugin 2.20.1, Gradle 9.8.2, JDK 21.
- 矩阵: 与 2026-11-27 相同的 8 个版本: 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.5, 2025.3.6.3, 2026.1.5.2, 2026.2.5.1, 2026.3.0.1.
- 命令 (经构建闸门, 本机, 两种环境依次运行, 每段之后检查 C 盘与 E 盘; 262 与 263 分开跑):

  ```shell
  ./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=<大版本> -PverifyUntil=<大版本>.* -PverifyOptional=with|without -PpluginVerifierHome=E:/.cache/probe-jb-ci-requests/verifier --no-daemon
  ```

## 2. 结论

16 次校验都是 Compatible: 没有 compatibility problems, 没有内部 API, 没有计划移除的 API. 每个版本的弃用与实验性用法数与 `0ea6bc8` 的候选逐格相同, 本轮的改动没有新增平台 API 用法 (实验性的仍是 LSP4IJ 的 `DebugAdapterDescriptorFactory`, 只在 `with` 环境; 弃用的见 `docs/api-usage.md` 第 4 节). 8 份 `with` 报告的 `dependencies.txt` 都解析到 LSP4IJ 0.30.1, 8 份 `without` 报告都是 `com.redhat.devtools.lsp4ij (optional): Unavailable`.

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

用时 (每段含 Gradle 启动): `with` 242 - 243 2m38s, 251 - 252 2m34s, 253 - 261 7m48s, 262 13m04s, 263 8m26s (主要是 Plugin Verifier 从 Marketplace 下载依赖插件, 缓存是新建的); `without` 242 - 243 41s, 251 - 253 1m19s, 261 - 262 1m02s, 263 1m06s (离线, 不下载). 全部在 14:15 - 14:55 之间依次运行, 一次通过.

## 3. 磁盘

- Plugin Verifier 的缓存 `E:/.cache/probe-jb-ci-requests/verifier` 跑完是 3.2 GB, `-without` 是 0; 两个目录在会话结束时删除.
- 被校验的 IDE 已在 Gradle 缓存里, 这次没有新下载. C 盘全程 19 GB (本机下限 10 GB), E 盘在 95 - 99 GB 之间.

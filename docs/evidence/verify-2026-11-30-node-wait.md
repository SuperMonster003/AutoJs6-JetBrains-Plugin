# Plugin Verifier 全矩阵 (1.1.0 候选, Node.js 手动附加与保存进度修正后, 两种环境, 2026-11-30)

3-Probe 批次 22 卡片 A (probe-jb-node-wait): 维护者 2026-11-29 手测 1.1.0 候选 (`6133e03`) 之后的两处修正: 项目保存进度在折叠的状态栏也看得到 (Codex, `5412032`, 3-Probe ROADMAP T318), 没有 JavaScript 调试器的 IDE 调试 Node.js 脚本时通知与调试控制台写明 chrome://inspect 里条目的样子并按端口找, 等待由 30 秒放宽到 120 秒 (Q235 / Q236, T317, `0ea6bc8`). 对 `0ea6bc8` 重打 1.1.0 候选 zip, 按 `verify-2026-11-27-companion.md` 第 1 节同样的分段与两种环境重跑全矩阵. 做法与环境的说明见 `verify-2026-11-27.md` 第 1 节与 `docs/releasing.md`, 这里只写这一次的结果. 此前的候选 (`6133e03`, 5150782 字节, SHA-256 `f8ee5b30d6a8e8894909282e45beafa285cd765a85f3f03c1468d8cd9e0cea20`) 与第 5 项复测用的手测包 (`plugin/build/manual-candidates/1.1.0-715bb1e4/`, 5151844 字节, SHA-256 `715bb1e4a18e96e8593ed8fa1c42ce6a551fcda7f821ebd58bbaafdb5e5b0a02`) 都被取代.

## 1. 候选与环境

- 插件: `io.github.supermonster003.autojs6.jetbrains` 1.1.0 (候选, 未签名, 未上传): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5154161 字节, SHA-256 `6b26f939699da2e5931916ff94fda6935ebe691a343a6d1450173aefa4d356f7`. 由 `0ea6bc8` 在本机 `:plugin:buildPlugin` 构建 (2026-11-30 01:02). `unzip -t` 通过 (CRC 无误); 包内描述符: id `io.github.supermonster003.autojs6.jetbrains`, 版本 1.1.0, since-build 242, 可选依赖 JavaScript, JSON 与 LSP4IJ; 包内 bundle 含本轮的新文案 (端口, 条目的样子, Configure...). 每段校验之后核对 SHA-256, 全程不变.
- 同一份代码的测试 (构建工作机, IU 2024.2.6, LSP4IJ 0.30.0, `0ea6bc8`): `:protocol:check` 146 个用例 (跳过 0), `:plugin:check` 的 `test` 316 (跳过 4, 都是 `CompanionRealCliTest`, 没有设命令行的环境变量), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 295 (跳过 4), 失败 0; `:plugin:verifyPluginProjectConfiguration` 通过. `generate_markdown.py --check` (10 种语言, 21 个文件) 与 `.python/tests` 13 项通过.
- 真机 E3 (G8441 `BH900ASK9E`, Android 9; 3-Probe Debugger 1.1.0 debug, 3-Probe `d7ad2fb` 的代码 (提交前的构建, 构建号 92); Node.js 运行时插件 2.2.0):
  - AutoJs6 6.8.1 (6642) 的隔离构建 (宿主 `9c24b17a8` 加 `5c5e1abd6` 的改动, 官方签名, 临时覆盖安装): `DebugRealDeviceE3WithoutJavaScriptTest` 34 / 34 PASS, 其中 Node.js 手动附加: 通知与控制台同文并写 120 秒, 事件报告 120 秒, `/json/list` 的 title 是 `Node.js[<进程号>]`, url 是 `file://` (Chrome 显示成 `file:///`), 点 Debug 后第 45 秒仍在等待, CDP 客户端此时附加, 停在第 1 行, Sources 里有脚本名, 会话随脚本结束; `DebugRealDeviceE3Test` 57 / 57 PASS (两次 Node.js 自动附加都是 30 秒; TypeScript 一项没有设 `AUTOJS6_E3_TS=1`, 跳过).
  - 设备原有的 AutoJs6 6.8.1 (6642, 2026-11-28, 不认识等待参数): `DebugRealDeviceE3WithoutJavaScriptTest` (`AUTOJS6_E3_NODE_WAIT=30`) 33 / 33 PASS, 通知, 控制台与事件都是 30 秒.
  - 跑完装回原宿主 (sha256 `c0bdd5844ccade475de1b005ef8bb9032f9344be7bd333492140e38374a7f113` 与备份一致), 卸载了 3-Probe Debugger.
- Plugin Verifier 1.411, IntelliJ Platform Gradle Plugin 2.20.1, Gradle 9.8.2, JDK 21.
- 矩阵: 与 2026-11-27 相同的 8 个版本: 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.5, 2025.3.6.3, 2026.1.5.2, 2026.2.5.1, 2026.3.0.1.
- 命令 (经构建闸门, 本机, 两种环境依次运行, 每段之后检查 C 盘与 E 盘; `with` 的 262 与 263 分开跑):

  ```shell
  ./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=<大版本> -PverifyUntil=<大版本>.* -PverifyOptional=with|without -PpluginVerifierHome=E:/.cache/probe-jb-node-wait/verifier --no-daemon
  ```

## 2. 结论

16 次校验都是 Compatible: 没有 compatibility problems, 没有内部 API, 没有计划移除的 API. 每个版本的弃用与实验性用法数与 `6133e03` 的候选逐格相同, 本轮的两处修正没有新增平台 API 用法 (实验性的仍是 LSP4IJ 的 `DebugAdapterDescriptorFactory`, 只在 `with` 环境; 弃用的见 `docs/api-usage.md` 第 4 节). 8 份 `with` 报告的 `dependencies.txt` 都解析到 LSP4IJ 0.30.1, 8 份 `without` 报告都是 `com.redhat.devtools.lsp4ij (optional): Unavailable`.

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

用时 (每段含 Gradle 启动): `with` 242 - 243 1m43s, 251 - 252 2m58s, 253 - 261 7m32s, 262 6m57s, 263 12m50s (后三段主要是 Plugin Verifier 从 Marketplace 下载依赖插件, 缓存是新建的); `without` 四段 39s, 48s, 1m15s, 1m34s (离线, 不下载). 全部在 01:03 - 01:39 之间依次运行, 一次通过.

## 3. 磁盘

- Plugin Verifier 的缓存 `E:/.cache/probe-jb-node-wait/verifier` 跑完是 3.3 GB, `-without` 是 0; 两个目录在会话结束时删除.
- 被校验的 IDE 已在 Gradle 缓存里, 这次没有新下载. C 盘全程 19 - 20 GB (本机下限 10 GB), E 盘在 97 - 101 GB 之间.

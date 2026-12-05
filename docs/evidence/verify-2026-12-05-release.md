# Plugin Verifier 全矩阵与真机 E3 (1.1.0 发布包, 两种环境, 2026-12-05)

3-Probe 批次 26 卡片 C (probe-rel-jetbrains): 1.1.0 发布前的最后一次重建. 上一个候选 (`a9f2879`, 见 `verify-2026-11-30-slow-link.md`) 之后的改动: 文档地址从 docs.autojs6.com 改为 supermonster003.github.io/AutoJs6-Documentation (`a54947a`, finale ROADMAP P3), 插件描述与 README 的停更说明 (`d0985f7`, finale 告别文字 8c / 8d), 随附的声明文件 `@sm003/autojs6-dts` 4.87.0 -> 4.88.0 (`be809c9`), changelog 1.1.0 的发布日期 2026/12/05 与两条新条目 (`1c26ee1`), 以及只改测试的真机 E3 兼容 (`6ea3abe`: 宿主是 release 版时助手脚本改放共享的 Download 目录). 做法与环境的说明见 `verify-2026-11-27.md` 第 1 节与 `docs/releasing.md`, 这里只写这一次的结果. `a9f2879` 的候选 (5156847 字节, SHA-256 `6f2c41d7...0ef0c2`) 被取代.

## 1. 候选与环境

- 插件: `io.github.supermonster003.autojs6.jetbrains` 1.1.0 (发布候选, 未签名): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5426536 字节, SHA-256 `30fbefd98ff1b52367649323744365c7884a2333fb47cefdd41f995c033213d6`. 由 `6ea3abe` 在本机 `:plugin:buildPlugin` 构建 (2026-12-05 02:33), `:plugin:verifyPluginProjectConfiguration` 通过. `zipfile.testzip()` 通过; 包内描述符: 版本 1.1.0, since-build 242, 描述的英文与中文部分都以停更说明开头, `change-notes` 的日期 2026/12/05; 包内 `declarations/autojs6-dts.properties` 是 4.88.0 (integrity 与 npm registry 的 `dist.integrity` 一致, 也与下载的压缩包的 sha512 一致); 两处文档地址 (`DebugMessages.DEBUG_DOCS_URL`, `ViewDocumentAction.DOCS_URL`) 是新地址. 包体比上一个候选大 269689 字节, 主要是 4.88.0 的声明文件. 每段校验之后核对 SHA-256, 全程不变.
- 同一份代码的测试 (本机, `:plugin:cleanCompileTestKotlin check`, IU 2024.2.6, LSP4IJ 0.30.0): `:protocol:test` 150 个用例 (跳过 1, 大小写敏感文件系统的一项), `:plugin:test` 317 (跳过 4, 都是 `CompanionRealCliTest`), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 296 (跳过 4), 失败 0. 先在工作机上跑的那一次有 5 项失败: `CompanionServiceTest` 3 项与 `DebugNodeAttachTest` 1 项是工作机繁忙时的计时失败 (本机通过); `HttpBridgeTest.testCommandsRunTheirActionsAfterTheirPathsAreChecked` 是增量编译没有重编测试类, 期望值仍是内联的旧常量 `https://docs.autojs6.com/`, 加 `:plugin:cleanCompileTestKotlin` 后通过 (CI 是全新构建, 不受影响). Linux (工作机 WSL, Ubuntu 24.04, Zulu 21.0.13.1, 与 CI 相同的发行版) 上 `:protocol:test --rerun --no-build-cache` 3 轮各 150 (跳过 1), 失败 0. `generate_markdown.py --check` (10 种语言, 21 个文件) 与 `.python/tests` 13 项通过.
- Plugin Verifier 1.411, IntelliJ Platform Gradle Plugin 2.20.1, Gradle 9.8.2, JDK 21.
- 矩阵: 8 个版本, 两个比上一次新: 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.5, 2025.3.6.3, 2026.1.5.2, 2026.2.6 (上一次 2026.2.5.1), 2026.3.1 (上一次 2026.3.0.1). 维护者 2026-11-30 清过 Gradle 缓存里为全矩阵下载的 IDE, 这次除 2024.2.6 外都重新下载.
- 命令 (经构建闸门, 本机, 两种环境依次运行, 每段之后检查磁盘与 zip 的 SHA-256; 262 与 263 分开跑):

  ```shell
  ./gradlew :plugin:verifyPlugin -PverifyMatrix=full -PverifySince=<大版本> -PverifyUntil=<大版本>.* -PverifyOptional=with|without -PpluginVerifierHome=E:/.cache/probe-rel-jetbrains/verifier --no-daemon
  ```

## 2. 结论

16 次校验都是 Compatible: 没有 compatibility problems, 没有内部 API, 没有计划移除的 API. 每个版本的弃用与实验性用法数与 `a9f2879` 的候选逐格相同 (262 / 263 是新的小版本, 数目也与上一次的 262 / 263 相同), 本轮的改动没有新增平台 API 用法. 8 份 `with` 报告的 `dependencies.txt` 都解析到 LSP4IJ 0.30.2 (Marketplace 上的最新版, 上一次是 0.30.1), 8 份 `without` 报告都是 `com.redhat.devtools.lsp4ij (optional): Unavailable`.

| 版本 | `with` 的 IDE | 弃用 | 实验性 | `without` 的 IDE | 弃用 | 实验性 |
|---|---|---|---|---|---|---|
| 242 (2024.2.6) | IU-242.26775.15 | 0 | 12 | IC-242.26775.15 | 0 | 3 |
| 243 (2024.3.7.1) | IU-243.28141.41 | 2 | 12 | IC-243.28141.41 | 2 | 3 |
| 251 (2025.1.7.2) | IU-251.29188.72 | 3 | 12 | IC-251.29188.72 | 3 | 3 |
| 252 (2025.2.6.5) | IU-252.28539.166 | 3 | 9 | IC-252.28539.166 | 3 | 0 |
| 253 (2025.3.6.3) | IU-253.33813.120 | 3 | 9 | 同左 | 3 | 0 |
| 261 (2026.1.5.2) | IU-261.27258.169 | 3 | 9 | 同左 | 3 | 0 |
| 262 (2026.2.6) | IU-262.13037.15 | 4 | 9 | 同左 | 4 | 0 |
| 263 (2026.3.1) | IU-263.8311.190 | 5 | 9 | 同左 | 5 | 0 |

用时 (每段含 Gradle 启动与 IDE 下载): `with` 242 - 243 4m52s, 251 - 252 8m17s, 253 - 261 11m42s, 262 9m29s, 263 10m01s; `without` 242 - 243 2m21s, 251 - 253 5m45s, 261 - 262 58s, 263 1m01s. 全部在 02:34 - 03:28 之间依次运行, 一次通过.

## 3. 真机 E3 (G8441, 3-Probe Debugger 1.1.0 发布包)

- 设备: Sony G8441 `BH900ASK9E`, Android 9; 已公开的 AutoJs6 6.8.1 (7732, release 版, `run-as` 报 package not debuggable), Node.js 运行时插件 2.2.0 (415). 3-Probe Debugger 用 3-Probe 卡交接的 1.1.0 候选 (与将要发布的同一份字节, 提交 `c2ff9ab`, versionCode 106): release 包 `autojs6-plugin-three-probe-debugger-v1.1.0-ee05269e.apk` (SHA-256 `409137c7...49cd5`, 官方证书), 需要 E2E 控制接收器的一项另用同一提交的 debug 包 (SHA-256 `1760e143...0ae0`, 同为官方证书). 3-Probe 由测试在运行前安装, 结束后卸载. 测试代码是 `6ea3abe` 加 HttpBridge 的标记修正 (见下), 在导出副本里本机运行 (设了 `AUTOJS6_E3_SERIAL`, 闸门留在本机). 2026-12-05 11:14 - 11:30, 没有点按手机.
- 发布版宿主: 助手脚本原来靠 `run-as` 放进宿主的私有目录, 公开的 6.8.1 是 release 版, 所以 `6ea3abe` 改为 `run-as` 不可用时从共享的 `/sdcard/Download` 运行 (答复后即删), HttpBridge 的项目缓存改由助手计数与删除. 第一次跑 HttpBridge 时 "没有残留" 一项报 1 个项目缓存: 缓存其实已删, 是计数那次读到了删除那次留在 logcat 里的标记行 (`logcat -c` 没有及时清掉); 改为每次运行用独立的标记后 16 / 16.

| 测试 (任务) | 3-Probe | 结果 |
|---|---|---|
| `RealDeviceE3Test` (`test`) | 不用 | 28 / 28 PASS (两种连接方式, 配对, 重连, `bye`) |
| `ProjectRealDeviceE3Test` (`test`) | 不用 | 36 / 36 PASS |
| `RemoteFsRealDeviceE3Test` (`test`) | 不用 | 60 / 60 PASS |
| `HttpBridgeRealDeviceE3Test` (`test`) | 不用 | 16 / 16 PASS (修正标记之后) |
| `SlowLinkRealDeviceE3Test` (`test`) | 不用 | 13 / 13 PASS (往设备方向 1 MiB/s, 36 MiB 的项目传完, 连接保持) |
| `DebugStoppedProbeRealDeviceE3Test` (`test`) | release 包 | 21 / 21 PASS (新装的 3-Probe 处于停止状态时的提示, 打开插件中心的开关后能调试) |
| `DebugRealDeviceE3Test` (`test`) | release 包 | 53 PASS, 1 FAIL, 1 SKIP: FAIL 是配对超时一项要 debug 包的 E2E 别名 (release 包没有接收器, 预期) |
| `DebugRealDeviceE3Test` (`test`) | debug 包 | 59 PASS, 0 FAIL, 1 SKIP (含配对超时: 90 秒后结束, 控制台说明一次, 一条通知) |
| `DebugRealDeviceE3WithoutJavaScriptTest` (`testWithoutJavaScript`) | release 包 | 36 / 36 PASS (含 Node.js 经 Chrome DevTools: 等待 120 秒, 第 45 秒附加) |

- SKIP 的是 TypeScript 单步 (没有设 `AUTOJS6_E3_TS`, 设备上没有 TypeScript Engine); 3-Probe 卡已在同一台设备, 同一宿主与同一个 3-Probe 候选上验过 TypeScript 单步 (12 / 12).
- 还原: 测试在宿主的项目缓存 (`cache/remote_project`) 留下 6 个目录 (本次运行建的, 运行项目时宿主自己解压的), 用助手同样的办法删除; 已装的包, 无障碍设置, `/data/local/tmp` 与 `/sdcard/Download` 与用前一致, adb forward / reverse 0 条, 宿主未换.

## 4. 磁盘

- Plugin Verifier 的缓存 `E:/.cache/probe-rel-jetbrains/verifier` 跑完是 3.3 GB, `-without` 是 0; 两个目录在会话结束时删除.
- 重新下载的 IDE 在 Gradle 缓存里 (安装包 10 个与解压目录, 合计约 53 GB, `clean_ide_cache.py` 预演的数字), 留给维护者决定是否清理. C 盘全程 42 GB (本机下限 10 GB), E 盘从 204 GB 降到 148 GB.

# 调试接入说明 (给 3-Probe P9)

本文件是 ROADMAP P8.6 (T31) 的交付: 3-Probe Debugger 路线图的 P9 (JetBrains 插件 1.1.0) 在本插件 1.0.0 之上接入断点调试时要用到的接口. 1.0.0 本身不含调试, 只依赖已公开的宿主 6.8.0; 下面列出的类在 1.0.0 已经存在并有测试覆盖, P9 只在其上新增, 不需要改动已有行为. 以 1.0.0 (master) 的源码为准, 类名都在 `protocol` 模块 (包 `io.github.supermonster003.autojs6.devprotocol`) 或 `plugin` 模块 (包 `io.github.supermonster003.autojs6.jetbrains`) 下.

## 1. 放在哪里

| 内容 | 位置 | 说明 |
|---|---|---|
| 调试相关的扩展 | 新的可选依赖配置 `plugin/src/main/resources/META-INF/autojs6-lsp4ij.xml` | 在 `plugin.xml` 加 `<depends optional="true" config-file="autojs6-lsp4ij.xml">com.redhat.devtools.lsp4ij</depends>` (T3 预留); 已有的两个可选依赖 `autojs6-javascript.xml` (JavaScript) 与 `autojs6-json.xml` (JSON 模块) 是写法参照 |
| 代码 | `plugin` 模块新包 `debug` | 按 T30 分包: 不改 `connection`, `run` 等已有包的文件, 需要的接口见下文 |
| 界面文案 | `AutoJs6Bundle.properties` 与 `_zh_CN` 新增 `debug.` 前缀的分段 | 两种语言同时写全, `BundleConventionsTest` 检查键, 占位符与 ASCII 标点 |
| 编译依赖 | `plugin/build.gradle.kts` 的 `intellijPlatform { }` 加 LSP4IJ (`plugin("com.redhat.devtools.lsp4ij", "<最低版本>")`) | 只用于编译与测试, 不打包; Plugin Verifier 装与不装 LSP4IJ 各一种环境 (3-Probe P9.4) |
| 不依赖 LSP4IJ 的协议部分 | `protocol` 模块 | 只能用 JDK, Kotlin stdlib 与 Gson, 不 import 平台包, 不用协程 (T1, 断言任务 `verifyPlatformIndependence`) |

## 2. 请求通道

- 接口 `connection.RequestChannel` (`DeviceConnection` 实现它): `request(method, params, timeoutMillis)` 发送一条 `request` 帧, 返回 `CompletableFuture<JsonElement?>`, 以响应的 `result` 完成; 设备回 `ok: false` 时以异常完成 (`Errors.kt`). 超时默认取 `ConnectionOptions.requestTimeoutMillis` (30 s, 设置页可改), 可按调用传入. 连接不在 `ATTACHED` 状态时立即以 `NotConnectedException` 失败, 断开时未完成的请求以 `ConnectionClosedException` 失败.
- 方法名常量在 `request.RequestMethod`: `DEBUG_INFO = "debug.info"`, `DEBUG_START = "debug.start"` 已预留 (protocol.md 11.1), 1.0.0 不调用它们. 已有的类型化封装 `request.DeviceRequests` (sys.info, fs.*, script.run, 分块读写) 可参照; P9 的 `debug.info` / `debug.start` 建议照样写一个小封装 (放在 `protocol` 模块, 例如 `request/DebugRequests.kt`), 不要改 `DeviceRequests` 已有方法的签名.
- 隧道帧: `message.MessageType.DAP = "dap"` 已预留. 收: `DeviceManagerListener.onMessage(connection, message)` 收到每一条合法的 JSON 消息 (在各自的处理之后, `dap` 帧也在内), 按 `message.type == MessageType.DAP` 过滤即可; 发: `DeviceConnection.send(Message(MessageType.DAP, data = ...))`, 返回 `false` 表示连接已关闭. 连接层不解析 `dap` 帧的内容 (protocol.md 11.2 由 P9 实现).
- 写顺序: 每条连接只有一个写线程按入队顺序写出, 多个线程同时 `send` 不会交错帧.

## 3. features

- 本端声明的集合是 `message.Features.CLIENT` (heartbeat, request, fs, bye, fs.chunked, pairing, script.lifecycle), 经 `connection.ClientIdentity.features` 写进 hello. 常量 `Features.DAP = "dap"` 已定义, 但 1.0.0 不声明它.
- 对端的集合: `DeviceConnection.hasFeature(name)` 看设备 hello 里的 features (本端不声明的也可见, `HandshakeTest` 覆盖), `sharedFeatures` 是两端都声明的部分.
- P9 要声明 `dap` 时: 身份由 `AutoJs6DeviceService.identity()` 构造 (插件版本与 IDE 名称), 建议在这里按 "LSP4IJ 配置已加载" 追加 `Features.DAP`, 不要改 `Features.CLIENT` 本身 (不装 LSP4IJ 的 IDE 不应声明调试能力). 身份在连接建立时读取, 已经连上的设备要重连后才会看到新的集合.
- 调试入口的可用性判断用对端的 `hasFeature(Features.DAP)` (宿主 6.8.1+ 且能连到 3-Probe 时才声明), 不看宿主版本号.

## 4. 设备与连接事件

| 接口 | 用途 |
|---|---|
| `connection.AutoJs6DeviceService` (应用级, `getInstance()`) | `connections` 当前全部连接; `manager` 是 `DeviceManager`; `connect(target)`; `addListener(listener, parentDisposable)` 订阅连接事件 (随 parent 释放) |
| `DeviceManagerListener` (protocol 模块) | `onAttached`, `onDetached(connection, reason)`, `onReconnecting` / `onReconnected` / `onReconnectFailed`, `onMessage` (含 `dap` 帧), `onScriptEvent` (宿主 6.8.1+ 的脚本生命周期), `onLog`; 回调按顺序在后台的事件线程上执行 (不在读线程上, 也不在 EDT), 碰界面要切到 EDT |
| `AutoJs6DeviceService.TOPIC` (应用级消息总线, `DevicesListener.devicesChanged()`) | 设备列表, 选择或状态变化时刷新界面用, 不带参数 |
| `DeviceConnection` 的属性 | `deviceId` (设备 hello 的 id, 缺省时为远端地址; 下拉框与 PasswordSafe 的键都用它), `deviceName`, `type` (`CLIENT_LAN` / `SERVER_LAN` / `SERVER_ADB`), `target` (本端主动连接时的目标, 设备连入时为 `null`), `isAttached` |
| `connection.AutoJs6DataKeys.DEVICE` | 设备工具窗口与远程文件视图里右键动作取得所点的设备 |

## 5. 设备选择服务 (D15)

- `connection.AutoJs6TargetDeviceService` (项目级, `getInstance(project)`): 工具栏下拉框背后的选择. `selectedDeviceId` 为 `null` 表示 "所有设备"; `selectedConnection()` 是已选且在线的设备; `targets()` 是运行与保存作用的设备 (选了一台且在线时只有它, 否则全部在线设备, 规则在 `TargetSelection.resolve`); `select(connection)` 改选择并通知 `TOPIC`.
- 选中的设备断开时自动回到 "所有设备" (关闭 IDE 与被同一设备的新连接替换除外, `TargetSelection.shouldReset`).
- 调试只能对一台设备: 建议 `selectedConnection()` 有值时用它, 否则在线设备只有一台时用那一台, 多台时弹出选择 (可参照 `run.DevicePickerDialog` 与 `run.DevicePicker`), 而不是像运行那样作用于全部设备.

## 6. 运行配置, 脚本判定与其他可复用的部分

- 运行配置类型 `run.AutoJs6ScriptConfigurationType` (id `AutoJs6Script`) 与 `run.AutoJs6ProjectConfigurationType` (id `AutoJs6Project`), 由 `autojs6-run.xml` 注册; 运行会话 `run.AutoJs6RunSession` / `AutoJs6RunProcessHandler` 在对端声明 `script.lifecycle` 时持续到脚本结束 (P3.3). 调试运行配置 (继承 LSP4IJ 的 `DAPRunConfigurationBase`) 另起类型, 不要改这两个类型的 id.
- 脚本判定: `run.ScriptSources.isRunnableScript(file)` (按引擎扩展名), `scriptId(file)` (与 VSCode 扩展一致的脚本 id), `text(file)` (含未保存的编辑). 文件名到引擎的细分 (排除 `.node.js` 等) 按 VSCode T156 在 P9 里实现.
- AutoJs6 项目: `project.AutoJs6Projects` (找 `project.json` 所在的项目目录), `project.AutoJs6ProjectService` (保存项目, 增量同步), 启动前同步可直接调用.
- adb: `connection.AutoJs6AdbService.getInstance().adb` 是解析好的 `adb.Adb` (设置, PATH, SDK, 按需下载的副本, D11). `forward(serial, localPort, remotePort)` / `removeForward(serial, localPort)` 只支持固定端口; P9 的 `tcp:0` 用 `exec("-s", serial, "forward", "tcp:0", "tcp:<端口>")` 读 stdout 的端口号, 会话结束时 `removeForward`.
- 日志: `log.AutoJs6LogService.getInstance(project).channel(deviceId)` 是该设备的日志通道 (底部 `AutoJs6 Log` 工具窗口的标签), 调试时的设备输出不需要另开面板.
- 设置: `settings.AutoJs6Settings` (应用级); P9 的配对密钥按 Q122 B 存 PasswordSafe, 不要放进这里.

## 7. 测试

- 平台测试基类 `run.RunTestCase` (假设备与通知收集) 与 `connection.ConnectionTestSupport` (空闲端口, `waitUntil`, 独立的 `AutoJs6DeviceService`) 可复用; 假设备在 `protocol` 的 test fixtures (`testFixtures(project(":protocol"))`).
- 真机测试照现有 E3 的写法: 环境变量门控 (例如 `AUTOJS6_E3_SERIAL`), 设备脚本只打印每项 PASS / FAIL, 结束时把设备恢复原状 (`run.RunE3Test`, `project.ProjectRealDeviceE3Test`, `e2e.DeviceMatrixE3Test`).
- 构建一律经构建闸门 (`.claude/rules/build-gate.md`); 不要运行 `runIde`.

## 8. 1.1.0 的实现 (3-Probe P9.2 - P9.4)

上面 1 - 7 节是接入前的约定; 1.1.0 按它实现了调试, 后续维护以本节与源码为准.

| 内容 | 位置 |
|---|---|
| 调试入口 (运行配置的 Debug 按钮, 动作 Debug AutoJs6 Script), 不装 LSP4IJ 时提示如何安装 | `autojs6-debug.xml` (由 `plugin.xml` 包含), `debug.AutoJs6DebugRunner`, `debug.DebugScriptAction`, `debug.Lsp4ijSupport` (版本与可选插件的检测) |
| LSP4IJ 一侧 (调试运行配置, DAP 客户端) | `autojs6-lsp4ij.xml`, 包 `debug.lsp4ij` |
| 会话, 通道与设备选择 | `debug.AutoJs6DebugService`, `debug.AutoJs6DebugSession`, `debug.DebugDevicePicker`; 局域网配对密钥存 PasswordSafe (`debug.DebugSettings`) |
| 不依赖平台的部分 (DAP 帧, 三种通道, 配对, 路径, 启动参数) | `protocol` 模块的 `debug` 包 (`DapRelay`, `DapTunnel`, `DapWire`, `DebugBootstrap`, `DebugConfigs`, `DebugPairing`, `DebugPaths`) |
| Node.js 自动附加 (P9.3) | `debug.NodeInspectorAttach` (平台一侧), `AutoJs6DebugSession` 的中继路由 (`adbRoute` / `pipeRoute` / `tunnelRoute`), `protocol` 的 `debug.NodeAttach` (事件解析与路径映射) 与 `debug.TcpPipe` (127.0.0.1 上转发到设备局域网地址的端口) |

Node.js 自动附加:

- 收到 3-Probe 的 `autojs6.nodeInspector` 事件后, 装有 JavaScript Debugger 插件的 IDE 用反射创建并启动一个 Chromium 远程调试配置 (`ChromiumRemoteDebugType`): 主机 127.0.0.1, 端口是到设备 8348 的本地端口 (ADB 通道用 `adb forward tcp:0`; 局域网通道经 `TcpPipe`; 开发连接隧道只传 DAP, 所以先用设备的 ADB 序列号, 设备以客户端模式经 `adb reverse` 连入时用唯一在线或由用户选择的 ADB 设备, 再不行用设备的局域网地址, 都没有时提示改用 ADB 或打开 3-Probe 的局域网监听), 把 `entryUrl` 所在目录 (`file://` 加解码后的远程目录) 与设备文件的本地副本映射到本地文件, 在入口第一行下临时断点 (只在调试配置要求 stopOnEntry 时保留), 附加会话随父会话结束. 本插件不声明对 JavaScript Debugger 的依赖, 只在运行时检测, 所以没有编译期的类引用.
- 没有 JavaScript Debugger 时说明怎样用 Chrome DevTools 调试 (T315, T317): 中继的本机端口优先用 9229 (`chrome://inspect` 默认就看它, 被占用时退回随机端口). 同样的几句话既在通知里 (连成一段, 带复制按钮), 也逐行写在调试控制台里 (通知气泡默认折叠): 在 `chrome://inspect` 按端口找条目并点 inspect; 脚本等待期间条目显示为 `Node.js[<进程 ID>]` 与 `file:///` 而不是脚本名 (取自 `/json/list` 的 title 与 url; url 的原值是 `file://`, Chrome 显示成 `file:///`; G8441 真机核对), 点开后 Sources 里才有脚本名; 没有列出时在 Configure... 添加 `127.0.0.1:<端口>`; 脚本还等多久; 最后是 DevTools 直连地址.
- 等待时限 (Q235, Q236): 只有没有 JavaScript Debugger 时, `launch` 才带 `waitForFrontendTimeoutMs: 120000` (`NodeAttach.WAIT_ARGUMENT`, `DEVTOOLS_WAIT_MILLIS`), 因为手动附加要先在 Chrome 里找到条目; 自动附加与 Rhino 启动不带, 仍是 30 秒. 这个参数由 3-Probe 1.1.0 传给 AutoJs6 (`target.launch` 的 `inspectorWaitForFrontendTimeoutMs`, AutoJs6 6.8.1 起, 上限 10 分钟); 3-Probe 1.1.0 之前的开发版 (未公开, 首个公开版本就是 1.1.0) 或较早的 AutoJs6 忽略它, 照常工作, 仍是 30 秒. 文字里的秒数一律取自 `autojs6.nodeInspector` 事件的 `waitForFrontendTimeoutMs`, 不写死.
- 测试: `DebugNodeAttachTest` (平台测试, 假的 Inspector 端点), `DebugWithoutJavaScriptTest` (没有 JavaScript Debugger: 启动参数, 认识与不认识该参数的 3-Probe, 通知与控制台的文字), `protocol` 的 `NodeAttachTest`, 真机 `DebugRealDeviceE3Test` 的 Node.js 一项 (自动附加, 30 秒) 与 `DebugRealDeviceE3WithoutJavaScriptTest` 的 "Node.js through Chrome DevTools" (120 秒, 条目的显示, 第 45 秒用 CDP 客户端附加; 用较早的 AutoJs6 或 3-Probe 时设 `AUTOJS6_E3_NODE_WAIT=30`).

项目的保存进度 (T313, T318):

- 调试项目前的保存不另开后台任务, 而是在 LSP4IJ 启动调试适配器的任务里进行 (`AutoJs6DapClient.connectToServer` 调用 `AutoJs6DebugProcessHandler.prepareProject(indicator)`): 借用它的进度指示器: 主文字是 "正在把项目 <名称> 保存到 <设备> (<百分比>%)", 状态栏折叠时也看得到, 第二行是剩余文件数, 全部核对一致才到 100%; 保存完还原指示器原来的文字与进度. 取消这个任务就取消保存并结束这次调试. 控制台的保存行仍只有一行. 因为启动任务要先有就绪的端口, 项目启动时处理器先打印就绪行再准备; 脚本与设备文件仍先准备再打印.
- 测试: `DebugSessionTest` (部分进度, 取消), 真机 `DebugRealDeviceE3Test` 的项目一项.

Plugin Verifier 的两种环境 (P9.4): 默认 (`-PverifyOptional=with`) 在线解析 LSP4IJ, 校验的 IDE 自带 JavaScript 与 JavaScript Debugger; `-PverifyOptional=without` 离线运行 (不解析 LSP4IJ), 2025.2 及以前改用 IntelliJ IDEA Community (没有 JavaScript 与 JavaScript Debugger). 两份工作流的每个校验分组都跑这两种环境, 本地用法见 `docs/releasing.md` 第 7 节.

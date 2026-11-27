# E4 界面自动化

本文件说明 `plugin/src/uiTest` 与 `plugin/src/uiProbe` (T189): 在真实的 IDE 窗口里核对 P8 E4 清单 (`D:/idea-projects/.claude/boards/notes/jetbrains/jb-p8-release-e4-checklist.md`) 中不需要人判断的项. 清单里只剩观感, 系统对话框, 真机操作, 其他平台与主观体验的项留给维护者手测. 结论与证据见 `docs/evidence/e4-<日期>.md`.

## 1. 做什么, 不做什么

- 用 JetBrains 的 IDE Starter 与 Driver (263.7307.200) 从解压目录启动 IDE. 每个测试类各用一套独立的 config / system / plugins / log, 不碰维护者自己的 IDE 配置. 测试先装 `buildPlugin` 打出的 zip, 再装测试专用的探针插件 (`io.github.supermonster003.autojs6.e4probe`), 然后打开一个临时项目.
- 测试经 Driver 调用探针的 `E4Probe.call(op, json)`. 探针在 IDE 进程里读 Swing 组件的文字与状态, 执行动作, 点按钮, 选列表项, 读通知与控制台, 还能把窗口画成 PNG. 不用 java.awt.Robot, 也不动鼠标和键盘, 所以维护者照常用电脑时也能跑 (IDE 窗口通常不在前台).
- 设备上不点按: 服务端模式, 局域网发现, 客户端开关等经宿主的 `RunIntentActivity` 运行辅助脚本 (`plugin/src/test/resources/e3/aj6-jb-e3-helper.js`) 来切换, 测试结束时还原到测试前的状态. 测试前的状态记在 `<e4.root>/device-<序列号>-state.txt`. 手机上需要人确认的对话框 (授权, 配对) 不自动化.
- 隐私:
  - Starter 自带的整屏截图 (Driver 出错与关闭 IDE 时) 已关闭, 截图一律由探针画窗口.
  - 第 10 节的截图会按文字遮盖令牌与设备序列号.
- 不算 `check` / `build` 的一部分, CI 不跑: 它要开窗口, 要用接在本机 adb 上的真机.

## 2. 运行

```shell
BUILD_GATE_LOCAL=1 D:/idea-projects/.claude/tools/build_gate.sh ./gradlew :plugin:uiTest --tests '*.e4.RunUiTest' \
    -Pe4.serial=<设备序列号> -Pe4.serial2=<第二台> --no-daemon -Pkotlin.compiler.execution.strategy=in-process --no-configuration-cache
```

- 只能在本机运行 (`BUILD_GATE_LOCAL=1`): 测试要开 IDE 窗口, 要用本机 adb 上的设备. `--no-configuration-cache`: `e4.*` 参数在配置阶段读入.
- 一个测试类启动并关闭一次 IDE, 测试类之间不并行. 运行时间大致如下:
  - 冒烟: 约 3 分钟.
  - RunUiTest: 约 15 分钟.
  - 第 5 - 8 节四个测试类合计约 25 分钟.
- 参数 (`-Pe4.<名称>`, 都会作为系统属性传给测试 JVM):

| 参数 | 默认 | 说明 |
|---|---|---|
| `e4.root` | `E:/.cache/jb-e4-guide` | 工作目录: `ides/` (解压的 IDE), `projects/` (临时项目), `starter/` (Starter 的每次运行), `out/` (报告与图片) |
| `e4.ide` | `<root>/ides/IU-263.7307.200` | 被测 IDE 的解压目录 (IDEA, WebStorm, PyCharm, Android Studio 都可以) |
| `e4.java` | `<root>/ides/IU-263.7307.200/jbr/bin/java.exe` | 测试 JVM (Starter / Driver 263 是 Java 25 类文件); 被测 IDE 用它自带的 JBR |
| `e4.serial`, `e4.serial2` | - | 设备序列号 (`adb devices`). 第二台用于双设备与旧宿主 (6.8.0) 的项 |
| `e4.lang` | `en` | 插件界面语言 (`en` / `zh`), 写进隔离配置的 `options/autojs6.xml`; 第 9 节用 `zh` 再跑一遍 |
| `e4.theme` | `light` | `dark` 时切换到暗色主题 (截图) |
| `e4.scenes` | 全部 | 只画这几张截图, 例如 `4,5` |
| `e4.portOffset` | `0` | 设备服务端口 6347 与 HTTP 桥接端口 10347 都加上这个数. 同时跑两套时使用 |
| `e4.companion`, `e4.node` | 命令行仓库的 `dist/cli.js`, `C:/Program Files/nodejs/node.exe` | 伴生包命令行 (第 8 节) |
| `e4.deployPack` | - | 仅用于 `CompanionUiTest.deployOnEmulators`. 指向含宿主与 Pinyin4j 安装包的本地伴生包, `e4.serial` 与 `e4.serial2` 都须指定为可丢弃的模拟器. 第一台从未装宿主的状态开始, 以便在安装时点击取消. 第二台预装 AutoJs6 6.8.1+, 再次部署前会等待两台的伴生包入口就绪. |
| `e4.starterVersion` | `263.7307.200` | Starter / Driver 的版本 |
| `e4.bare` | - | `true` 时 `SmokeUiTest.bareExit` 也运行: 同一 IDE 不装插件只装探针, 打开再关闭, 用来判断 IDE 退出时的失败是不是插件造成的 |

- 输出:
  - `<root>/out/reports/<场景>-<语言>-<IDE>.txt`: 每项一行 PASS / FAIL / SKIP, 外加 NOTE.
  - `<root>/out/<场景>-<语言>/`: 探针画的图.
  - `<root>/starter/out/ide-tests/tests/<IDE>/<测试>/`: idea.log 与线程转储.
- 每个测试都会核对 idea.log 里没有插件类别或插件堆栈的 WARN / ERROR, 没有堆栈里带插件帧的平台 INFO 条目 (例如对不确定进度设置 fraction, T206), 也没有 IDE 错误报告.

## 3. 测试类与清单的对应

| 测试类 | 清单 | 设备 |
|---|---|---|
| `SmokeUiTest` | 2 (每款 IDE 一次: 安装, 经 ADB 连接, 运行, 日志, Stop All, Disconnect All) | 1 台 |
| `RunUiTest` | 3.2 - 3.4, 3.7, 3.8, 4.1 - 4.16 | 2 台, 其中一台 6.8.1 (含 P7.4 的 script.lifecycle) |
| `ProjectUiTest` | 5.1 - 5.9 | 1 台 |
| `RemoteFsUiTest` | 6.1 - 6.27 (6.19 拖放除外) | 1 台 |
| `ExtrasUiTest` | 7.1 - 7.6 (7.5 的三套 Linux 方案经 `keymap.current.os.only=false` 在 Windows 上同样加载, T208; 另开一次不装插件的 IDE 核对 Show Coverage Data 恢复 Ctrl+Alt+6) | 1 台 |
| `CompanionUiTest.companion` | 8.1 - 8.9. 命令行 1.2.0 起, 暗色也核对部署演练与制作列表的筛选, 勾选和焦点 | 演练用 6.8.1+, 亮色的 8.8 另用一台 6.8.0 |
| `CompanionUiTest.deployOnEmulators` | P10.3. 在 IDE 的后台任务弹窗取消安装, 查看逐台列出的未完成项, 再部署到两台设备并核对半程进度 | 两台可丢弃的模拟器, 使用 `e4.deployPack` 启用. 两次都是实际部署. |
| `ScreenshotsUiTest` | 10 (8 张, 亮 / 暗各一次) | 2 台, 都经局域网连接 |
| `IconsUiTest` | 新界面侧边栏 `AutoJs6` 与 `AutoJs6 Log` 按钮的图标 (T207): 探针 `stripeIcons` 画出每个按钮的图标并数像素, 不少于 Project 按钮的一半 | 无 |

## 4. 写测试时要注意

- IDE 窗口通常不在前台:
  - 投递到事件队列的按键会按焦点重定向而丢失. 探针的 `key` 先交 IdeKeyEventDispatcher, 再直接交给目标组件.
  - 依赖焦点的检查 (例如 Delete 键落在哪个区域) 改为以对应组件为上下文执行动作.
  - 弹窗是窗口内图层里的轻量弹窗, 不是独立窗口.
- 数据上下文缓存到下一个输入事件为止. 探针改了选中项之后, 动作, 菜单与快捷键之前先投递一次鼠标移动 (`touchInput`).
- 写安全的上下文:
  - 改文档 (`setText`, EditorTextField) 与打开会改模型的对话框, 都要在写安全的 modality 里执行.
  - 探针的 `later` 用最上层模态对话框的 modality. `any` 不是写安全的, 会触发 TransactionGuard SEVERE.
  - 写操作等不到 EDT 时 60 秒后报错, 不会让整个场景卡住.
- 对话框:
  - `closeDialog` 带 `ok` 时调用对话框的 doOKAction, 与点 OK 相同. 只用 `close(OK)` 不会应用修改.
  - 2026.3 的设置窗口不是 DialogWrapper (`SettingsNonModalDialogFactory`, 非模态, 重开时复用同一个窗口, 只在窗口获得焦点时重置没有改动的页面). `closeDialog` 对它点窗口自己的 OK / Cancel 按钮; 直接 dispose 会丢掉全部改动, 下次打开时输入框还是旧值.
  - 设置页只在编辑区收到真实输入事件时登记改动. 探针的 `setField`, `check`, `combo` 改值后补发一个 Shift 抬起事件 (`E4Windows.nudge`). 复用的设置窗口偶尔仍漏掉这次改动 (OK 后设置没变), 改设置的场景按设置值核对, 没生效就再做一次 (`RemoteFsUiTest` 6.23).
  - 有的按钮点击后要知道对话框为什么没关: `dialogState` 返回 wrapper 类名, 是否已关闭, 是否正在执行动作, OK 是否可用, 校验信息与各按钮的状态; `settingsState` 返回设置对话框的当前页与已改动的页 (2026.3 的设置窗口返回 `wrapper: null`). `click` 带 `sync` 时在 EDT 上同步点击, 返回点击时抛出的异常.
  - 场景开始前用 `closeDialogs` (`E4Support.kt`) 关掉上一个场景残留的模态窗口, 避免一项失败连带后面的项.
  - 选 "New Window" 打开项目时, 隔离配置里的项目不在受信位置, 平台还会弹 "Trust and Open Project", 测试点 Trust Project.
  - 文件选择框用 `chooseFile` 在它的文件树里选中再确认, 不靠往路径框里输入.
  - IDEA 默认用系统原生的文件选择框, 测试配置里关闭 (高级设置 `ide.ui.native.file.chooser`).
- 控制台 (ConsoleView) 先缓冲再显示, 读控制台文字的检查都要等文字出现, 不能打印后立即读.
- 后台任务: 进度条的 text 常是子步骤, 标题才是 "Uploading to ..." / "Deploying ...". 探针 `tasks` 返回 title, 取消时按 text / text2 / title 匹配.
- 运行单个文件只发送它的文字 (与 VSCode 扩展相同), 相对路径的 `require` 在设备上解析不到. 要在运行会话里看到 "完成" 的脚本必须自包含; 带模块的脚本用运行项目.
- 语言 (`-Pe4.lang=zh`, 第 9 节):
  - 平台从 plugin.xml 读取的文字 (动作与组名, 工具窗口标题, 设置页名, 通知组名) 跟随 IDE 的语言, 不跟随插件的语言设置 (T91). `E4Bundle` 对 `action.` / `group.` / `toolwindow.` 与 plugin.xml 里 `key=` 的键总是取英文; 插件代码自己显示的同名文字 (例如通知里的 "建立设备连接" 链接) 用 `t.plugin(...)`.
  - 平台把 HTML 标签与设置页注释里的非 ASCII 文字转成数字实体 (`&#26412;`), 探针读文字时一律解码.
- 隔离配置里的预置 (`E4.context`):
  - IntelliJ IDEA 2026.3 自带的 Air 插件 (`com.intellij.air`) 在空编辑区显示智能体面板, 启动时还会下载 Node.js, 写进 `disabled_plugins.txt` 停用.
  - Android Studio 的 Google 登录对话框: `options/other.xml` 的 `PropertyService` JSON 里写 `com.google.gct.login2.ui.StartupSignInDialog.shownVersion` (旧的 `PropertiesComponent` 元素 2026.2 不再读取); 使用统计与首次运行向导用两个系统属性关闭.
- Android Studio 2026.2 在 Windows 上关闭时进程以 0xC0000409 退出 (idea.log 已写到 "IDE SHUTDOWN"), 不装插件时同样如此. `E4.session` 对 "场景已完成, 只在退出时失败" 不抛出, 记在 `E4.lastExit`, 冒烟报告里写一条 NOTE.
- 截图 (`ScreenshotsUiTest`):
  - 宿主的消息 (报错, "已结束, 用时") 用宿主自己的语言. 测试期间用 `cmd locale set-app-locales` 把 AutoJs6 的应用语言切到截图的语言, 结束后还原并核对 (Android 13 起才有这个命令).
  - 二维码对话框默认选占默认路由的网卡, 开着 VPN 时是虚拟网卡; 测试选与手机同网段的网卡.
  - 对话框比 IDE 窗口剩下的空间高时, 探针 `center` 把它移到窗口中间再画.
  - 平台的预置控制台过滤器曾把 "文字: 数字" 形式的日志行画成 "路径:行号" 链接, 示例脚本因此避开这种写法. Q97 = B (T209) 之后日志控制台不用预置过滤器, 冒烟 (`SmokeUiTest`) 打一行 "Screen: 1800 x 2880" 与一个网址, 核对只有网址是链接.
- adb: Windows 的命令行会吞掉参数里的双引号, 含双引号的 `adb shell` 命令由 `E4Device.shell` 改用 base64 传给设备.
- 2026.3 的 `ActionManager.tryToExecute` 拒绝不在窗口里的上下文组件. 插件的 HTTP 桥接因此把上下文组件临时放进项目窗口 (T196); 探针执行动作时用真实的组件.
- 新建项目向导 (2026.3) 的名称框是 EditorTextField, `setField` 用 `match` (当前文字) 定位.
- 图标加载失败时平台画一张 1 x 1 的空图 (一个黑点), 截图里很难发现. 新界面图标的映射文件按平台规则把每一层键拼成路径 (顶层就是 `expui`), 由 `IconConventionsTest` 与 `IconsUiTest` 核对.
- 键位方案: 平台只加载当前系统的方案 (`keymap.current.os.only`, 非 headless 时默认 true). `E4.context(allKeymaps = true)` 把它设为 false, Windows 上的 IDE 也有 XWin / GNOME / KDE 方案.

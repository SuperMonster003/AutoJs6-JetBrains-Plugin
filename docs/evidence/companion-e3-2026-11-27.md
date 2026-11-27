# E3: 伴生包的插件列表, 按设备进度与安全取消 (P10.2, P10.3, P10.5, 命令行 1.2.0) 2026-11-27

本文件是 ROADMAP P10.2 / P10.5 的设备测试报告, 也是 P10.3 (P8.2 伴生包一轮里等命令行 1.2.0 的两格) 的结果. 测试 `CompanionDeviceE3Test.testListMakeTwoDevicesAndSafeCancel` 经 `CompanionService` 运行真命令行, 与 Tools 菜单里的动作走同一条路径 (制作对话框与部署对话框由测试替身代答, 进度由测试的 `ProgressIndicator` 记录); 只有设置了 `AUTOJS6_TEST_COMPANION_P10_SERIAL` (两个序列号, 逗号分隔) 时才运行, 设备上不点按任何东西. 共两轮: 两台模拟器 (第一节), 模拟器加一台真机 (第二节, 维护者同意后). 界面自动化 `CompanionUiTest` 的结果在第三节.

## 环境

| 项 | 值 |
|---|---|
| 设备 | 两台预置 AVD `AVD_API_33` (Android 13, x86_64, 只读 `-read-only -no-snapshot`, 每次冷启动), `emulator-5930` 与 `emulator-5932`, 经 `avd.sh` 在构建工作机上运行, 测试后已关闭 |
| AutoJs6 | 6.8.1 debug 6642 (x86_64, 宿主工作区 2026-11-27 14:42 的构建, SHA-256 `f1cb0c4df521edd6deea17b41748c931f85b02f7202faab6dc3a8287eb85baa8`, 经 `--host-apk` 传入; 测试开始时两台都没有安装) |
| 命令行 | `autojs6-companion` 1.2.0 (命令行仓库 `ace9760`, `node dist/cli.js`), Node.js 24.15.0; 安装包缓存 `AUTOJS6_COMPANION_CACHE` 指向一个新建的空目录 |
| 插件 | 本仓库 `cfbd567` (master), IntelliJ IDEA Ultimate 2024.2.6 测试 IDE |
| 伴生包 | 测试当场从插件列表勾选 Pinyin4j 制作两个: 只列插件 (827 字节) 与内嵌安装包 (444358 字节), 各带 1 项权限与 1 个文件 |

与 P10.2 / P10.5 验收写的 "自建 API 35 模拟器" 不同: 模拟器在构建工作机上运行 (2026-11-20 起), 预置 AVD 已拷在那里, 用 `-read-only -no-snapshot` 每次都是干净的冷启动, 不必再建一台几个 GB 的临时 AVD. 这一轮两台都是模拟器; P10.3 写的 "两台, 其中一台可以是模拟器" 由第二节的一轮补上.

## 运行

```shell
AUTOJS6_COMPANION_CLI=D:/idea-projects/AutoJs6-Companion-CLI \
AUTOJS6_TEST_COMPANION_P10_SERIAL=emulator-5930,emulator-5932 \
AUTOJS6_TEST_COMPANION_HOST_APK=<AutoJs6 安装包> \
AUTOJS6_COMPANION_CACHE=<空目录> \
AUTOJS6_TEST_COMPANION_REPORT=<结果文件> \
D:/idea-projects/.claude/tools/build_gate.sh ./gradlew :plugin:test --tests 'io.github.supermonster003.autojs6.jetbrains.companion.CompanionDeviceE3Test' --no-daemon --no-configuration-cache
```

- `AUTOJS6_COMPANION_CLI` 是必填的 (命令行的包目录, `dist/cli.js` 或可执行文件).
- 要加 `--no-configuration-cache`: `Test` 任务的环境变量在配置阶段取自当时的进程, 复用配置缓存时会沿用上一次的值 (2026-11-27 第二节的第一次尝试因此用了上一轮的序列号, 结果作废, 没有碰到真机).
- 环境里有以 `SERIAL` 结尾的变量, 构建闸门把它留在本机运行.

## 1. 两台模拟器: 20 项通过, 0 项失败 (第三轮, 16:38 - 16:40)

```text
PASS command-line: 1.2.0, plugin list true, progress true
INFO before: emulator-5930: Android 13, abi x86_64, org.autojs.autojs6 not installed, io.github.supermonster003.autojs6.plugin.pinyin4j not installed; emulator-5932: (同左)
PASS plugin-list: 75 plugins, 10 retired names, failure null
PASS make-listed: exit 0, 827 bytes, plugins [pinyin4j 43 embedded false], permissions 1, files 1
PASS make-listed-then-inspect: structure true, problems [], warnings [], index error false
PASS make-cancel: first stage "Waiting for autojs6-companion (its output is in the tab "Companion Pack" of AutoJs6 Log)", status CANCELLED, exit 32, cancel sent true, pack written false, other files []
PASS make-cancel-shown: progress texts 1, cancel line printed true
PASS make-cancel-no-partial-download: 0 partial downloads in the package store
PASS make-embedded: exit 0, 444358 bytes, plugins [pinyin4j 43 embedded true], permissions 1, files 1
PASS make-embedded-then-inspect: structure true, problems [], warnings [], index error false
INFO entry emulator-5930: AutoJs6 installed and its entry answered in 24 s
INFO entry emulator-5932: AutoJs6 installed and its entry answered in 13 s
PASS deploy-two: exit 0 in 17 s, DeploySummary(devices=2, done=2, incomplete=0, failed=0, planned=0, cancelled=0), emulator-5930: done host SKIPPED plugins INSTALLED, emulator-5932: done host SKIPPED plugins INSTALLED
PASS progress-devices-ended: texts [0 of 2 devices ended, 1 of 2 devices ended, 2 of 2 devices ended], fractions [0.0, 0.5, 1.0]
PASS progress-stages emulator-5930: preparing | installing pinyin4j | handing the pack to AutoJs6 (832 B) | AutoJs6 is applying the pack (running) | AutoJs6 is applying the pack (finish) | done
PASS deploy-two-installed emulator-5930: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
PASS progress-stages emulator-5932: preparing | installing pinyin4j | handing the pack to AutoJs6 (832 B) | AutoJs6 is applying the pack (running) | AutoJs6 is applying the pack (finish) | done
PASS deploy-two-installed emulator-5932: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
INFO progress-interleaved: the stage line switched between the devices 7 times (14 stage lines)
PASS deploy-cancel: stage at cancel "emulator-5930: installing AutoJs6", status CANCELLED, exit 32, device cancelled, host INSTALLED, plugins CANCELLED, undone [plugin pinyin4j: CANCELLED, permission post_notifications: CANCELLED, permission all_files_access: CANCELLED, apply: CANCELLED], DeploySummary(devices=1, done=0, incomplete=0, failed=0, planned=0, cancelled=1)
PASS deploy-cancel-shown: texts [0 of 1 devices ended, Stopping the deployment of e3-list-embedded.aj6pack after the current step], last stage emulator-5930: cancelled
PASS deploy-cancel-no-half-state: package:org.autojs.autojs6 versionCode:6642, io.github.supermonster003.autojs6.plugin.pinyin4j not installed, file not there, task none
PASS deploy-cancel-other-device-untouched: emulator-5932: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
INFO entry emulator-5930: the entry of the AutoJs6 installed before the cancel answered in 1 s
PASS deploy-after-cancel: exit 0, device done, error null null, host SKIPPED, plugins pinyin4j INSTALLED, grants post_notifications GRANTED, all_files_access GRANTED, file true
```

## 各项说明

- 插件列表 (P10.1 / P10.3 第一格): `plugins --json` 列出 75 个插件与 10 个退役的旧短名, 与官方索引一致 (`CompanionRealCliTest` 另行核对). 测试从列表勾选 Pinyin4j, 先 "只列插件" 再 "内嵌安装包" 各制作一次, 制作后的自动检查都通过.
- 制作中取消 (P10.5): 在命令行还在准备时取消. 插件写出一行 `cancel`, 命令行以退出码 32 结束 (`cancelled; the pack was not written`), 输出路径没有伴生包, 也没有别的文件; 安装包缓存里没有半截的下载 (`.part`); "伴生包" 标签里有 "已请求取消" 一行.
- 两台设备的按设备进度 (P10.2 / P10.3 第二格): 进度条是确定进度, 文字依次是已结束 0 / 1 / 2 台, 分数 0 / 0.5 / 1; 每台设备的阶段文字是 准备 -> 安装 pinyin4j -> 把伴生包交给 AutoJs6 (832 B) -> AutoJs6 应用中 (running, finish) -> 完成; 两台的阶段行交错出现 (14 行里切换 7 次).
- 部署中取消 (P10.5): 只部署到 `emulator-5930` (先卸掉 AutoJs6 与 Pinyin4j, 删掉测试文件), 在 "正在安装 AutoJs6" 时取消. 进度文字立即变为 "正在停止部署 ... (等当前步骤完成)"; 安装 AutoJs6 那一步做完 (INSTALLED), 插件, 两项权限与应用设置都是 CANCELLED, 退出码 32, 汇总里 1 台已取消; 设备上 AutoJs6 已完整安装, Pinyin4j 没有安装, 文件不在, 也没有留下进行中的无人值守任务. 另一台 (`emulator-5932`) 前后状态相同. 之后再部署一次补齐 (AutoJs6 跳过, Pinyin4j 安装, 两项权限授予, 文件写入).

## 前两轮的失败 (环境, 不是插件的问题)

- 第一轮 (16:04 - 16:16): 测试还没有 "先装 AutoJs6 并等入口应答" 这一步. 部署由命令行安装 AutoJs6 后立即调用无人值守入口 (`content://org.autojs.autojs6.companion`), 工作机上的两台模拟器里 AutoJs6 首次冷启动都超过了 content provider 的发布时限 (logcat: `timeout publishing content providers`, 进程被结束), 命令行报 `AutoJs6 on emulator-59xx has no unattended entry` (退出码 30). 直接用命令行部署同样失败, 与插件无关. 当时测得装完约 28 s 后入口才可用.
- 第二轮 (16:21 - 16:33): 加了先装 AutoJs6 并等入口应答 (至多 180 s) 之后, 工作机正忙, 两台的入口分别等了 199 s 与 191 s; 部署时 `emulator-5932` 的 AutoJs6 进程又一次在冷启动时被结束, 这一台 "no unattended entry" 失败 (另一台通过), 连带 "另一台设备不受影响" 一项失败 (它当时按绝对状态判断). 已改为比较取消前后的状态.
- 第三轮 (工作机空闲时, 入口 24 s / 13 s 就应答): 全部通过.
- 后续 (不属于本仓库): 命令行装完 AutoJs6 之后调用入口前, 宜对 `Could not find provider` 重试一段时间 (或等入口应答), 交 companion 主题.

## 2. 模拟器加真机: 20 项通过, 0 项失败 (18:42 - 18:43)

维护者同意后补的一轮, 对应 P10.3 写的 "两台, 其中一台可以是模拟器".

| 项 | 值 |
|---|---|
| 设备 | 第一台 `emulator-5930` (预置 `AVD_API_33`, 只读, x86_64, 测试后已关闭); 第二台真机 Sony XQ-AT72 (`QV710AF65F`, Android 12, arm64-v8a, 已装 AutoJs6 6.8.1 debug 6642) |
| AutoJs6 | `--host-apk` 用同一构建的 universal 包 (SHA-256 `a7e3e70057b7d2a43d5210f1908915614556b1f65a1dc145a4980688aa71089c`), 两种 ABI 都能装 |
| 插件 | `cfbd567` 之上改了测试 (见下), 产品代码不变 |

为这一轮改的测试 (随本报告提交): 取消只在第一台上做, 所以只有第一台先卸掉 AutoJs6; 第二台是真机时保留它的 AutoJs6 与数据, 测试结束时把测试加上的东西还原 (Pinyin4j 原来没装就卸掉, 删掉包里的文件, 通知权限与所有文件访问权限回到原来的状态); 两台 ABI 不同时, 伴生包按两种 ABI 制作 (`--abi x86_64,arm64-v8a`). 真机上没有卸载 AutoJs6.

```text
PASS command-line: 1.2.0, plugin list true, progress true
INFO before: emulator-5930: Android 13, abi x86_64, org.autojs.autojs6 not installed, io.github.supermonster003.autojs6.plugin.pinyin4j not installed; QV710AF65F: Android 12, abi arm64-v8a, package:org.autojs.autojs6 versionCode:6642, io.github.supermonster003.autojs6.plugin.pinyin4j not installed (QV710AF65F keeps its AutoJs6)
PASS plugin-list: 75 plugins, 10 retired names, failure null
PASS make-listed: exit 0, 827 bytes, plugins [pinyin4j 43 embedded false], permissions 1, files 1
PASS make-listed-then-inspect: structure true, problems [], warnings [], index error false
PASS make-cancel: first stage "Waiting for autojs6-companion (...)", status CANCELLED, exit 32, cancel sent true, pack written false, other files []
PASS make-cancel-shown: progress texts 1, cancel line printed true
PASS make-cancel-no-partial-download: 0 partial downloads in the package store
PASS make-embedded: exit 0, 444365 bytes, plugins [pinyin4j 43 embedded true], permissions 1, files 1
PASS make-embedded-then-inspect: structure true, problems [], warnings [], index error false
INFO entry emulator-5930: AutoJs6 installed and its entry answered in 13 s
INFO entry QV710AF65F: AutoJs6 installed and its entry answered in 2 s
PASS deploy-two: exit 0 in 19 s, DeploySummary(devices=2, done=2, incomplete=0, failed=0, planned=0, cancelled=0), QV710AF65F: done host SKIPPED plugins INSTALLED, emulator-5930: done host SKIPPED plugins INSTALLED
PASS progress-devices-ended: texts [0 of 2 devices ended, 1 of 2 devices ended, 2 of 2 devices ended], fractions [0.0, 0.5, 1.0]
PASS progress-stages emulator-5930: preparing | installing pinyin4j | handing the pack to AutoJs6 (839 B) | AutoJs6 is applying the pack (running) | AutoJs6 is applying the pack (finish) | done
PASS deploy-two-installed emulator-5930: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
PASS progress-stages QV710AF65F: preparing | installing pinyin4j | handing the pack to AutoJs6 (839 B) | AutoJs6 is applying the pack (running) | AutoJs6 is applying the pack (finish) | done
PASS deploy-two-installed QV710AF65F: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
INFO progress-interleaved: the stage line switched between the devices 7 times (14 stage lines)
PASS deploy-cancel: stage at cancel "emulator-5930: installing AutoJs6", status CANCELLED, exit 32, device cancelled, host INSTALLED, plugins CANCELLED, undone [plugin pinyin4j: CANCELLED, permission post_notifications: CANCELLED, permission all_files_access: CANCELLED, apply: CANCELLED], DeploySummary(devices=1, done=0, incomplete=0, failed=0, planned=0, cancelled=1)
PASS deploy-cancel-shown: texts [0 of 1 devices ended, Stopping the deployment of e3-list-embedded.aj6pack after the current step], last stage emulator-5930: cancelled
PASS deploy-cancel-no-half-state: package:org.autojs.autojs6 versionCode:6642, io.github.supermonster003.autojs6.plugin.pinyin4j not installed, file not there, task none
PASS deploy-cancel-other-device-untouched: QV710AF65F: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43, file Scripts/aj6-jb-e3-make.txt
INFO entry emulator-5930: the entry of the AutoJs6 installed before the cancel answered in 2 s
PASS deploy-after-cancel: exit 0, device done, error null null, host SKIPPED, plugins pinyin4j INSTALLED, grants post_notifications GRANTED, all_files_access GRANTED, file true
INFO restore QV710AF65F: Pinyin4j before not installed, notifications granted before false, all files access before allow; uninstalled Pinyin4j
```

- 两种 ABI 的伴生包 (内嵌安装包 444365 字节) 在模拟器与真机上都部署完成, 真机的阶段文字与模拟器相同, 两台的阶段行交错出现.
- 真机上的 AutoJs6 已有 6642, 部署时是 "跳过" (不重装), 入口 2 s 就应答.
- 测试后核对真机: AutoJs6 6642 仍在, Pinyin4j 已卸掉 (测试前没有装), `Scripts/aj6-jb-e3-make.txt` 已删, 所有文件访问权限仍是 allow (测试前就是), Android 12 没有运行时通知权限; `/data/local/tmp` 没有本轮留下的文件.

## 3. 界面自动化 `CompanionUiTest`: 13 项通过, 0 项失败 (18:36 - 18:38)

在真实的 IntelliJ IDEA 2026.3 (IU-263.7307.200) 窗口里装上 1.1.0 候选 zip (`eb9d64fc...`, 与 `verify-2026-11-27-companion.md` 同一个包) 与探针, 英文界面, 亮色主题; 用法见 `docs/e4-automation.md`. 设备: `-Pe4.serial=QV710AF65F` (XQ-AT72, 6.8.1, 只做演练) 与 `-Pe4.serial2=emulator-5930` (同一台只读模拟器, 先装上公开的 AutoJs6 6.8.0 (5282, 从另一台模拟器上取的安装包, SHA-256 `f68353ecfa37458037ac10267a9e78dc4217b41ddb53d4ac5504ba91251303f9`), 用于 8.8 的升级提示), 命令行 1.2.0.

```text
PASS [8.9] no command line: a notification with Open Settings
PASS [8.1] Detect without a command line: the install hint
PASS [8.1] the Companion Pack Command Line group: paths, Detect shows the location, source and version
PASS [8.2] Project view menu of a pack: Companion Pack submenu (icon) with Inspect and Deploy only; not for other files
PASS [8.2] double-clicking a pack does not open it as text
PASS [8.3] Tools > AutoJs6 > Companion Pack: Inspect, Deploy to Devices, Make; Find Action shows the full titles
PASS [8.3] Inspect from the Tools menu first asks for a pack in a chooser
PASS [8.4] Inspect: '> autojs6-companion inspect ...' and the summary in the Companion Pack tab; Show Output
PASS [8.5] device dialog: adb devices as check boxes; deploy dialog: Deploy, Dry Run, Options collapsed then expanded
NOTE 8.6 command line 1.2.0; first sample: Deploying sample-full.aj6pack indeterminate true; progress: 0 of 1 devices ended / QV710AF65F: preparing fraction 0.0; cancel reached the task true; stopping Stopping the deployment of sample-full.aj6pack after the current step; result Dry run on 1 devices finished; nothing was changed on them.
PASS [8.6] Dry Run: progress 'Deploying ...' (command line 1.2.0: devices ended and the stage of the device; 1.1.0: indeterminate); a second action meanwhile is refused; cancel (1.2.0: the safe cancel, 'Stopping ...') and the result still comes
PASS [8.8] AutoJs6 6.8.0: the device fails with 'upgrade AutoJs6'
NOTE 8.7 list: 75 plugins, 2 after the filter 'pinyin'; count "1 of 75 plugins checked; checking none is fine."; facts true
PASS [8.7] Make dialog: Options collapsed, the plugins (1.2.0: the list of the official index, filter, count, facts; 1.1.0: typed, with the comment); saving over a file asks; the pack is made and inspected
PASS [8.0] no plugin warning or error in idea.log | []
```

第一次运行 (18:31 - 18:33) 有两项失败, 都是测试自己的假设, 改测试后重跑全部通过:

- 8.1 写死了命令行版本 "1.1.0"; 改为先运行 `--version` 取得版本再核对.
- 8.6 按第一次取样时进度是否确定来判断走 1.2.0 还是 1.1.0 的核对; 而 1.2.0 时在命令行的第一行读到之前进度本来就是不确定的 ("Waiting for autojs6-companion"), 于是误走了 1.1.0 的核对. 改为按命令行版本判断, 并等到进度变为确定 (已结束 0 / 1 台, 阶段 "QV710AF65F: preparing"); 取消没赶上 (演练已结束) 时不要求取消的那一行.

探针画的 `8.7-make-list` (列表, 筛选 "pinyin", 勾选 Pinyin4j 后的计数与说明) 已看过, 英文亮色下没有截断. 其余观感项的结果见第 4 节.

<a id="p10-visual"></a>

## 4. P10.3 界面验收与修正后的候选

维护者于 2026-11-27 确认观感通过. 最终候选由 `4e1197e` 构建, 5137035 字节, SHA-256 `b60a513b1e90e53571d09535db4e9242091c4ccb01410ac23a1e0e9e532f1715`. 下列界面来自 IntelliJ IDEA 2026.3 (IU-263.7307.200), 命令行 1.2.0. IDE 本身使用英文, 插件界面按场景切换中英文.

| 项 | 实测 |
|---|---|
| M1 / M2 / M5 制作 | 官方索引有 75 项. 筛选 `pinyin` 得到两项, 勾选两项后清空筛选, 计数仍是 2, Pinyin4j 仍在视野内并显示其包名与说明. 筛选到零项再清空, 两个勾选仍在. [英文亮色](companion-ui-2026-11-27/make-en-light.png) / [中文暗色](companion-ui-2026-11-27/make-zh-dark.png) / [清空筛选后](companion-ui-2026-11-27/make-cleared-zh-dark.png) |
| M3 部署 | 两台 API 33 模拟器实际部署. E4 直接读取后台任务弹窗里的 Swing 进度条并检查绘制状态. 已结束 0 / 2 台时是确定进度, 1 / 2 台时填充一半, 最后收到部署到 2 台设备的成功通知. [按原时间间隔录制的弹窗](companion-ui-2026-11-27/deploy-zh-dark.gif) / [半程截图](companion-ui-2026-11-27/half-zh-dark.png) |
| M4 / M5 取消 | 在安装 AutoJs6 时点击弹窗自己的取消按钮. IDEA 进入原生 Stopping 状态并收起取消图标. 插件发出一次安全取消, 在伴生包输出说明会等当前步骤完成. 安装完成后, 单独列出这台设备跳过的 Pinyin4j, 所有文件访问权限与应用文件步骤. [原生停止状态](companion-ui-2026-11-27/cancel-button-zh-dark.png) / [中文输出](companion-ui-2026-11-27/cancel-output-zh-dark.png) |

窗口中发现了只读 `ProgressIndicator` 数值时看不到的两个问题. IDEA 2026.3 会把恰为 0 的进度画成滚动条, 即使 `isIndeterminate` 已设为 false. 现在设备计数仍从零开始, 传给 IDE 的初值取一个小于一台设备所能占比例的正数. 完成一台后的 0.5 和最后的 1.0 都按实际台数计算. 取消时, 窄弹窗的说明行重复显示了标题中的包名, 导致等待原因被截断. 现已缩短中英文说明, 并在安全取消期间将说明发布到 IDE 状态栏, 结束即清除. 在实点原生按钮时, 这个版本的 IDE 会接管任务标题并停止刷新详情, 状态栏布局也由 IDE 决定. [原说明](companion-ui-2026-11-27/stopping-before-zh-dark.png) / [通过指标取消时的修正结果](companion-ui-2026-11-27/stopping-zh-dark.png)

`CompanionUiTest.deployOnEmulators` 在独立的 `emulator-5934` 和 `emulator-5936` 上通过 M3, M4 和插件日志检查. 伴生包内含 AutoJs6 6.8.1 (6642), Pinyin4j 1.4.1 (43) 与一个测试文件. 两台都使用只读的 AVD_API_33 副本. 实点取消与双设备实际部署只在这两台上进行. XQ-AT72 用于常规 `CompanionUiTest.companion` 的演练.

最终 zip 的常规 `CompanionUiTest.companion` 共 42 项检查通过. 英文亮色与中文亮色各 13 / 13, 英文暗色与中文暗色各 8 / 8, 四次的插件日志检查均通过. 中文亮色的首次运行中, 用于 8.8 的外部模拟器离线. 在本轮专用模拟器上装回 AutoJs6 6.8.0 后重跑, 13 项全部通过. 两台专用模拟器在各自的最后一项检查后关闭.

同一提交在独立检出中重跑 `CompanionDeviceE3Test.testListMakeTwoDevicesAndSafeCancel`, 上述两台模拟器 20 / 20 通过, `CompanionRealCliTest` 使用真实 1.2.0 和官方索引, 4 / 4 通过. 设备计数依次为 0 / 2, 1 / 2, 2 / 2. 制作和部署两条安全取消路径均通过, 随后重新部署成功. 先前共享检出中的设备断言也全部通过, 但工作机回传测试结果期间 Gradle 生成 HTML 报告失败. 以独立检出的成功构建为准.

## 不在本报告里

- 单测 (假命令行) 与真命令行冒烟: `CompanionCoreTest`, `CompanionProgressTest`, `CompanionServiceTest`, `CompanionActionsTest`, `CompanionRealCliTest` (结果见 ROADMAP P10.1 / P10.2 / P10.5 的结果行).

# E3: 伴生包的插件列表, 按设备进度与安全取消 (P10.2, P10.3, P10.5, 命令行 1.2.0) 2026-11-27

本文件是 ROADMAP P10.2 / P10.5 的设备测试报告, 也是 P10.3 (P8.2 伴生包一轮里等命令行 1.2.0 的两格) 的结果. 测试 `CompanionDeviceE3Test.testListMakeTwoDevicesAndSafeCancel` 经 `CompanionService` 运行真命令行, 与 Tools 菜单里的动作走同一条路径 (制作对话框与部署对话框由测试替身代答, 进度由测试的 `ProgressIndicator` 记录); 只有设置了 `AUTOJS6_TEST_COMPANION_P10_SERIAL` (两个序列号, 逗号分隔) 时才运行, 设备上不点按任何东西.

## 环境

| 项 | 值 |
|---|---|
| 设备 | 两台预置 AVD `AVD_API_33` (Android 13, x86_64, 只读 `-read-only -no-snapshot`, 每次冷启动), `emulator-5930` 与 `emulator-5932`, 经 `avd.sh` 在构建工作机上运行, 测试后已关闭 |
| AutoJs6 | 6.8.1 debug 6642 (x86_64, 宿主工作区 2026-11-27 14:42 的构建, SHA-256 `f1cb0c4df521edd6deea17b41748c931f85b02f7202faab6dc3a8287eb85baa8`, 经 `--host-apk` 传入; 测试开始时两台都没有安装) |
| 命令行 | `autojs6-companion` 1.2.0 (命令行仓库 `ace9760`, `node dist/cli.js`), Node.js 24.15.0; 安装包缓存 `AUTOJS6_COMPANION_CACHE` 指向一个新建的空目录 |
| 插件 | 本仓库 `cfbd567` (master), IntelliJ IDEA Ultimate 2024.2.6 测试 IDE |
| 伴生包 | 测试当场从插件列表勾选 Pinyin4j 制作两个: 只列插件 (827 字节) 与内嵌安装包 (444358 字节), 各带 1 项权限与 1 个文件 |

与 P10.2 / P10.5 验收写的 "自建 API 35 模拟器" 不同: 模拟器在构建工作机上运行 (2026-11-20 起), 预置 AVD 已拷在那里, 用 `-read-only -no-snapshot` 每次都是干净的冷启动, 不必再建一台几个 GB 的临时 AVD. 两台设备都是模拟器, 与 P10.3 写的 "两台, 其中一台可以是模拟器" 不同: 测试先卸掉设备上的 AutoJs6 与 Pinyin4j (部署中的取消发生在安装 AutoJs6 时), 在真机上会清掉那台手机上 AutoJs6 的数据, 所以没有在真机上跑, 留给维护者决定. P8.2 的伴生包一轮同样只用模拟器 (`device-matrix-2026-11-20.md` 第 5 节); 两格核对的是插件与命令行之间的列表, 进度与取消.

## 运行

```shell
AUTOJS6_TEST_COMPANION_P10_SERIAL=emulator-5930,emulator-5932 \
AUTOJS6_TEST_COMPANION_HOST_APK=<AutoJs6 x86_64 安装包> \
AUTOJS6_COMPANION_CACHE=<空目录> \
AUTOJS6_TEST_COMPANION_REPORT=<结果文件> \
D:/idea-projects/.claude/tools/build_gate.sh ./gradlew :plugin:test --tests 'io.github.supermonster003.autojs6.jetbrains.companion.CompanionDeviceE3Test' --no-daemon
```

命令行默认取 `D:/idea-projects/AutoJs6-Companion-CLI` (可用 `AUTOJS6_COMPANION_CLI` 改). 环境里有以 `SERIAL` 结尾的变量, 构建闸门把它留在本机运行.

## 结果: 20 项通过, 0 项失败 (第三轮, 16:38 - 16:40)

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

## 不在本报告里

- 单测 (假命令行) 与真命令行冒烟: `CompanionCoreTest`, `CompanionProgressTest`, `CompanionServiceTest`, `CompanionActionsTest`, `CompanionRealCliTest` (结果见 ROADMAP P10.1 / P10.2 / P10.5 的结果行).
- 界面自动化 `CompanionUiTest` 8.6 / 8.7 (真实 IDE 窗口里的进度文字, 停止中的文字, 列表的筛选与勾选) 已写好并编译通过, 本轮没有运行.
- 进度条与列表的观感: 维护者手测清单 `D:/idea-projects/.claude/boards/notes/jetbrains/jb-p10-companion-manual-checklist.md` (5 项, 约 10 分钟).

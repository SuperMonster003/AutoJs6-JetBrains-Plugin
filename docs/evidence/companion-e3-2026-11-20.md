# E3: 伴生包命令 (P9.6 退化路径, 命令行 1.1.0) 2026-11-20

本文件是 ROADMAP P9.6 的设备测试报告 (附录 G 的 E3). 测试类 `plugin/src/test/kotlin/.../companion/CompanionDeviceE3Test.kt` 经 `CompanionService` 运行真命令行, 与 Tools 菜单里的动作走同一条路径; 只有设置了 `AUTOJS6_TEST_COMPANION_SERIAL` 时才运行, 设备上不点按任何东西, 口令从不打印.

## 环境

| 项 | 值 |
|---|---|
| 设备 | 自建 AVD `jb_p9c_e3_api35` (API 35, x86_64, google_apis, `emulator-5916`), 测试后已删除 |
| AutoJs6 | 6.8.1 debug 6642 (`--host-apk` 传入的 x86_64 包, 部署前设备上未安装) |
| 命令行 | `autojs6-companion` 1.1.0 (包目录形式, `node dist/cli.js`), Node.js 24.15.0; 插件列表与机器可读进度要等 1.2.0, 本轮按退化路径测 |
| 插件 | 本仓库 `56452b5` (master), IntelliJ IDEA Ultimate 2024.2.6 测试 IDE |
| 伴生包 | 用宿主的 p3c 测试工具在同一台 AVD 上由 AutoJs6 6.8.1 导出: 1 个内嵌插件 (Pinyin4j), 29 个设置分类 (含加密部分, 带口令槽), 1 项权限, 4 个文件, 452739 字节 |

## 运行

```shell
AUTOJS6_COMPANION_CLI=<命令行包目录> \
AUTOJS6_TEST_COMPANION_SERIAL=emulator-5916 \
AUTOJS6_TEST_COMPANION_PACK=<伴生包> \
AUTOJS6_TEST_COMPANION_PASSWORD_FILE=<口令文件, 第一行> \
AUTOJS6_TEST_COMPANION_HOST_APK=<AutoJs6 x86_64 安装包> \
AUTOJS6_TEST_COMPANION_REPORT=<结果文件> \
./gradlew :plugin:test --tests "*CompanionDeviceE3Test*" --rerun --no-configuration-cache
```

## 结果: 43 项通过, 0 项失败

其中 23 项是逐个日志文件的口令检查, 测试 IDE 的 21 个 open-telemetry 文件在下面折成一行.

```text
PASS command-line: 1.1.0, catalog false, progress false
PASS adb: PATH, Android Debug Bridge version 1.0.41
INFO before: org.autojs.autojs6 not installed, io.github.supermonster003.autojs6.plugin.pinyin4j not installed
PASS pack: 452739 bytes, 1 plugins (1 embedded), settings 29 categories, sealed true, password slot true, 1 permissions, 4 files
PASS inspect: exit 0, structure true, problems [], warnings [], index notes 1, index error false
PASS dry-run: exit 0, DeploySummary(devices=1, done=0, incomplete=0, failed=0, planned=1), device planned, password asked 0
PASS dry-run-changes-nothing: org.autojs.autojs6 not installed, io.github.supermonster003.autojs6.plugin.pinyin4j not installed
PASS devices-listed: 8 devices online or not
PASS deploy: exit 0 in 44 s, DeploySummary(devices=1, done=1, incomplete=0, failed=0, planned=0), device done, error null, undone [], password asked 1
PASS deploy-settings: settings DONE, password unused, password file true, locked []
PASS deploy-host: INSTALLED, package:org.autojs.autojs6 versionCode:6642
PASS deploy-plugins: pinyin4j INSTALLED
PASS deploy-installed: package:org.autojs.autojs6 versionCode:6642, package:io.github.supermonster003.autojs6.plugin.pinyin4j versionCode:43
PASS deploy-again: exit 0 in 18 s, DeploySummary(devices=1, done=1, incomplete=0, failed=0, planned=0), device done, error null, undone [], password asked 2
PASS deploy-again-settings: settings DONE, password unused, password file true, locked []
PASS again-skipped: host SKIPPED, plugins pinyin4j SKIPPED
PASS output-has-no-password: 5781 characters, 7 commands
PASS command-has-no-password: the password goes through AUTOJS6_COMPANION_PASSWORD only
PASS notifications-have-no-password: 4 notifications
PASS log-has-no-password idea.log: 1518128 characters
PASS log-has-no-password opentelemetry.json: 697 characters
PASS log-has-no-password open-telemetry-*: 21 files (one PASS line each, folded here)
INFO ide-logs: 23 files, 2211177 characters searched in .intellijPlatform/sandbox/plugin/IU-2024.2.6/log-test
PASS logcat-has-no-password: 421541 characters
PASS debug-log-has-no-password: 24 records, 8 process starts
```

## 说明

- 设置导入的口令状态: 宿主无人值守入口 (契约 v1, `content call ... --method status`) 对 "这台设备导出的包" 报 `password: unused` (设备密钥已能打开加密部分), 宿主自己的检查也同时接受 `used` 与 `unused`. 测试因此检查: 口令文件已送达 (`passwordFile: true`), 设置导入完成, 没有仍锁定的部分, 口令状态是 `used` 或 `unused`. 第一轮按 "必须是 used" 写的两项因此失败, 改正后本轮通过.
- 口令泄漏的修复 (T177): 第一轮在 Gradle 的测试结果 (JUnit XML, 二进制输出事件, HTML 报告) 里发现了口令. 来源是 `GeneralCommandLine.createProcess()` 写进调试日志的进程环境, 测试框架在用例失败时把调试日志打进测试输出, 用户打开调试日志时同样会写进 idea.log. 修法: 口令不再放进 `GeneralCommandLine` 的环境, 只在覆写的 `createProcess(ProcessBuilder)` 里加到进程构建器 (在写日志之后). 回归单测 `testPasswordIsNotInTheDebugLogOfTheProcessStart` 与本轮新增的 `debug-log-has-no-password` 一项都截取该类别的调试日志确认没有口令; 第一轮留下的测试结果已删除.
- 运行后对 Gradle 日志, `plugin/build` 与测试 IDE 沙盒做了口令扫描 (只计数): 6892 个文件, 约 624 MiB, 命中 0.
- 未覆盖 (等命令行 1.2.0): 制作时的插件列表, 按设备进度条; 联网制作只列 1 个插件的包 (P9.5 的冒烟). 界面外观等 E4 由维护者从磁盘安装后目检.

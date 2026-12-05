# AutoJs6 JetBrains 插件路线图 (ROADMAP)

`AutoJs6-JetBrains-Plugin` (Marketplace 名称 `AutoJs6 Official`) 是 AutoJs6 的 JetBrains IDE 开发插件: 在 IDEA, WebStorm, PyCharm, Android Studio 等基于 IntelliJ 平台的 IDE 里连接设备, 运行与停止脚本, 查看日志, 保存文件与同步项目, 浏览与编辑设备文件. 目标是与 `AutoJs6-VSCode-Extension` 1.1.0 的全部功能以及 1.3.0 的伴生包命令 (Q33) 对齐, 并补上几项 JetBrains 侧的增强.

本文件是本仓库唯一的路线图, 覆盖插件 1.0.0 (全部非调试功能) 与其后的伴生包补齐 (P10, 2026-11-23 按 Q98 = 先发布从 1.0.0 移出). 立项于 2026-11-13 (主题 `jetbrains`), 经四轮选择题 (Q1 - Q16) 定稿. 断点调试不在本文件: 它属于 3-Probe Debugger 路线图 (`D:/idea-projects/AutoJs6-Plugin-Three-Probe-Debugger/ROADMAP.md` 的 P9), 在本文件的 1.0.0 之上接入, 随插件 1.1.0 发布. 插件 1.1.0 由两部分组成 (Q102): 调试由 3-Probe ROADMAP P9 负责 (含 1.1.0 候选包与两种环境的 Plugin Verifier, P9.4), 伴生包补齐由本文件 P10 负责 (P10.4 在同一版本上重打候选并补跑校验). 涉及三个仓库: 本仓库, 宿主 `AutoJs6` (握手与文案的配套修改), `AutoJs6-VSCode-Extension` (协议文档与握手字段).

## 0. 当前结论

- 状态: 批次 1, 2, 3 已完成. P2 完成 (9 / 9, 2026-11-19, `42830dd` / `8129ea8`, jb-p2-connection): 应用级设备服务与监听, 设置页 (附录 D 全部 27 项), 四种连接方式与恢复, ADB 探测与下载, 局域网发现, 二维码, 配对与已信任设备, 设备列表与状态栏, 目标设备下拉框; G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 上 E3 28 / 28 + 下载 3 / 3, 外观等 E4. P3 完成 (6 / 6, 2026-11-19, `fc56a77` / `3ec8d7a` / `ff85e1a` / `f148189` / `32cd009` / `72638f3` / `b3176e8`, jb-p3-run): `script` 事件解析与 `script.lifecycle` 声明, 七个运行 / 停止 / 保存动作, 运行配置 `AutoJs6 Script` / `AutoJs6 Project` 与行号槽图标, 运行会话与 Run 工具窗口状态标签, `AutoJs6 Log` 工具窗口 (每台设备一个标签, 级别过滤, `文件:行号` 链接), 没有设备时的引导; E3 在 XQ-AT72 上两轮全部通过 (宿主 6641: 26 / 26, 含 P7.4 的 6642: 28 / 28, 报告 `notes/jetbrains/jb-p3-run-e3-report.md`), 外观等 E4. P5 完成 (8 / 8, 2026-11-19, `52b4759` / `dd5ebcf` / `1af3eed` / `b6d14a9` / `31790d4`, jb-p5-remotefs): 设备文件区 (两个根, 懒加载, 拼音排序, 断开置灰), 设备文件的本地副本与保存后回传 (冲突, 尚未上传与重试), 文件操作与错误提示, 上传, 下载与 "下载并打开为项目", 分块传输与取消, 项目视图的 "AutoJs6 设备" 节点与其中的动作和拖放; G8441 上 E3 60 / 60, 外观等 E4. P4 完成 (6 / 6, 2026-11-19, `ae0aff4` / `b2cab55` / `5e62a73` / `9b052fc`, jb-p4-project): 项目模型与六个项目动作, 用模板新建项目 (Tools 菜单与 IDEA / WebStorm 的新建项目对话框), 增量运行 / 保存与重新运行, 完整同步, 从设备拉取变更 (对话框与差异预览), 保存时自动同步, 发送前先保存该项目的编辑器; XQ-AT72 上 E3 36 / 36, 对话框外观等 E4. P6 完成 (7 / 7, 2026-11-20, `784bd6e` / `990d655` / `091318d` / `ce00fe4` / `788767b` / `b5a0621` / `ad54ea1`, jb-p6-extras): 与 VSCode 扩展兼容的 HTTP 命令桥 (16 个命令), 按系统区分第一键的两段式快捷键与两份 VSCode 键位方案, 声明文件自动挂载 (内置 npm 包, 设置页, 检查并下载更新), `project.json` Schema (两种语言), 查看在线文档 / 新建脚本文件 / 选择设备等动作与编辑器浮动工具栏, 覆盖全部包的国际化检查; G8441 上 E3 16 / 16, 键位方案切换, Linux 快捷键接管, 声明文件补全, 语言切换与 Android Studio 冒烟等 E4 (清单见 E3 报告末尾). P9 完成 5 / 7 (2026-11-20, `56452b5`, jb-p9-companion): 命令行 `autojs6-companion` 的定位, 版本核对与子进程封装, `.aj6pack` 文件类型与右键 / Tools 菜单, 检查, 部署到设备 (多设备, 演练, 选项, 加密设置的口令只经子进程环境变量), README 与 changelog; P9.5 (制作) 与 P9.6 (进度, 取消与设备测试) 已完成命令行 1.1.0 的退化路径 (手动输入插件名, 不确定进度, 取消只停止等待), 插件列表与按设备进度条等命令行 1.2.0 (companion 主题); 自建 AVD 上伴生包 E3 43 / 43 通过. 同卡实施 Q81 = B (`548c901`): 重新完整同步先列出设备上多出的文件, 勾选后删除; XQ-AT72 上 E3 22 / 22. P0 完成 (7 / 7): P0.1 - P0.3, P0.7 已完成 (2026-11-19, `9c1796b`): Gradle 多模块骨架, CI 工作流, changelog 与 README 生成器 (十种语言), 图标; P0.4 - P0.6 三个 spike 已完成 (2026-11-19, jb-p0-spikes, 不提交产品代码, 笔记 `notes/jetbrains/spike-*.md`), Q30 - Q32 已决 (2026-11-19 02:05: Q30 = A 本地副本 + 保存后后台回传, Q31 = A 宿主 `script.lifecycle` 事件 + Run 工具窗口状态标签, Q32 = 做 项目视图设备节点). P7.1 - P7.3 已完成 (2026-11-18, 宿主 `1b693bb17` / `ebdd75d20`, VSCode 扩展 `1037732`, 均未推送): 宿主按客户端类型校验与显示, 文案通用化, protocol.md 3.2 "客户端身份"; P7.4 已完成 (2026-11-19, 宿主 `288e6a8bf` / `77da502ec`, VSCode 扩展 `c56b54a`, 均未推送): 宿主 `script.lifecycle` 事件与 `script.list`, protocol.md 第 12 节; P7 由此完成 (4 / 4). P1 (协议核心) 已完成 (2026-11-19, `7767377` / `6809844`, jb-p1-protocol): `protocol` 模块的帧与消息, 假设备端, 握手, 心跳与 bye, 两个方向的连接, 自动重连, 命令, 请求, 分块传输, 同步与拉取算法, 97 项单测. P8 已做完现在能做的部分, 6 条都未勾选 (2026-11-20, `6689950`, jb-p8-release): Plugin Verifier 242 至 263 8 个大版本全部 Compatible (`docs/api-usage.md`, `docs/evidence/verify-2026-11-20.md`; 缓存移出用户目录, 全矩阵分组, T187), 设备矩阵两轮 (6.8.0 临时 AVD, 含 P7 的 XQ-DQ72 + XQ-AT72) 与伴生包一轮通过 (`docs/evidence/device-matrix-2026-11-20.md`, T188), README 差异清单与描述, `release.yml` 与 `docs/releasing.md`, 版本号与 changelog, `docs/debug-integration.md`; 剩五款 IDE 冒烟与从磁盘安装 (E4), 命令行 1.2.0 的三处, Marketplace 截图, 证书与发布操作 (维护者). E4 (2026-11-22, `be10d89`, jb-e4-guide): 清单第 1 - 10 节 93 项由界面自动化 (T189, `docs/e4-automation.md`) 通过 80 项, 部分覆盖 3 项, 五款 IDE 冒烟全部通过 (P8.1 勾选), Marketplace 截图候选已截取; 修复 14 处缺陷 (T190 - T203), 新待决 Q96 / Q97; 剩手测 8 项 (两批各约 25 分钟, 看板笔记 `jb-e4-guide-manual-checklist.md`) 与缺环境的 2 项 (3.1, 7.5), 报告 `docs/evidence/e4-2026-11-22.md`. E4 手测 (2026-11-23, `590a767`, jb-e4-guide): 两批手测与待决的 3 项都做完, 93 项中 92 项通过, 7.1 部分覆盖 (macOS 实机, 维护者选跳过并注明); 手测中修复 4 处 (T204 - T207, 含新界面侧边栏图标), 7.5 改为自动化 (T208), 截图重拍; P8.2 - P8.5 只剩命令行 1.2.0 的三处与证书 (维护者). Q96 = A, Q97 = B 已决 (2026-11-23, 维护者全部采用推荐值), Q97 已实施 (`2236724`, T209). 发布收尾 (2026-11-23, jb-release-prep): 维护者选 Q98 = 先发布 (1.0.0 不等命令行 1.2.0), 依赖命令行 1.2.0 的部分 (P9.5 的插件列表, P9.6 的按设备进度条, P8.2 伴生包的两格, F13 行与 README 伴生包一节的终稿) 移到新阶段 P10 (4 条, 后续版本, 暂记 1.1.0, T210); P9.5 / P9.6 改写为命令行 1.1.0 的路径后勾选, P8.2 - P8.5 与 P8.6 第一项勾选: 1.0.0 范围 67 条中 66 条完成, 只剩 P8.6 第二项 (维护者的发布操作); 用户可见文案改为对 1.0.0 准确的说法 (T211, `d17dd85` / `3a3d009`, 文档站 `9fd3290a`); 对最终包重跑 Plugin Verifier 全矩阵 (T212, 见 P8.1); Marketplace 截图入库 `docs/marketplace/` (T213, Q99 按推荐先行); `docs/releasing.md` 改为 1.0.0 的实际步骤 (T214). 发布 (2026-11-26, jb-release-guide): 1.0.0 已发布, 1.0.0 范围 67 / 67 完成. 维护者建仓, 注册厂商, 准备证书与令牌并填好 secrets; 首推前改写历史去掉一处个人路径 (`c131f4f`); `released_date` 改为 2026/11/26 (`6f0a185`); 签名校验接到 `signPlugin` 的输出 (`7798c5d`); 首次上传因与第三方插件重名被拒, Marketplace 名称改为 `AutoJs6 Official` (Q100, `5bbb177`); 签名包在 IDEA 2026.3 + 平板 968e9f18 上冒烟 11 / 11 后由维护者上传, 当天审核通过并公开 (插件页 https://plugins.jetbrains.com/plugin/36490-autojs6-official); tag `v1.0.0` (= `5bbb177`) 的工作流跳过上传并建 GitHub Release (https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/releases/tag/v1.0.0), 附件 zip 与 Marketplace 上传的逐字节相同 (T215); 仓库变量 `MARKETPLACE_PUBLISH` 已删, 之后的 tag 自动上传. P8.6 第二项勾选, P8 完成 (6 / 6). 剩 P10 (等命令行 `autojs6-companion` 1.2.0) 与 3-Probe P9 (可以开始). 2026-11-27: 3-Probe P9 做完调试部分的 1.1.0 候选 (`f032696`); 批次 11 (jb-p10-companion) 在同一版本上补伴生包: P10.1 插件列表, P10.2 按设备进度, P10.5 安全取消完成 (`cfbd567`), P10.3 的两格通过设备测试, 维护者已确认界面观感. `4e1197e` 修正制作列表选中项与部署进度的显示, 在真实 IDE 的后台任务弹窗复验. P10 共完成 4 / 5, 剩 P10.4 发布. 最终候选与校验见 `docs/evidence/verify-2026-11-27-companion.md`, 界面实录见 `docs/evidence/companion-e3-2026-11-27.md` 第 4 节. 2026-11-28: 3-Probe 批次 21 (probe-jb-e4-fix) 按 XQ-DQ72 目检的结论修正调试部分 (3-Probe T310 - T316, `53129ab` / `6133e03` / `e92d0bd`) 后重打候选 (`6133e03`, 5150782 字节, SHA-256 `f8ee5b30...`), 全矩阵两种环境 16 / 16 Compatible (`docs/evidence/verify-2026-11-28-e4-fix.md`), 此前的候选作废; 1.1.0 的发布改由 3-probe 主题带. 2026-11-30: 3-Probe 批次 22 (probe-jb-node-wait) 在 `5412032` (Codex, 项目保存进度) 之后修正 Node.js 手动附加的通知, 控制台与等待时限 (3-Probe T317 / T318, Q235 / Q236, `0ea6bc8`) 并重打候选 (`0ea6bc8`, 5154161 字节, SHA-256 `6b26f939...`), 全矩阵两种环境 16 / 16 Compatible (`docs/evidence/verify-2026-11-30-node-wait.md`), 此前的候选作废. 同日: 3-Probe 批次 24 (probe-jb-ci-requests) 查明 ubuntu CI 的间歇失败并修好 (测试用的 200 ms 心跳, 3-Probe T323 / T324, `1a7c3ca`), 修正发送大帧时的心跳 (3-Probe Q239, T325, `a9f2879`), 连同手测后的通知文案 (Codex, `78a6ce6`) 重打候选 (`a9f2879`, 5156847 字节, SHA-256 `6f2c41d7...`), 全矩阵两种环境 16 / 16 Compatible (`docs/evidence/verify-2026-11-30-slow-link.md`), 此前的候选作废. 2026-12-05: 3-Probe 批次 26 (probe-rel-jetbrains) 为最后一版收尾 (文档地址迁到 supermonster003.github.io, 停更说明, 声明文件 4.88.0, changelog 的发布日期) 并重打候选 (`6ea3abe`, 5426536 字节, SHA-256 `30fbefd9...`), 全矩阵两种环境 16 / 16 Compatible, 已公开的 AutoJs6 6.8.1 与 3-Probe Debugger 1.1.0 上真机 E3 全部通过 (`docs/evidence/verify-2026-12-05-release.md`); 同日推送 tag `v1.1.0` (= `b4c2c80`) 发布 1.1.0, 上传 Marketplace 并建 GitHub Release. 这是最后一个版本, P10 完成 (5 / 5), 本路线图 72 / 72 全部完成.
- 调度: 看板 `D:/idea-projects/.claude/boards/jetbrains.md`, 调研笔记 `D:/idea-projects/.claude/boards/notes/jetbrains/` (brief.md 是选择题逐题结果, research-01 是 VSCode 扩展功能清单, research-02 是 JetBrains 平台现状). 调度由维护者在新会话 (桌面端已保存环境 dispatch) 输入 `/dispatch jetbrains` 启用.
- 第一批建议: [P0.1 + P0.2 + P0.3 + P0.7] (仓库骨架, 本仓库唯一写者) 与 [P7.1 + P7.2 + P7.3] (宿主配套) 两张卡片并行, 见第 6.2 节.
- 编号: 固定决策 D1 - D18, 派生决策 T1 - T34 (子会话新增从 T40 起, 已用 T40 - T48), 待决事项从 Q30 起 (Q1 - Q16 是立项选择题, 已全部作答; Q33 已决, Q34 已决 = A, Q35 已决 = B (非推荐项)). 派生决策已用到 T55 (P7 卡片 T50 - T55), 待决 Q40 - Q45 段未用. spike 卡片新增 T70 - T72; Q50 - Q55 段未用. Q30 - Q32 已决 (2026-11-19). 批次 3 分段: jb-p2-connection 用 Q60 - Q65 / T85 - T99, jb-p7-lifecycle 用 Q56 - Q59 / T80 - T84. P2 卡片新增 T85 - T93 与待决 Q60, Q61 (Q62 - Q65 未用). 派生决策 T80 - T84 (P7.4 卡片), 待决 Q56 - Q59 段未用. 批次 4 分段: jb-p3-run 用 Q66 - Q72 / T100 - T114, jb-p5-remotefs 用 Q73 - Q79 / T115 - T129. P3 卡片新增 T100 - T114 与待决 Q66 (Q67 - Q72 未用); Q60, Q61 已决 (2026-11-19 13:26, 都是 A). 批次 5: jb-p4-project 用 Q81 - Q87 / T130 - T144, 新增 T130 - T139 与待决 Q81, Q82 (Q83 - Q87, T140 - T144 未用); Q66, Q80 已决 (2026-11-19 20:29, 都是 A). jb-p6-extras 用 Q88 - Q94 / T145 - T159, 新增 T145 - T154 与 Q88, Q89 (Q90 - Q94, T155 - T159 未用). Q81 (B, 非推荐项), Q82 (A), Q88 (B, 非推荐项), Q89 (A) 已决 (2026-11-20); Q88 = B 已实施 (T154), Q81 = B 已实施 (`548c901`, jb-p9-companion). 批次 6: jb-p9-companion 用 Q95 - Q104 / T160 - T179, 新增 T160 - T177 与待决 Q95 (Q95 已决 = A, 2026-11-20; Q96 - Q104, T178 - T179 未用). 批次 7: jb-p8-release 用 Q105 - Q114 / T180 - T199, 新增 T180 - T188 (Q105 - Q114, T189 - T199 未用). 批次 8: jb-e4-guide 从 Q96 / T189 起, 新增 T189 - T209 与待决 Q96, Q97 (Q96 = A, Q97 = B 已决, 2026-11-23; 下一个空号 Q98 (Q105 - Q114 仍未用), T210). 批次 9: jb-release-prep 从 Q98 / T210 起, 新增 T210 - T214 与 Q98 (已决 = 先发布), Q99 (已按推荐先行待确认); 下一个空号 Q100 (Q105 - Q114 仍未用), T215. 发布引导 jb-release-guide 从 Q100 / T215 起, 新增 Q100 (已决 = B `AutoJs6 Official`, 非推荐项) 与 T215; 下一个空号 Q101 (Q105 - Q114 仍未用), T216. 批次 11: jb-p10-companion 从 Q101 / T216 起, Q101 (= 并入 P10, 推荐项) 与 Q102 (= 并入 1.1.0, 推荐项) 已决 (2026-11-27 09:3x, 调度会话出题), 新增 T216 - T218; 下一个空号 Q103 (Q105 - Q114 仍未用), T219.
- 范围 (2026-11-18, Q33): 维护者拍板 VSCode 扩展 1.3.0 的三条伴生包命令进 1.0.0, 新增阶段 P9 (7 条, 在 P8 之前完成), 合计 66 条; 2026-11-19 按 Q32 = 做改写 P5.7 并新增 P5.8, 合计 67 条; 对齐基线改为扩展 1.1.0 的全部非调试功能 + 1.3.0 的伴生包命令. 2026-11-23 按 Q98 = 先发布新增 P10 (4 条, 后续版本), 合计 71 条: 1.0.0 范围 67 条, 后续版本 4 条. 2026-11-26 1.0.0 发布, 1.0.0 范围 67 / 67 完成, 剩 P10 的 4 条. 2026-11-27 按 Q101 = 并入 P10 新增 P10.5 (安全取消), 合计 72 条: 1.0.0 范围 67 条, 后续版本 5 条 (P10, Q102 定为插件 1.1.0). 2026-12-05 1.1.0 发布, 72 / 72 全部完成 (AutoJs6 已停止维护, 1.1.0 是最后一个版本).
- 不依赖 3-Probe: 1.0.0 的全部功能只需要已公开的宿主 6.8.0 (协议 v2); 宿主配套修改 (P7) 只改善显示与校验, 不是前置条件.

## 1. 固定决策 (维护者拍板, 不再重问)

来源列的 Qn 是本主题立项选择题编号 (逐题原文与选项见 `notes/jetbrains/brief.md`); "3-probe Qn" 指 3-Probe Debugger 立项时的选择题. 标 "非推荐项" 的是维护者有意选择的方案, 后续会话不要建议改回.

| 编号 | 事项 | 决定 | 来源 |
|---|---|---|---|
| D1 | 归属与版本 | 本主题负责 JetBrains 插件 1.0.0 的全部非调试功能, 包括仓库骨架, 设备连接, 运行 / 停止 / 日志 (这三块原先划在 3-Probe 路线图的 P9, 现移到本主题). 1.0.0 不含调试, 只依赖已公开的宿主 6.8.0. 调试由 3-Probe 的 P9 在 1.0.0 之上接入, 随插件 1.1.0 发布 | Q1 |
| D2 | 仓库与名称 | 仓库 `AutoJs6-JetBrains-Plugin`; Marketplace 名称 `AutoJs6 Official` (原定 `AutoJs6`, 2026-11-26 上传时与第三方插件重名被拒, 按 Q100 改; 只改显示名, 工具窗口, 菜单与设置页仍叫 AutoJs6; 上架规则不允许名称含 Plugin / IntelliJ / JetBrains 及其产品名, 上限 30 字符, 且不能与已有插件重名); 插件 id `io.github.supermonster003.autojs6.jetbrains` | Q4, Q100, 3-probe Q20 |
| D3 | 支持的 IDE | 全部基于 IntelliJ 平台的 IDE. 只硬依赖平台模块 `com.intellij.modules.platform`; JavaScript 相关增强与调试 (LSP4IJ) 是可选依赖, IDE 里有才启用 | Q2 |
| D4 | 最低 IDE 版本 | 2024.2 (since-build 242), 与 LSP4IJ 的下限一致. 不设 until-build; 每次发布对 242 至当时最新的全部大版本做兼容性校验 (立项时为 242 - 263 共 8 个); 1.1.0 起每个版本各校验两种环境 (`-PverifyOptional=with|without`: 有与没有可选依赖 LSP4IJ 等, 3-Probe P9.4) | Q3 |
| D5 | 功能范围 | 对齐 VSCode 扩展 1.1.0 的全部功能 (12 组, 38 条命令, 22 个配置项, 见附录 A). 非推荐项 (3-Probe 立项时的推荐是只做调试 + 运行与日志) | 3-probe Q13 |
| D6 | 界面布局 | 侧边工具窗口 `AutoJs6` (上: 设备, 下: 设备文件), 底部工具窗口 `AutoJs6 Log` (每台设备一个标签), 状态栏指示器 `AutoJs6: N` | Q5 |
| D7 | 运行入口与快捷键 | 提供 `AutoJs6 Script` / `AutoJs6 Project` 运行配置 (工具栏运行按钮, 行号槽与右键菜单, 标准的 Shift+F10 运行与 Ctrl+F2 停止); 其余动作用两段式快捷键 Ctrl+Alt+6 接字母 (沿用 VSCode 扩展已有的 R / N / S / Q 并补齐); 默认不占用 F6 系列 (JetBrains 默认键位里是重构快捷键). 另附一套可在 Keymap 设置里切换的键位方案, 启用后 F6 系列与 VSCode 扩展完全一致. 非推荐项 (推荐是不附带键位方案) | Q6 |
| D8 | 语言 | 界面文案英文 + 简体中文, 跟随 IDE 语言, 设置里可显式指定; README 十种语言, changelog 十种语言 (与 VSCode 扩展仓库一致) | Q7 |
| D9 | 额外增强 | 四项都做: (a) 声明文件自动挂载 (带 JavaScript 支持的 IDE 里把 AutoJs6 的 d.ts 挂为 JS 库); (b) project.json 补全与校验 (JSON Schema); (c) 保存时自动同步 (可开关, 默认关); (d) 日志跳转与过滤 (按级别着色与过滤, 日志里的 文件:行号 可点击) | Q8 |
| D10 | 宿主配套 | 宿主配套修改: 握手增加客户端身份字段 (类型, 版本, IDE 名称), 宿主按客户端类型显示与校验; 约 12 条写死 VSCode 的文案改为按客户端类型显示 (11 个语言目录); 管理器对话框显示 IDE; 随宿主当时的开发版本 (立项时 6.8.1). 插件对已发布的 6.8.0 以兼容方式握手 | Q9 |
| D11 | adb | 插件不内置 adb. 探测不到时提供一键下载: 从 Google 官方地址下载 platform-tools 到插件数据目录 (Windows / macOS / Linux, 下载前显示许可提示并由用户确认). 非推荐项 (推荐是不内置也不下载, 只提示配置路径) | Q10 |
| D12 | 发布渠道 | JetBrains Marketplace + GitHub Release (附签名的 zip, 可从磁盘安装). CI 在打 tag 时构建, 签名并发布 | Q11 |
| D13 | 发布节奏 | 1.0.0 一次到位: 全部非调试功能与四项增强做完后发布; 开发期间只做本地构建与真机验证, 不发预览版 | Q12 |
| D14 | 设备目录进项目视图 | VSCode 的 "浏览设备文件" 能把设备目录加为工作区文件夹, JetBrains 的项目视图只接受本地目录. 处理: 设备文件在工具窗口里浏览与编辑, 另提供 "下载目录到本地"; 外加一条评估 (P0.6): 试验在项目视图里加 "设备" 节点的可行性, 可行就做, 不可行在文档里写明差异, 结论由维护者拍板 (待决 Q32). 非推荐项 (推荐是不评估, 只用下载代替) | Q13 |
| D15 | 多设备目标 | 工具栏有目标设备下拉框 (全部设备 / 某一台), 运行与保存都对下拉框选中的目标生效, 默认 "全部设备"; 另保留 "指定设备运行 / 保存到指定设备" 动作. 非推荐项 (推荐是固定为全部已连接设备) | Q14 |
| D16 | 默认端口 | 与 VSCode 扩展相同: 监听 6347 (设备连入), 本机 HTTP 命令桥 10347; 连接设备的默认端口 7347. 端口被占用时提示并可在设置里改 | Q15 |
| D17 | 声明文件来源 | 项目的 `node_modules` 里有 `@sm003/autojs6-dts` 时用它; 没有时用插件内置的压缩包 (约 3 MB); 设置里可检查并下载更新的版本 | Q16 |
| D18 | 立项会话交付 | 立项会话 (local_16d18192) 只交付本文件, `git init` 与首次 docs 提交, 看板与批次 1 卡片草稿; 不启动调度, 不发任务卡片 | 任务说明 |

## 2. 派生决策 (立项会话根据调研定的技术取舍, 子会话可在实施中提出修订并登记)

| 编号 | 事项 | 决定 |
|---|---|---|
| T1 | 仓库结构 | Gradle 多模块. `protocol`: 纯 JVM 库, 不依赖 IntelliJ 平台, 只用 JDK 与 Gson (`compileOnly`, 运行时用平台自带的; 测试用独立依赖), 不用协程, 对外是回调与 `CompletableFuture`; 包 `io.github.supermonster003.autojs6.devprotocol`. `plugin`: IntelliJ 插件, 包 `io.github.supermonster003.autojs6.jetbrains`. 协议与同步算法都放 `protocol`, 这样单测不需要启动 IDE |
| T2 | 构建 | IntelliJ Platform Gradle Plugin 2.x (建仓时的最新版, 立项时 2.20.1), Kotlin, JVM 21, Gradle Wrapper; since-build 242, 不设 until-build; 编译目标平台取 2024.2 (保证不误用新 API), Plugin Verifier 覆盖到最新 |
| T3 | 依赖声明 | `plugin.xml` 硬依赖只有 `com.intellij.modules.platform`. 可选依赖各带独立配置文件: `JavaScript` (声明文件挂载, JS / TS 文件的行号槽), JSON 模块 (project.json Schema 与行号槽; 2024.2 里 JSON 在平台内, 2024.3 起是独立模块 `com.intellij.modules.json`, 两种情况都要生效), `com.redhat.devtools.lsp4ij` (留给 3-Probe 的 P9, 本主题不加) |
| T4 | 服务划分 | 应用级服务: 设备管理 (连接表与事件), 监听 (6347), 已信任设备, HTTP 命令桥, 设置. 项目级服务: 同步清单, 目标设备选择, 工具窗口内容. IDE 进程内的所有项目窗口共享连接 (VSCode 多窗口抢端口的问题不存在); 动作作用于当前项目的当前文件或项目 |
| T5 | 握手兼容 | hello 里 `extensionVersion` 固定报本插件实现的协议所对应的 VSCode 扩展版本 (立项时 `1.1.0`; 已发布的宿主要求该字段 >= 1.0.13), 自身身份放新字段 `client: "jetbrains"`, `clientVersion`, `ide`. 宿主新版本看到 `client` 后按类型校验与显示 (P7.1), 没有 `client` 的视为 VSCode 扩展. 草案见附录 B |
| T6 | 协议规范 | `AutoJs6-VSCode-Extension/protocol.md` 是开发连接协议的唯一规范; 本仓库不另写协议文档, `docs/protocol-conformance.md` 只记录实现到的协议版本, features 与已知差异. 握手新字段由 P7.3 写进 protocol.md |
| T7 | 最低宿主版本 | AutoJs6 6.8.0 (协议 v2). 更低版本握手时提示 "需要 AutoJs6 6.8.0 或更高" 并断开. VSCode 扩展对 6.7.0 的 v1 兼容路径 (无心跳, 无请求 / 响应) 不移植 |
| T8 | 监听时机 | IDE 启动后 (第一个项目打开时) 开始监听 6347 与 HTTP 命令桥 10347, 与 VSCode 扩展在启动完成后激活对应; 两者各有设置开关. 端口被占用只发通知 (带 "打开设置" 动作), 不影响其他功能 |
| T9 | 运行会话 | 运行配置执行 = 向目标设备发 `run` / `run_project`. 协议目前没有 "脚本结束" 的回报, 会话何时结束, Ctrl+F2 能否停止, 取决于 P0.5 的评估 (待决 Q31): 倾向由宿主新增脚本生命周期事件 (P7.4), 对 6.8.0 退化为 "命令发出即结束, 停止用 AutoJs6 动作". 日志统一显示在 `AutoJs6 Log` (D6), 不在 Run 工具窗口另开控制台. 已决 (2026-11-19): Q31 = A, 宿主 `script.lifecycle` 事件 (P7.4) + Run 工具窗口状态标签 (T72, P3.3) |
| T10 | 脚本标识 | `run` / `stop` 的 `id` 用本地文件的绝对路径, 项目用项目目录路径 (与 VSCode 扩展一致, 这样两个编辑器对同一文件的运行可以互相停止) |
| T11 | 远程文件的打开方式 | 两个候选: 本地临时副本 (下载到系统临时目录, 用本地文件系统打开, 保存时回传) 与自定义虚拟文件系统 (`com.intellij.virtualFileSystem` 扩展点, 标为 Internal). P0.4 做 spike 后定 (待决 Q30), 立项倾向前者 (不用内部 API). 已决 (2026-11-19): Q30 = A, 本地副本 + 保存后后台回传 (P5.2) |
| T12 | 同步清单 | 项目同步用的 "上次同步的文件与 md5" 存项目级状态 (工作区文件, 不进版本控制); 算法与 VSCode 扩展一致 (md5 比较, `deletedFiles`, `override`), 放在 `protocol` 模块 |
| T13 | adb 下载 | 地址 `https://dl.google.com/android/repository/platform-tools-latest-<平台>.zip` (平台取 windows, darwin, linux), 解压到 IDE 系统目录下的 `autojs6/platform-tools`; 下载前对话框显示来源与 Android SDK 许可提示; 不自动更新, 设置里可重新下载或删除. 探测顺序: 设置里的路径, PATH, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, IDE 配置的 Android SDK (有 Android 插件时), 常见安装目录, 已下载的副本 |
| T14 | 第三方库 | 二维码用 ZXing core (约 0.5 MB), mDNS 用 JmDNS (约 0.3 MB, 每个 IPv4 接口一个实例, 与扩展 "逐接口浏览" 对应), zip 与 md5 用 JDK. 不用 JCEF |
| T15 | 持久化 | 应用级 `PersistentStateComponent`: 设置, 已信任设备, 连接历史, 上次连接, 二维码尺寸. 配对令牌只在内存里 (10 分钟, 一次性) |
| T16 | 国际化 | `messages/AutoJs6Bundle.properties` (英文) 与 `_zh_CN`; `plugin.xml` 里的动作与配置文案走 bundle 键. 语言设置 `auto` / `en` / `zh-cn`: 非 `auto` 时界面文案按指定语言加载 (动作标题仍跟随 IDE 语言, 与扩展 `autojs6.language` 的语义一致) |
| T17 | HTTP 命令桥 | JDK 自带的 `com.sun.net.httpserver` 监听 `127.0.0.1:10347`, URL 与 `cmd` 取值与 VSCode 扩展一致 (16 个), 给 VSCode 写的外部脚本不用改. `path` 指向的文件按路径直接处理, 不要求在已打开的项目里 |
| T18 | 声明文件挂载 | 只在 JavaScript 可选依赖生效时启用, 只对 AutoJs6 项目生效 (目录里有 AutoJs6 的 `project.json`, 或用户在设置里对该项目开启). 内置压缩包在构建时取当时的 npm 版本, 首次使用时解压到 IDE 系统目录; 更新检查走 npm registry, 由用户触发 |
| T19 | project.json Schema | 依据文档站 `AutoJs6-Documentation/api/projectConfig.md` 编写, 字段说明英文与简体中文各一份 (按界面语言选用). 文档页更新时 Schema 同步更新 |
| T20 | 保存时自动同步 | 默认关. 开启后监听文档保存, 去抖 500 ms: 属于 AutoJs6 项目的文件做增量 "保存项目", 其余脚本文件做 "保存到设备"; 只对已连接的目标设备; 失败只发一次通知 |
| T21 | 日志增强 | 按宿主日志行的级别前缀着色并提供级别过滤; 超链接过滤器把日志里的 文件:行号 映射回本地文件 (依据最近运行的文件表与项目同步根), 映射不到时不加链接 |
| T22 | 键位 | 默认键位只加两段式快捷键 (附录 C). VSCode 键位方案做成捆绑的键位方案 (Windows / Linux 一份, macOS 一份, 父方案是各自的默认方案), 只覆盖附录 C 列出的 7 个键 |
| T23 | 项目模板 | 与 VSCode 扩展 `assets/template` 相同 (main.js, modules, package.json, project.json, tsconfig.json), 复制进本仓库资源并记录来源提交; 之后两边模板改动要同步 |
| T24 | 图标 | 插件图标与工具窗口图标用 AutoJs6 标志 (VSCode 扩展 `assets/icons/autojs6.svg` 为底), 按 JetBrains 规范出 40x40 插件图标 (亮 / 暗) 与单色工具窗口图标 (经典界面 13x13, 新界面 20x20); 动作图标优先用平台自带图标 |
| T25 | 测试 | `protocol`: JUnit 5 + 进程内的假设备端 (服务端模式与客户端模式都能扮演, 可脚本化延迟, 丢心跳, 拒绝握手), 对照 VSCode 扩展 `src/test/*.test.ts` 的用例. `plugin`: 平台测试 (设置, 动作可用性, 运行配置, 路径映射). 真机集成测试用环境变量门控 (`AUTOJS6_TEST_DEVICE=<序列号>`, 经 ADB 转发), 不进 CI. 界面目检属 E4 |
| T26 | CI | GitHub Actions: `build.yml` (ubuntu 与 windows: 构建, 单测, Plugin Verifier 对 242 与最新正式版), `release.yml` (tag 触发: 全矩阵校验, 签名, 发布, GitHub Release), `markdown.yml` (生成文件一致性). GitHub 仓库建好之前只能本地跑 |
| T27 | changelog 与 README | 沿用 VSCode 扩展仓库的做法: `.changelog/lang_*.json` 十种语言 + `.python/generate_markdown.py` 生成 README 十语言与各语言 CHANGELOG; `plugin.xml` 的 change-notes 由英文 changelog 生成. 文案规范按 `COMMON_AGENTS.md` (ASCII 标点) |
| T28 | 许可证 | GPL-3.0, 与 VSCode 扩展一致 (项目模板与同步算法移植自该扩展) |
| T29 | 隐私与网络 | 不做遥测. 网络访问只有: 设备连接, 局域网 mDNS, 用户确认后的下载 (adb, 声明文件更新). 写进 README 与 Marketplace 描述 |
| T30 | 并行开发的文件边界 | `plugin` 模块按功能分包 (`connection`, `run`, `log`, `project`, `remotefs`, `extras`), `plugin.xml` 用 `xi:include` 按功能拆成多个配置文件, bundle 文件按功能前缀分段. 同一时刻最多两个子会话写本仓库, 各自只提交自己的文件与自己的 hunk |
| T31 | 与 3-Probe 的接口 | `protocol` 模块的请求 / 响应通道与 features 协商对调试开放 (3-Probe 的 `dap` feature, `debug.info`, `debug.start` 由其 P9 添加); 设备选择服务与连接事件是 P9 的接入点; P8.6 写一份接入说明 |
| T32 | 发布门 | 1.0.0 在附录 A 的对齐表全部验证后发布; 推送, 建仓, 上架都要维护者逐次指示. 首次上架必须由维护者在 Marketplace 网站手动上传 |
| T33 | 多语言 | 界面文案两种语言同时写全; README 与 changelog 十种语言一次写全并翻译; 宿主条目的 strings 写 11 个 values 目录, changelog 写 10 种语言 (`.claude/rules/all-languages.md`) |
| T34 | 版本对应 | 附录 A 的对齐基线是 VSCode 扩展 1.1.0 (提交 3b5fb29). 扩展之后的新功能 (例如 1.2.0 的调试) 不自动进入本路线图, 由各自的主题安排. 例外: 扩展 1.3.0 的三条伴生包命令由维护者拍板进入 1.0.0 (Q33, 2026-11-18), 即阶段 P9 与附录 A 的 F13 |
| T40 | 编译目标平台 (P0.1) | IntelliJ IDEA Ultimate 2024.2.6 (`platformType = IU`, 242 的最后一个补丁版), 编译与平台测试都用它. 选 IU 而不是 IC: JavaScript 插件 (P6.4 的可选依赖) 只在 IU / WebStorm 里有, 编译那部分时要用到 |
| T41 | Kotlin 版本 (P0.1) | Kotlin Gradle 插件与编译器 2.3.21, 两个模块 `apiVersion = 1.9`, `languageVersion = 2.1`: 2024.2 自带 Kotlin stdlib 1.9.24, 支持多个平台版本时要按最低的 stdlib 编译 (官方文档 "Kotlin Standard Library"), 插件不打包 stdlib. Kotlin 2.4 已不支持 API 1.9 (2026-11-18 实测 2.4.21 报 "API version 1.9 is no longer supported"). 编译时的 "API version 1.9 is deprecated" 警告是预期的; since-build 提高到 243 及以上时再升级 Kotlin |
| T42 | changelog 约定 (P0.3) | 标签用 `AUTOJS6_CHANGELOG_RELEASE_ISSUE_AGENTS.md` 第 8 节的固定译法 (VSCode 扩展部分语言的标签与之不同, 不沿用), 只用 hint / feature / fix / improvement / dependency 五类; 开发中版本的 `released_date` 写当时的日期, 发布时 (P8.6) 改为发布日期; 生成脚本核对最新版本号等于 `gradle.properties` 的 `pluginVersion` |
| T43 | Plugin Verifier 两档 (P0.2) | `-PverifyMatrix=daily` (默认): `current()` (编译目标 IU 2024.2.6) + `latest` (IntelliJ IDEA 统一发行版的最新正式版); `full`: IU 与统一发行版的正式版, since-build 242 起每个大版本取最新 (2026-11-18 为 2024.2.6, 2024.3.7.1, 2025.1.7.2, 2025.2.6.4, 2025.3.6.2, 2026.1.5.1, 2026.2.5, 2026.3 共 8 个, `:plugin:printProductsReleases` 列出, 不下载). CI 的 Verifier 只在 ubuntu 上跑 (每个 IDE 下载 1.5 - 2 GB), 构建与测试在 ubuntu 与 windows 上都跑 |
| T44 | 图标约定 (P0.7) | 插件图标单色 (亮 #272727 / 暗 #D8D8D8, 与 AutoJs6 插件图标的单色风格一致), 经典界面工具窗口 #6E6E6E / #AFB1B3, 新界面与 16x16 图标 #6C707E / #CED0D6; 每个图标都有暗色版, 名称 lowerCamelCase, 只用路径与基础图形; `AutoJs6 Log` 工具窗口用六边形内三条日志线, 与 `AutoJs6` (六边形 + A) 区分; 断言见 `IconConventionsTest` |
| T45 | 伴生包的接法 (P9) | 子进程运行命令行 `autojs6-companion` (>= 1.1.0, npm 包, 用户自备 Node.js 22+) 并加 `--json`, 读 stdout 的 JSON 与退出码; 不在 Kotlin 里重写包校验, 安装计划与部署 (它们已在命令行里与宿主对齐, 重写会出现两套判定). 定位顺序: 设置里的路径 (可执行文件, 或 Node.js 与包目录), 其次 PATH; `--version` 核对. adb 用插件的 adb 设置 (`--adb`, P2.4), 设备用 `-s` 多选. 对接说明见宿主 `docs/companion/ide-integration.md` 第 3, 4 节 |
| T46 | 伴生包口令 (P9) | 加密设置的口令用不回显的输入框 (`JPasswordField`), 只放进子进程的环境变量 `AUTOJS6_COMPANION_PASSWORD`, 不进参数, 运行配置, 日志, 设置与证据; `char[]` 用完在 finally 中清零; 演练不传; 留空跳过加密部分 |
| T47 | 伴生包的进度与取消 (P9) | 按设备的进度 (Q35 = B, 维护者 2026-11-19 选的非推荐项): 部署与制作时按设备显示阶段与百分比, 与 VSCode 扩展 1.3.0 的进度通知一致 (进度 = 已结束的设备数 / 设备总数, 文字为 "已结束 N / M 台" 加最近有变化的设备的 `<serial>: <阶段>`, 阶段取自进度事件: 准备, 安装, 下载 (百分比), 写入 inbox, AutoJs6 应用中, 完成 / 未完成 / 失败 / 已计划; 制作时为解析插件, 写包, 自检). 数据来自命令行 1.2.0 新增的只增的机器可读进度输出 (事件种类见宿主 `docs/companion/ide-integration.md` 第 2.2 节; 选项名与行格式以 companion 主题落地为准, 待命令行 1.2.0 定稿), 解析时忽略未知事件与字段. 命令行低于 1.2.0 时退化为: stderr 的英文进度行原样逐行显示在 `AutoJs6 Log` 的 "伴生包" 标签 (不解析), 进度条为不确定进度. 两种情况下 stderr 都照常写进 "伴生包" 标签. 取消只停止等待, 不结束子进程 (结束子进程会让设备停在部分应用的状态), 子进程结束后结果照常写出; 同一时间只跑一个伴生包任务, 第二个被拒绝并提示. 与 VSCode 扩展 1.3.0 的约定相同 |
| T48 | 平台的插件查询 (P0.2) | 2026.3 (263) 把 `PluginManager` 与 `PluginManagerCore` 的插件查询 (`getPlugin`, `findEnabledPlugin`, `getPluginByClass`, `getLoadedPlugins` 等) 标为内部 API, Plugin Verifier 按 INTERNAL_API_USAGES 判失败 (2026-11-19 实测, 242 上同样的调用不报). 本插件的描述符经自身的类加载器取 (`PluginAwareClassLoader.getPluginDescriptor`, 242 - 263 都公开, 见 `AutoJs6Plugin`; 平台测试里插件类不由插件类加载器加载, 取不到); 判断其他插件是否安装用公开的 `PluginManagerCore.isPluginInstalled` 或 `plugin.xml` 的可选依赖. 测试代码不在 Verifier 检查范围, 可以用内部 API |
| T50 | 服务端模式不校验版本 | 宿主只在客户端模式 (设备连 IDE, `JsonSocketClient.onHello`) 按客户端类型校验最低版本; 服务端模式 (IDE 连设备) 从来不校验, P7 维持原样, 身份字段在服务端模式只用于显示. protocol.md 3.2 已写明 |
| T51 | VSCode 专用文案 | 三条只针对 VSCode 扩展的文案 (`text_vsc_ext_version_not_meet_requirement`, `text_min_version_of_vscode_vsc_ext`, `text_repo_url_of_vscode_vsc_ext`) 保留原样, 另增 JetBrains 对应的三条 (`text_jetbrains_plugin_version_not_meet_requirement`, `text_min_version_of_jetbrains_plugin`, `text_repo_url_of_jetbrains_plugin`); 握手被拒的对话框按客户端类型二选一, 其他类型用 `text_client_protocol_version_not_meet_requirement_format` (只说协议版本) |
| T52 | 资源改名 | 名字带 vscode 且内容改为通用的 5 条字符串改名 (`error_failed_to_unpack_project_from_client`, `text_client_connected_format`, `text_client_disconnected_format`, `text_client_host`, `text_waiting_for_client_approval_format`), 不保留旧名; 不再使用的 `text_extension_version` 删除, 改用 `text_client_version` |
| T53 | 扩展的 hello 不发 `ide` | VSCode 扩展只发 `client: "vscode"` 与 `clientVersion` (= `extensionVersion`), 不发 `ide`; 宿主显示类型名 "VSCode". `ide` 留给能区分具体 IDE 的客户端 (本插件可取 IDE 的产品名与版本, 如 "WebStorm 2026.2", 具体由 P1 定) |
| T54 | 第 14 条文案 | 立项时统计的 "约 12 条" 之外, `description_local_network_permission` (Android 本地网络权限说明, 原文点名 VS Code) 一并改为中性表述; 实际涉及 14 条 (改名 5, 改写 6, VSCode 专用保留并新增 JetBrains 对应条目 3); 另新增 "客户端", "客户端版本", 协议版本不满足要求 3 条 |
| T55 | 身份字段的宽容解析 | 宿主对 `client` / `clientVersion` / `ide` 去除首尾空白, 空串视为缺省, `client` 与 `ide` 截到 64 个字符, `client` 不区分大小写; `clientVersion` 缺省或无法解析时按版本过低拒绝 (只对 `jetbrains`), `protocolVersion` 缺省或无法解析时视为 1. 本插件按附录 B 发送规范值即可 |
| T60 | hello 的 `ide` 取值 (P1.3) | 本插件发 IDE 的产品名与版本, 由 `plugin` 在 P2.1 取 `ApplicationNamesInfo.fullProductName` + 空格 + `ApplicationInfo.fullVersion` (如 "WebStorm 2026.2", "IntelliJ IDEA 2024.2.6"); `protocol` 去除首尾空白, 空串不发, 截到 64 个字符 (与宿主 T55 一致). `name` 取环境变量 `COMPUTERNAME` / `HOSTNAME`, 没有时才查本机名; `platform` 按 Node.js 的取值 (`win32`, `darwin`, `linux`) |
| T61 | `rerun` 直接发 (P1.7) | 最低宿主 6.8.0 原生支持 `rerun` (先停再运行), 本插件直接发 `rerun` 命令; VSCode 扩展为兼容 6.7.0 用 `stop` + 300 ms 后 `run`, 不移植 |
| T62 | 假设备端的位置 (P1.2) | 放在 `protocol` 的 `testFixtures` 源集 (Gradle `java-test-fixtures`, 包 `...devprotocol.testing`: `FakeAutoJs6`, `FakePeer`, `FakeBehavior`, `FakeFileSystem`), `plugin` 的测试可用 `testImplementation(testFixtures(project(":protocol")))` 复用; Kotlin stdlib 与 Gson 在该源集是 `compileOnly`, 由使用方的测试类路径提供 (plugin 测试里是 IDE 自带的), 不会重复进类路径. 假设备端只用产品代码的帧与消息编解码, 由 `FakeAutoJs6Test` 以原始 socket 单独验证 |
| T63 | `protocol` 的线程模型 (P1.4, P1.5) | 不用协程 (T1): 每个连接一个读线程 (解析帧, 驱动状态机) 与一个写线程 (按序发送队列中的帧); `ProtocolRuntime` 提供一个定时线程 (握手, 心跳, 请求超时, 重连延时) 与一组工作线程 (连接, 接受连接, 监听器回调, 完成请求的 future). 请求的 future 一律在工作线程上完成, 后续处理不会占住读线程而拖垮心跳; 每个连接与管理器各自的监听器回调串行且有序, `onDisconnected` 只调用一次且最后调用. `plugin` 在应用级服务里持有一个 `ProtocolRuntime` 与 `DeviceManager`, 随服务释放 (P2.1). 任何入站字节都刷新存活时间 (大帧传输中途不会被心跳误判). 组合多个请求的代码 (如 P1.7 的拉取比较) 不能假定后续处理都在同一线程上运行, 共享的可变状态要并发安全 |
| T64 | 最低宿主的判定 (P1.3, T7) | 设备 hello 的 `app_version_code >= 6640` (已发布 6.8.0 = `VERSION_BUILD` 4988 + `VERSION_CODE_OFFSET` 1652, 与官方索引 `published-host.json` 一致) 且 `protocol_version >= 2`, 否则回带 `errorMessage` 的 hello 并断开, 原因 `RejectKind.VERSION`: 不自动重连, 正在进行的重连过程立即结束并回报一次. `errorMessage` 的文案由 `plugin` 经 `HandshakeTexts` 提供 (按界面语言), `protocol` 自带英文默认值. 6.8.0 的预发布版 (versionCode 更低) 同样被拒 |
| T65 | 配对的边界 (P1.3) | 只对设备连入 (客户端模式) 的连接做配对; `DeviceManager.pairing` 为空时 (测试, 或 "确认未知设备" 关闭) 直接接受. 90 s 无人回答视为拒绝由 `protocol` 保证 (`pairingTimeoutMillis`), 界面 (P2.7) 不必另计时; 询问期间不计握手超时, 不发心跳; 等待期间设备离开不报错 |
| T66 | 主动关闭的方式 (P1.4) | 发 `bye` 或拒绝的 hello 之后半关闭 (先发 FIN), 等对端关闭, 500 ms 后强制关闭, 免得未读数据触发 RST 丢掉最后一帧. 断开原因是类型化的 `DisconnectReason` (`Local`, `PeerBye`, `Rejected`, `HandshakeTimeout`, `HeartbeatTimeout`, `ProtocolDesync`, `SocketError`, `PeerClosed`), `isIntentional` 区分有意关闭与意外断开, `allowsReconnect` 按 protocol.md 5.1 的表 (未知的 `bye` 原因按 `shutdown` 处理) |
| T67 | 同步清单的内容 (P1.7, T12) | `SyncManifest` 记每个文件上次同步时的修改时间与大小 (JSON `{"相对路径": [mtime, size]}`, 由 `plugin` 按项目与设备存为工作区状态), 修改时间或大小变化就重新打包. VSCode 扩展只比较修改时间 (只改内容, 修改时间不变的文件会漏发), 本插件多比较大小; 两者都不按文件内容比较, 只 touch 不改内容的文件会再发一次. T12 所说的 md5 指 zip 的 md5 (`bytes_command` 的 `md5`) 与拉取时 `fs.list` 返回的文件 md5 |
| T68 | 错误短语的映射 (P1.7) | `RemoteErrors.map` 只比较设备错误信息的开头 (忽略大小写, 去除首尾空白): `Not found` (含 `Not found (cannot append)`), `Already exists`, `Is a directory`, `Not a directory`, `Access denied` 各映射为 `RemoteRequestException` 的子类, 其他信息 (如 `Directory not empty`, `File too large`) 是 `RemoteRequestException` 本身; 路径里含这些短语不影响类型. VSCode 扩展在整条信息里按正则查找 (还认 `no such` 与中文短语), 对 6.8.0+ 宿主的错误结果相同 |
| T69 | 项目归档的大小上限 (P1.7) | 一次同步的 zip 必须装进一个 BYTES 帧 (64 MB), 超过时 `ProjectSync.diff` 抛 `ProjectTooLargeException` (带实际大小), 由 `plugin` 在 P4.3 / P4.6 提示 (用 `ignore` 排除大文件, 或用远程文件管理上传); 不拆成多个归档, 协议没有分段的 `bytes_command` |
| T70 | Kotlin 接口默认方法的编译方式 (P0.4 - P0.6) | `plugin` 的 `compilerOptions` 加 `jvmDefault = JvmDefaultMode.NO_COMPATIBILITY`. 不加时, Kotlin 2.3 默认的 `-jvm-default=enable` 会给实现了带默认方法的平台接口的类 (`ToolWindowFactory`, `EditorTabTitleProvider` 等) 生成桥方法, Plugin Verifier 把它们算作 "覆盖并调用" 平台方法: 2024.2 上 `ToolWindowFactory.manage` / `getIcon` / `getAnchor` 是内部 API (6 处, verifyPlugin 按 INTERNAL_API_USAGES 判失败), 2026.3 上改为实验 API, 另有 `isApplicable` / `isDoNotActivateOnStart` 等弃用项. 2026-11-19 spike 实测: 加该选项后两版都只剩真正写在代码里的用法. 必须在 P2.8 / P3.4 (第一个工具窗口) 之前加进构建脚本 (一行) |
| T71 | 设备文件的语言功能 (P0.4) | JavaScript 插件的 `JSDefaultHighlightingSettingProvider` 对不在项目内容里且不是 scratch 的 JS / TS 文件返回 SKIP_HIGHLIGHTING (只剩词法着色与补全, 没有语法错误与检查). 设备文件 (本地副本或虚拟文件) 用自己的 `DefaultHighlightingSettingProvider` (`order="first"`, 只对设备文件返回 FORCE_HIGHLIGHTING) 打开守护进程高亮; 2026-11-19 spike 实测恢复语法错误高亮, Verifier 242 / 263 无报告. 该提供者放在 `autojs6-remotefs.xml`, 不依赖 JavaScript 插件 |
| T72 | 运行会话的停止入口 (P0.5) | 平台的 Stop 动作 (Ctrl+F2, Run 菜单, 主工具栏) 只认 RunContentManager 显示出来的运行内容 (`StopAction` 在全局位置用 `RunContentManager.getAllDescriptors()`, 快捷键算全局位置), 隐藏的运行内容 (`isHiddenContent`, 242 实验 API) 停不了; RunContentManager 也不能把运行内容放进插件自己的工具窗口 (`contentToolWindowId` 回落到执行器窗口). 因此需要 Ctrl+F2 时, 运行会话在 Run 工具窗口显示一个状态标签 (无控制台, 每台目标设备的状态与 "打开日志", 不自动激活 Run 窗口, 运行后激活 AutoJs6 Log); 日志仍只在 AutoJs6 Log (D6). Q31 = A 采用此形态 (P3.3) |
| T80 | `script.list` 与重连 | `script.list` 列出由声明了 `script.lifecycle` 的连接启动且仍在运行的脚本 (`id`, `command`, `executionId`, `name?`, `startedAt?`, `own`), 任何连接都可以请求; 连接关闭后它启动的脚本记录保留到脚本结束, 之后第一个声明了 feature 并请求 `script.list` 的连接接管它们 (其 `ended` 改发给请求方, 结果中 `own` 为 true). 断开期间结束的脚本不补发, 也不再列出. P3.3 可以用它在自动重连后接回会话, 也可以照原型在断开时结束会话 |
| T81 | 没有执行与开始前失败 | 命令没有得到执行时 (脚本无法运行, 项目缺主脚本), 只发一条 `ended`: `executionId: null`, `reason: "error"`, `error` 为原因 (不明时 `Failed to start script`), `durationMs` 0; `script.run` 同时以错误应答. 有执行但在 `onStart` 之前失败 (引擎创建失败, TypeScript 编译出错或编译器插件不可用) 时先发 `started` 再发 `ended (error)`, 两条 `ts` 相同. 每个执行恰好一对 |
| T82 | `stopped` 的范围 | `reason: "stopped"` = 脚本被中断 (IDE 的 `stop` / `rerun` / `stopAll`, 设备上的停止, 脚本自己调用 `exit()`), 或开发连接请求过停止后以其他异常结束; `exit(error)` 与未捕获的错误为 `error`, 运行完毕为 `success`. 宿主本身也把 `exit()` 当作中断 (不提示错误), 不另作区分 |
| T83 | rerun 顺序的实现 | 新执行发 `started` 之前, 先为同一 `id` 下已请求停止 (forceStop 成功, 或 `stopAll` 时已开始) 但还没报告结束的执行发 `ended (stopped)`, 不等旧线程收尾; 旧执行稍后的实际结束不再报告. 不同执行之间的事件只有这一种顺序保证, 客户端按 `executionId` 跟踪 |
| T84 | 字段与文档的细节 | `name` 取设备日志与任务列表显示的脚本名 (`elegantPath`, 如 `$remote/main.js`); `error` 取消息的第一个非空行, 至多 300 个字符, 完整错误仍以 `log` 发送; `script.run` 的结果在声明了 feature 时附带 `executionId`. 宿主在 hello 与 `sys.info` 的 `features` 里声明 `script.lifecycle`. VSCode 扩展不实现也不声明它, 只在 protocol.md 第 12 节写规范并在发行历史 v1.3.0 记一条 (协议文档增补), 扩展代码与版本不变 |
| T85 | 局域网发现的分层 (P2.5) | `protocol` 只放与 JmDNS 无关的部分 (`DiscoveredDevice` 解析 TXT `v` / `p` / `n` / `id`, 线程安全的 `DiscoveryRegistry`), 保持 T1 的依赖约束; JmDNS 3.6.4 由 `plugin` 打包 (排除 slf4j, IDE 自带), 每个可用的本机 IPv4 地址一个实例, 在后台线程创建与关闭. 发现的设备在局域网连接对话框里单独成组 ("局域网内发现的设备"), 代替扩展快速选择列表里的 "发现" 前缀 |
| T86 | 本机地址的筛选与排序 (P2.3, P2.6) | `LocalInterfaces.select`: 去掉回环, 链路本地 (169.254), 未启用的接口与虚拟网卡 (vEthernet, VMware, VirtualBox, Hyper-V, WSL, Docker, VPN 等名称); 默认路由所在的地址排第一, 由向 192.0.2.1:9 "连接" 一个 UDP 套接字取得本机出口地址 (不发包), 不解析 `route print`; 其余按 192.168 < 10 < 172.16-31 排序. 二维码与 "设备连接本机" 对话框共用 |
| T87 | 连接通知的归属 (P2.1, P3.6) | 接入, 断开 (IDE 关闭与被新连接替换时不提示), 被拒 (版本过低带 "AutoJs6 发行版本" 链接), 重连失败 (重试 / 不再恢复), 端口被占用 (打开设置), 手动连接失败 (排查方法) 的通知在 P2 完成, 通知组 `AutoJs6` (气泡) 与 `AutoJs6 Pairing` (粘性气泡, 配对询问); P3.6 只剩没有设备时执行动作的引导与平台测试 |
| T88 | "监听设备连入" 开关 (P2.1, P2.2) | 新增设置 `listenOnStartup` 在设置页显示为本机端口旁的 "监听设备连入": Apply 关闭时立即停止监听, 打开或改端口时在新端口重新监听 (由应用级服务处理, 测试也用应用级服务); 第一个项目打开时按它决定是否监听. 测试与 E3 用临时空闲端口, 不占 6347 (维护者可能开着别的 IDE 或 VSCode) |
| T89 | 恢复与忘记的规则 (P2.3) | 只有插件主动建立的连接 (局域网服务端模式, ADB) 在连接成功后记录 (至多 20 个), 设备连入的连接不记录; `bye(user)` (断开单台, 断开全部, 设备端用户断开) 时忘记, IDE 关闭 (`shutdown`) 与异常断开保留; 重连失败通知里的 "不再恢复" 也会忘记. 局域网地址历史 (至多 50 个, 不记回环地址) 与恢复列表, 已信任设备, 二维码尺寸存在 `autojs6.connections.xml` (应用级, 不漫游); 列表经 `list()` 属性的赋值保存 (BaseState 自己的计数方法是内部 API) |
| T90 | 目标设备下拉框的位置 (P2.9) | 新界面放在 `MainToolbarRight` 组运行微件 (`NewUiRunWidget`) 左侧, 经典界面放在 `ToolbarRunGroup` 首位; 按 D15 在所有项目里显示, 是否只在 AutoJs6 项目里显示见 Q60. 选择记在项目的工作区文件; 选中的设备断开后回到 "全部设备", IDE 关闭与同一设备的新连接替换旧连接时保留; 记住的设备尚未连上时按全部设备处理 |
| T91 | 界面语言的实现 (P2.2, T16) | `AutoJs6Bundle.message` 在语言设置为 English / 简体中文时按该语言读取 (不回落到 IDE 语言), 跟随 IDE 时用平台的 `DynamicBundle`, 设置项写出当前实际语言; 平台从 plugin.xml 读取的文字 (动作与组名, 工具窗口标题, 设置页名, 通知组名) 始终跟随 IDE. 带参数的文字经 `MessageFormat`: 端口与版本号写成 `{n,number,#}` 以免出现千位分隔符, 文案不用撇号与 `&` |
| T92 | P2 的真机检查方式 (E3) | `RealDeviceE3Test` (平台测试, 设置环境变量 `AUTOJS6_E3_SERIAL` 时才运行, `AUTOJS6_E3_REPORT` 写每项 PASS / FAIL) 直接用插件自己的服务; 设备端由经 `RunIntentActivity` 运行的宿主脚本 (`run-as` 写入 files 目录, 宿主须为可调试版本) 开关服务端模式与局域网发现, 让客户端模式经 `adb reverse` 连入, 二维码令牌按扫码后的路径 (`pendingQrToken`) 注入; 结束时还原服务端模式, 发现选项与客户端标记并删除脚本, 不需要在手机上点按. 下载 platform-tools 另用 `AUTOJS6_E3_DOWNLOAD=1`. 后续阶段的 E3 可以在同一测试里加项 |
| T93 | 下载的 adb 与共享 adb 服务 (P2.4) | 下载的 platform-tools 是 Google 的最新版 (2026-11-19 为 r37.0.3), 与本机已有的 adb (r37.0.1) 不同. 用它连接设备会让 adb 服务以新客户端重启, 断开其他会话正在用的转发与连接, 所以 E3 只验证下载, 解压校验, 空环境下的检测与 `adb version` (不连 adb 服务); "用下载的 adb 连接设备" 见 Q61 |
| T100 | 运行与保存动作接受的文件与可见性 (P3.1) | 不按扩展名过滤: 不是目录且不是二进制的文件都可以运行与保存, IDE 不认识类型的文件在扩展名属于宿主引擎 (js, mjs, cjs, jsx, ts, mts, cts, tsx, auto, lua, py) 时也算; 编辑器与项目视图右键菜单的 `AutoJs6` 子菜单在没有这类文件时隐藏, 主工具栏, Tools 菜单与设备菜单里显示但置灰. 文件取上下文的选择 (项目视图可多选), 没有选择的位置 (主工具栏, Tools 菜单, 设备列表与状态栏的设备菜单) 取当前编辑器; 目标取上下文的设备 (设备菜单), 否则取下拉框 (D15). 编辑器里未保存的修改以编辑器文本发送, 不先保存. |
| T101 | `run` / `stop` 的 id 格式 (P3.1, T10) | 绝对路径用系统分隔符, Windows 盘符小写, 与 VSCode 扩展的 `document.fileName` 相同, 两个编辑器可以互相停止对方运行的脚本; 项目运行的 id 是项目目录. `run`, `rerun`, `save` 的载荷相同 (id, name, script, path), `path` 是相对内容根 (没有时相对项目目录) 的 POSIX 路径, 设置 `keepRelativePath` 关闭或文件在项目外时不带. |
| T102 | 动作不建运行会话 (P3.1, P3.3) | 右键菜单, 工具栏与 Tools 菜单的动作直接发 v1 命令, 不进 Run 工具窗口; 运行会话 (Q31 = A) 只属于运行配置 (Shift+F10, 行号槽图标, Run 菜单). 运行与重新运行发出后显示第一台收到的设备的 `AutoJs6 Log` 标签 (不抢焦点), 保存成功后通知 "已把 ... 保存到 N 台设备", 停止不通知; 发送时已不再连接的设备汇总成一条警告 "未发送, 设备已不再连接: ...". |
| T103 | 项目运行的打包 (P3.2, P4.3) | `AutoJs6 Project` 配置在 P4.3 之前发送整个项目的 zip (`run_project` 经 `bytes_command`, id = 项目目录); 打包经 `ProjectPacker` 接口, P4.3 换成增量同步与持久化清单 (T12) 时只替换实现, 运行会话不变. |
| T104 | 行号槽图标与 Node.js 配置的取舍 (P3.2, Q66) | 图标经 `autojs6-javascript.xml` / `autojs6-json.xml` 两个可选依赖注册 (JavaScript 插件, JSON 模块), 放在文件第一个非空白叶子上 (`project.json` 同样); 何时提供见 Q66. 平台按 `ConfigurationFromContext.COMPARATOR` 只保留最优的一组配置, Node.js 的生成器只优先于 `DatabaseScript`, 所以 AutoJs6 配置与 Node.js 配置不能并列: 提供 AutoJs6 配置时它总是排在前面 (在 AutoJs6 项目里替换其他配置). |
| T105 | 日志标签的系统行与关闭 (P3.4) | 接入, 断开与重连在标签里写一行系统行 (任何级别过滤都显示); 断开后按设置标记或移除标签; 用户关闭已断开设备的标签时丢弃它的日志, 关闭已连接设备的标签只是隐藏, 再次 "打开日志" 时恢复. 设备菜单的 "显示日志" 带图标, 设备列表双击设备也打开日志标签. |
| T106 | 级别过滤的作用范围 (P3.5) | 级别过滤是项目级的, 同一项目的所有设备标签共用, 初始值取设置 "默认日志级别", 设置改变时跟随; 不按设备分别记忆, 不持久化 (重新打开项目时回到设置值). |
| T107 | `文件:行号` 的映射 (P3.5, D9) | `AutoJs6LogSources`: 先认存在的本地路径, 再按最近运行或保存的文件 (最长公共路径后缀, 新的优先), AutoJs6 在 `script` 事件里报告的名称 (`$remote/main.js` 等), 最后按根目录 (最近运行或同步的项目目录, 再是项目的内容根) 拼接; 都找不到的保持纯文本. 只认宿主引擎与 TypeScript 的扩展名, 时间与端口不会被当成位置. |
| T108 | 插件调试日志的类别 (P3.4) | 设置 "把连接调试信息写入 idea.log" 打开时把 `#io.github.supermonster003.autojs6` (覆盖协议日志与插件各类) 调到 debug, 关闭时只还原由这个开关调高的级别, 不动 IDE 自己的 Debug Log Settings. |
| T109 | `script.lifecycle` 的声明与解析 (P3.3, P7.4) | 插件在握手里声明 feature `script.lifecycle`; `devprotocol` 的 `ScriptEvents` 解析 `script` 事件 (started, ended, 原因与错误, 用时, 以 protocol.md 第 12 节为准), 未知事件与缺 `id` 的帧忽略, 其他字段宽松解析 (未知原因不报错); 连接的 `supportsScriptLifecycle` 取双方都声明的 feature (`sharedFeatures`). |
| T110 | 只有一台设备时不弹设备对话框 (P3.1, P3.2) | "指定设备运行", "保存到指定设备" 与目标为 "每次询问" 的运行配置, 在只连接了一台设备时直接用它; 两台以上时弹多选对话框, 下拉框当前的目标预先勾选. |
| T111 | Run 工具窗口与日志标签的激活 (P3.3, T72) | 运行配置的会话在 Run 工具窗口有一个标签 (不激活工具窗口), 每台目标设备一行: 设备名, 状态 (正在发送, 正在启动, 运行中, 已结束 (用时), 已发送 (此 AutoJs6 版本不报告脚本何时结束), 失败 / 未能启动 (原因), 已停止, 未发送, 设备已断开) 与 "打开日志" (显示该设备的日志标签并移入焦点); 命令发出后显示第一台收到的设备的 `AutoJs6 Log` 标签 (不抢焦点). |
| T112 | 停止超时与退出码 (P3.3) | 停止 (Ctrl+F2, Run 菜单 Stop, 运行微件) 对还在运行的设备发 v1 `stop` (id 同 `run`), 3 秒内没有 `ended` 的设备按已停止计; 会话在所有设备结束后结束. 退出码: 有设备失败, 未发送或断开时为 1, 否则为 0 (含已停止与 6.8.0 的 "已发送"). Detach 让脚本继续运行并结束会话. |
| T113 | 运行器与重新运行 (P3.3) | `programRunner` `AutoJs6Runner` 以 `order="first"` 注册, 只处理 AutoJs6 配置与 Run 执行器; 平台的 Rerun / restart 先 `destroyProcess` (发 `stop`) 再按配置重新 `run`, 与 T61 的 `rerun` 动作 (宿主自己停止同 id 的脚本再运行) 并存. |
| T114 | 没有设备时的引导 (P3.6, T87) | 动作与运行配置找不到设备时: 在触发动作的组件旁打开连接弹窗 (`AutoJs6.ConnectDevice` 的弹窗), 同时发一条 `AutoJs6` 组的警告通知 "没有 AutoJs6 设备" (带 "连接设备..." 动作); 运行配置指定的设备未连接时通知写明设备名与配置名. 运行配置在这两种情况下不启动会话. |
| T115 | 设备文件区的设备与顺序 (P5.1, P5.7) | 列出已连接与本次 IDE 运行中连接过的设备 (Q32 的 "已记住的设备" 按此理解, 不跨 IDE 重启), 断开后置灰并保留已加载的目录列表, 未列出的目录不发请求而显示 "设备已断开"; 重连后重新加载已加载的目录. 目录缓存是应用级的 (多个项目窗口与项目视图节点共用一份). 排序: 目录在前, 名称用 `java.text.Collator` 的 zh-CN 规则 (中文按拼音, 与 VSCode 扩展的 `localeCompare` 相近), 相同时按码点. 首次出现的设备自动展开到两个根 |
| T116 | 本地副本的位置与对应表 (P5.2) | `<IDE 系统目录>/autojs6/remote-copies/<设备键>/<设备路径>`; 设备键 = 设备 id 中 `[A-Za-z0-9._-]` 以外的字符换成 `_` 后取前 40 个字符, 加 `-` 与 id 的哈希 (十六进制), 既可读又能区分清洗后相同的 id; 路径段里 Windows 不允许的字符换成 `_`, 去掉末尾的点与空格; 两个设备文件落到同一本地路径时 (例如大小写不敏感的文件系统上只差大小写) 后来的加 `~n` 后缀. 对应表 `index.json` 放在同一目录 (设备 id 与名称, 设备路径, 本地路径, 基准 mtime / 大小 / md5, 状态, 最后的错误, 最后使用时间), 先写临时文件再原子替换; 上传中的副本记为 "尚未上传", IDE 重启后该设备一连上就回传 |
| T117 | 设备文件的打开 (P5.2) | 设备文件区双击或回车打开 (单击只选中, 浏览时不下载; 条目里的 "单击或双击" 取双击), 多选时逐个打开; 打开前 `fs.stat`: 设备文件未变 (mtime 与大小都相同), 或副本有尚未上传 / 冲突 / 未保存的修改时直接用副本, 否则重新下载到同一位置 (已打开的编辑器随之重新加载); 设备断开时打开已有的副本. 上限 20 MiB (与 IDE 加载文件内容的默认上限一致), 超过时提示用 "下载" (P5.5). 恢复的编辑器标签打开时再复核一次设备文件 (5 秒内复核过的跳过), 设备上已删除时记为冲突 |
| T118 | 副本的清理时机 (P5.2) | 已同步的副本在最后一个编辑器标签关闭 10 秒后删除 (期间重新打开则保留), 连同变空的上级目录; 关闭项目或退出 IDE 时不删 (恢复的标签还要用, 重新打开时按 T117 复核); 启动时删除 30 天未使用的已同步副本; 尚未上传与冲突的副本一直保留, 直到上传成功或在横幅里选 "丢弃本地副本"; 设备断开不删. 不按容量清理 (单个副本最多 20 MiB, 已同步的随标签关闭即删) |
| T119 | 回传与冲突 (P5.2) | IDE 保存 (不含 IDE 外部的修改) 后在后台逐个回传 (同一时刻一个上传). 上传前 `fs.stat`: mtime 与大小都等于基准则直接写入; 大小不同算冲突; 只有 mtime 不同时比较父目录 `fs.list { hash }` 给出的 md5 (AutoJs6 只算 16 MB 以内) 与基准 md5, 相同则照常上传 (例如设备上只是改了时间). 设备文件已删除是单独的冲突 (横幅: "重新上传" / "丢弃本地副本"). 冲突期间再次保存只写本地, 等用户选 "比较" (差异视图, 右侧本地副本可编辑) / "覆盖设备文件" / "使用设备版本" (先确认, 未保存的修改一并丢弃). 设备未连接或上传失败记为 "尚未上传" (横幅写明原因并可 "重试"), 设备重新连接时自动重试 |
| T120 | 设备文件的新建, 重命名与删除 (P5.3) | 新建文件不覆盖 (`fs.write` 带 `overwrite: false`, 不建上级目录), 名称已用时报 "已存在", 建好后按 P5.2 打开; 新建文件夹先 `fs.stat`, 名称已用 (文件夹或文件) 时同样报 "已存在" (`fs.mkdir` 对已有文件夹也返回成功, 不能用来判断); 名称不能为空, 不能含 `/` 或 `\`, 不能是 `.` 或 `..`, 在输入框里即时提示. 重命名只在原文件夹内改名, 不覆盖已有条目; 已打开的本地副本跟随新路径 (本地文件位置不变, 之后的上传写到新路径, 标签标题随之更新), 旧路径下已列出的目录从缓存移除. 删除先确认 (文件, 文件夹 (连同其中全部内容), 多项三种文案, 写明设备名), 被另一个选中文件夹包含的选中项不再单独请求, 失败逐项收集后汇总提示 (失败数与第一项的原因); 已删除路径下已同步且没有未保存修改的副本随之关闭并删除, 其余副本标为 "设备上已删除" (横幅的重新上传 / 丢弃, T119). 两个根不能重命名或删除 |
| T121 | 传输的取消, 失败与本地名称 (P5.4 - P5.6) | 上传与下载在一个可取消的后台任务里逐个文件进行, 进度按字节, 第二行显示当前路径; 取消在两块之间生效: 等正在传的一块完成后停止, 之前传完的文件保留; 上传在首块之后被取消时提示设备上的该文件可能不完整 (写明路径); 下载的文件先写临时文件再原子替换, 取消不留半个文件. 单个条目失败 (例如同名的是文件而不是文件夹, 权限不足) 记下后继续其余条目, 结束时汇总失败数与第一项的原因 (VSCode 扩展遇到第一个错误即停止). 上传文件夹不跟随符号链接与联接点 (跳过, 结果里给出数量), 空文件夹照建, 本次新建的文件夹之下不再 `fs.stat`; 同名的是文件时该文件夹及其内容都记为失败. 下载到本地时 Windows 不允许的字符换成 `_`, 去掉末尾的点与空格, 同一次下载里只差大小写 (大小写不敏感的文件系统) 或清洗后相同的名称加 `~n`; 被选中文件夹包含的选中项不重复下载 |
| T122 | 设备文件动作的可用性与覆盖规则 (P5.3 - P5.5, P5.8) | 新建文件 / 新建文件夹 / 上传: 选中一个文件夹 (或根) 时在其中, 选中一个文件时在它所在的文件夹; 重命名: 一项且不是根; 删除: 一项或多项, 都不是根且属于同一设备; 在设备上运行: 只含文件且属于同一设备, 运行设备上的文件本身 (不先上传本地副本里未保存的修改), 之后打开该设备的日志标签 (P3.4 的 `AutoJs6LogService.showDeviceLog`, 没有日志标签时用通知说明已启动); 下载: 同一设备的一项或多项; 下载并打开为项目: 一个文件夹; 复制设备路径: 任意项, 多项按行, 设备断开时也可用; 其余动作都要求设备已连接. 上传 (含拖放) 时同名文件直接覆盖, 同名文件夹合并, 不逐个确认 (与 VSCode 扩展一致); 下载到本地时目标里已有同名条目先确认一次 (列出至多 5 个名称) 再覆盖 / 合并; "下载并打开为项目" 在所选父目录下建同名文件夹, 已存在时同样先确认, 全部下载成功才用 `ProjectUtil.openOrImport` 打开 (新窗口或当前窗口按 IDE 的设置), 取消或有失败时提示未打开. 设备文件区里 Delete 与重命名的快捷键只在该树内生效 |
| T123 | 项目视图设备节点的位置, 显示与刷新 (P5.7) | 节点追加在项目根的子节点之后, 用默认排序 (不用实验性的 `NodeSortSettings` / `getSortOrder`), 因此位于项目自身的文件夹之后, "External Libraries" 与 "Scratches and Consoles" 之前; 只在设置开启且有已连接或本次 IDE 运行中连接过的设备时显示 (同 T115). 设置项 "在项目视图中显示 AutoJs6 设备" 放在设置页的高级分组, 默认开, 是插件独有的键 (附录 D). 节点的值是稳定的键 (设备 id + 路径), 刷新后已展开的行保持展开; 排序: 设备按 P5.1 的顺序, 工作目录在外部存储之前, 目录在前, 名称按拼音. 目录缓存或设置变化时合并为一次 EDT 更新, 只重建各窗格的设备节点 (`updateFrom`), 节点需要出现或消失时才整棵刷新 (`updateFromRoot`) |
| T124 | 项目视图的懒加载与失败 (P5.7) | 只在展开文件夹时取它的列表: 缓存里没有且设备已连接时请求设备并先显示 "加载中", 列表到达后由 T123 的刷新更新; 后台线程只读缓存, 不等待设备. 列不出的文件夹显示错误行 (红字, 原因用 `RemoteFsErrors`), 项目视图不再自动重试, 由设备文件区或 "刷新" 动作重新请求 (避免每次重绘都请求一次). 设备断开后已列出的内容保留并置灰, 从未列出的文件夹显示 "设备已断开", 不发请求 |
| T125 | 在项目视图中选中设备文件 (P5.7) | 平台的项目视图 "Select In" 与 "Always Select Opened File" 只处理项目内的文件, 本地副本不在其中, 因此另加 "Select In" 目标 "AutoJs6 设备 (项目视图)" (权重 1.5, 紧跟平台的项目视图目标) 与编辑器切换监听 (仅在项目视图开启 "Always Select Opened File" 时). 选中前先列出副本所在的各级文件夹 (从包含它的最深的根开始, 工作目录优先), 再交给 `ProjectView.select`; `contains` 与 `canRepresent` 通过副本表找到对应的行. 设备行的 `canNavigateToSource` 为假, 单击, 选中与 "Autoscroll to Source" 都不下载文件, 只有双击或 Enter 才按 P5.2 打开 |
| T126 | 项目视图里的设备文件动作与拖放 (P5.8) | 右键菜单在最前面加入设备文件区的同一组动作, 只在选中的全部是设备行 (节点, 设备, 根, 文件夹, 文件) 时显示; 动作从 `SELECTED_ITEMS` 取选中项 (树节点或其值), 可用性同 T122. 项目视图里不绑定 Delete 与重命名的快捷键 (平台的删除与重命名作用于项目文件). 拖放只接受平台的默认移动手势: 从项目视图拖动本地文件或文件夹放到设备文件夹上传到其中, 放到设备文件上传到它所在的文件夹, 规则同 P5.4 (同名文件覆盖, 同名文件夹合并); 按住 Ctrl 的复制手势与从系统文件管理器拖入由平台处理, 不上传; 设备行不能拖到设备行; 被拖动的文件在编辑器里有未保存的修改时先保存 |
| T127 | 设备上 Java 原生的文件错误 (P5.3, E3 发现) | AutoJs6 的 `fs.*` 错误大多以短语开头 (`Not a directory: <路径>`), 但父路径是文件时 `fs.write` 原样转出 Java 的消息 `<路径> (Not a directory)`, 协议层只比开头, 归为普通设备错误. `RemoteFsErrors` 对普通设备错误再看结尾括号里的系统错误: `No such file or directory` / `File exists` / `Is a directory` / `Not a directory` / `Permission denied` / `Read-only file system` 分别给出 T68 的不存在, 已存在, 是文件夹, 不是文件夹, 无权访问提示, 只比结尾 (路径里含这些词不算); 只改提示文字, 异常类型与协议层不变 (协议层原则上只读). 宿主以后改为短语时两种都认; 宿主改为短语开头的修改见 Q80 (= A, 以后有写宿主的卡片时顺带) |
| T128 | 远程文件的平台 API 用法 (P5, 合并后 verifyPlugin) | 合并 P3 后的 verifyPlugin 按 INTERNAL_API_USAGES 判失败: P5.2 判断 "IDE 正在退出" 用了内部的 `Application.isExitInProgress()`. 改为应用级监听 `AppLifecycleListener.appWillBeClosed` 记下退出标志 (242 与 263 都是公开 API), 项目关闭仍由 `ProjectCloseListener` 标记, 两种情况下关掉的标签都保留副本. 同时去掉两处在 242 就有替代的弃用调用: `ReadAction.compute` 改 `Application.runReadAction(Computable)` (同 P3; Kotlin 的 `runReadAction` 在 263 也已弃用), `Disposer.isDisposed` 改为树自己的 disposed 标志. 保留的: `ProjectCloseListener` (242 为实验性, 263 已转正), `FileEditorManager.openFile(VirtualFile, boolean)` (263 弃用全部同步重载, 替代的挂起函数 `openFile(file, FileEditorOpenRequest)` 242 没有), `EditorTabTitleProvider.getEditorTabTooltipText` (替代的 `getEditorTabTooltipHtml` 242 没有); 都只是弃用或实验性, 不判失败, 由 P8 的 `docs/api-usage.md` 登记 |
| T130 | 项目模型 (P4.1) | 文件夹的 `project.json` 是 JSON 对象且顶层至少有 `main` / `packageName` / `versionName` / `versionCode` / `launchConfig` / `useFeatures` / `encryptLevel` 之一时, 它是 AutoJs6 项目; 其他工具的 `project.json` (例如 Nx 的 `{"targets": ...}`) 不算, 跳过后继续向上. 文件属于从所在文件夹向上最近的 AutoJs6 项目; 遇到无法解析的 `project.json` (语法错误, 不是对象) 就停止向上, 报 "project.json 无效" 与原因, 不越过它去找外层项目 (以免把文件发到错的项目); 一路没有时报 "不在 AutoJs6 项目里" (只见到其他工具的 `project.json` 时写明它与上面的键). 名称取 `name`, 为空时用文件夹名; 设备上的文件夹名总是本地文件夹名 (`save_project` 存到 `<工作目录>/<文件夹名>`, 同扩展); 项目 id 同单个脚本 (`ScriptSources.scriptId`, 按本地路径); 忽略规则用 P1.7 的 `ProjectIgnore` (与扩展一致), 遍历时不进入被忽略的目录. 解析结果按文件 URL 与修改戳缓存, 每次动作都重新判定 |
| T131 | 项目动作的目标与 id (P4) | 运行项目, 重新运行项目, 保存项目到设备, 重新完整同步, 从设备拉取变更这五个动作的项目取自上下文: 先是选中的文件或文件夹 (`VIRTUAL_FILE_ARRAY` / `VIRTUAL_FILE`: 项目视图, 编辑器), 其次当前编辑器的文件, 最后 IDE 项目的根目录; 文件的右键菜单只看选中项. 可见性同 T100: 右键菜单里没有 AutoJs6 项目时隐藏, 其他位置 (Tools 菜单, 快捷键) 置灰; `project.json` 无效时动作仍可用, 执行时报出原因. 设备: 上下文的设备 (设备列表右键) 优先, 否则用目标设备 (D15), 没有连接时打开连接弹窗 (P3.6). 六个动作 id: `AutoJs6.NewProject`, `AutoJs6.RunProject`, `AutoJs6.RerunProject`, `AutoJs6.SaveProject`, `AutoJs6.ResyncProject`, `AutoJs6.PullProjectChanges`; 入口: 编辑器与项目视图的 AutoJs6 右键子菜单 (五个), Tools > AutoJs6 (新建与五个), 设备列表与状态栏的设备菜单 (运行项目, 保存项目). P6 的命令桥与快捷键经 `ActionManager` 调用, 用 `CommonDataKeys.VIRTUAL_FILE` 传项目文件夹 (或其中任一文件), 可选用 `AutoJs6DataKeys.DEVICE` 传设备; 新建项目用 `NewProjectAction.TARGET_DIR` 传文件夹 (不弹选择框) |
| T132 | 两份同步清单 (P4.3, T12, T67) | AutoJs6 上的项目有两份: 宿主的项目缓存 (`run_project` 从它运行, `save_project` 把它整个复制到设备文件夹) 与设备文件夹 `<工作目录>/<文件夹名>`. 缓存在宿主进程每次启动时清空, 协议不报告这件事, 所以缓存清单按连接只放内存: 每个连接的第一次项目命令是完整的 (`override`), 同扩展 (扩展的同步状态属于一次连接的设备对象). 设备文件夹重启后仍在, 它的清单按设备 + 项目存工作区文件 (最多 200 条, 按最近保存淘汰): 清单里有而本地已删除的路径进下一次保存的 `deletedFiles`, 换一次连接或重启 IDE 后也算, 所以离线时删除的文件下次保存时设备上也删除. 两份清单在发送成功后才更新, 失败或取消时保持原样 |
| T133 | 运行, 重新运行与保存项目的细节 (P4.3) | 运行, 保存与完整同步前先保存该项目里未保存的编辑器 (其他文件的编辑器不动), 设备收到的就是编辑器里的内容. 在可取消的后台任务里逐台设备打包并发送 (进度第二行是设备名), 打包与发送串行. 重新运行 = 对目标设备 `stopAll`, 1000 ms 后对仍连接的设备运行项目 (同扩展). 多台设备时逐台增量 (各自的清单); 打包失败 (过大, 文件读不出) 不再试其余设备, 只报一次, 过大时附 T69 的做法 (用 `ignore` 排除大文件, 或在 "设备文件" 里单独上传). 运行后打开第一台设备的日志; 保存的通知写明项目, 设备 (多台时写台数), 发送与删除的文件数 |
| T134 | 项目模板的来源 (P4.2, T23) | 模板取自 VSCode 扩展的 `assets/template` (该目录最后的改动 `6ba882b`, 取用时扩展 HEAD `c56b54a`), 6 个文件: `main.js`, `modules/autojs-utils.js`, `package.json`, `project.json`, `tsconfig.json`, `.internal/create-dts-link.mjs`, 放在资源 `/projectTemplate/`. 占位符同扩展: `%PROJECT_NAME_PLACEHOLDER%` 换成项目名 (按 JSON 字符串转义), `%PACKAGE_SUFFIX_PLACEHOLDER%` 换成包名末段 (非字母数字下划线的字符去掉, 为空用 `app`, 数字开头加 `app_`, 小写; 中文名不转拼音, 见 Q82). 项目名默认是文件夹名. 以后两边模板的改动要同步 (见 T23) |
| T135 | 新建项目的入口 (P4.2) | 三处: 动作 "新建 AutoJs6 项目..." (`AutoJs6.NewProject`, 在 Tools > AutoJs6; 弹出文件夹选择, 从选中的文件夹开始, 可在其中新建文件夹); IDE 的新建项目对话框: WebStorm, PyCharm 等列出 `directoryProjectGenerator` 的 IDE 直接用 `AutoJs6ProjectGenerator`, IntelliJ IDEA 经 `newProjectWizard.generator` (`AutoJs6NewProjectWizard`) 用同一个生成器. 对话框里的生成器只往对话框建好的文件夹复制模板, 打开项目由 IDE 完成 (不再调用 `openOrImport`). 完成后 (项目打开之后, 见 T139) 打开 `main.js`, 并发一条通知说明声明文件的两种方式 (设置里的自动挂载, 或 npm 脚本), 附 "打开设置". 平台的新建项目对话框不在平台测试里驱动, 由 E4 目检 |
| T136 | 往非空文件夹新建项目 (P4.2) | 文件夹不存在或为空时直接建; 已有文件时先确认 ("只补缺的文件, 已有的不覆盖"), 确认后只写模板里缺的文件, 已有的保持原样 (包括已有的 `project.json`). 文件夹在当前 IDE 项目里时就地打开 `main.js`, 否则作为新项目打开. 复制失败 (无权限等) 报出路径与原因, 已写的文件保留 |
| T137 | 从设备拉取变更 (P4.5) | 先保存该项目里未保存的编辑器, 再比较 (P1.7 的 `ProjectPull.plan`, 设备文件夹 = `<工作目录>/<本地文件夹名>`, 同 T130). 一次只对一台设备: 上下文的设备 > 唯一的目标设备 > 唯一的连接 > 弹出选择. 设备上没有该项目时提示先 "保存项目到设备"; 没有差异时报 "一致" 与比较的文件数. 对话框列出新增与修改 (默认全选, 有 "全选" 复选框), 选中一项可看差异 (按钮或双击; 先在模态进度里下载设备文件, 用 IDE 的差异查看器, 新增的文件对空白), 只在本地存在的文件只在对话框与通知里说明, 不删除. 拉取在可取消的后台任务里逐个文件进行 (按块传输, 进度第二行是当前路径), 在两个文件之间可取消; 失败或取消时已写的文件保留并刷新, 通知写明已拉取几个. 拉取写入的文件不算 IDE 的保存, 不会触发保存时自动同步 (T138) |
| T138 | 保存时自动同步的细节 (P4.6, D9 (c), T20) | 应用级 `BulkFileListener` 只认 IDE 的保存 (`VFileContentChangeEvent.isFromSave`), 交给内容里有该文件或已打开该文件的 IDE 项目; 设置关闭时监听什么都不做. 去抖 500 ms, 每次保存重新计时, 期间保存的文件合并成一次. 项目里的文件 (未被忽略) 对其项目做增量 "保存项目" (同 P4.3, 多个项目各一次); 项目外的文件只有扩展名属于宿主引擎的脚本 (同 T100 的列表) 才 "保存到设备"; 被忽略的文件, 其他文件, `project.json` 无效的项目里的文件, 设备文件的本地副本 (P5 自己会上传) 都跳过. 只发给已连接的目标设备 (D15), 没有时什么都不做 (不弹连接窗口). 结果用状态栏短提示 (`项目名 -> 设备名` 或 `文件名 / N 个文件 -> 设备名`); 失败时状态栏写原因, 并发一次错误通知, 直到某次同步成功后才会再通知 |
| T139 | 新项目打开后的欢迎 (P4.2, T135) | 对话框新建的项目在新窗口打开之后才打开 `main.js` 并发声明文件的通知. 只用公开 API: `StartupManager.runAfterOpened` 是内部 API (verifyPlugin 报 INTERNAL_API_USAGES), `runWhenProjectIsInitialized` 已弃用. 生成器把动作登记到 `NewProjects`, `postStartupActivity` 的 `NewProjectStartupActivity` 在项目打开后标记并取走; 生成器晚于启动活动时 (已标记, 或 `StartupManager.postStartupActivityPassed()`) 直接取走. 两者谁后到谁执行, 只执行一次, 在 EDT 上执行, 项目关闭时丢弃未执行的动作 |
| T145 | 两段式快捷键的第一段按系统区分 (P6.2, Q88) | Windows (`$default`) 与 Linux (`Default for XWin`, GNOME / KDE 键位继承它) 用 `Ctrl+Alt+6`, macOS (`Mac OS X 10.5+` 与 `Mac OS X`) 用 `Ctrl+Cmd+6`; 第二段三个系统相同 (附录 C). 冲突核对 (IU 2024.2.6 与 2026.3 的内置键位): Windows 的 `Ctrl+Alt+6` 与 macOS 的 `Ctrl+Cmd+6` 没有任何绑定, 也不是别的两段式快捷键的第一段; Linux 的 `Ctrl+Alt+6` 在 `Default for XWin` 中是 `SwitchCoverage` (Show Coverage Data), 按 Q88 = B 由插件接管 (T154; 2026-11-19 曾按 A 先行用 `Ctrl+Alt+Shift+6`). 动作的 `keyboard-shortcut` 写在各自的 `<action>` 中 (`$default` 一条, 另外三个键位各一条 `replace-all`). `ShortcutsTest` 从附录 C 读表, 核对四个键位里的绑定与表一致, 且第一段只属于本插件 (Linux 在接管后) |
| T146 | HTTP 命令桥的行为 (P6.1) | 与扩展相同: 只接受 `GET /exec`, 先回 `200 command: <cmd> --> <path>` 再执行, 其他路径 404, 未知命令回 200 并通知; `path` 可以是普通路径或 `file://` URI, 脚本命令要求文件存在 (不要求属于已打开的项目), 项目命令要求路径在某个项目目录中; `newProject` 的路径是已存在的文件夹时直接在其中新建项目 (经 P4.2 的数据键 `AutoJs6.NewProject.TargetDir`, 不弹选择框), 是文件或不存在时打开文件夹选择框, 与扩展一致. 16 个命令都用 `ActionManager.tryToExecute` 按 id 执行已注册的动作 (place `AutoJs6.HttpBridge`), 上下文由一个只提供 `PROJECT` / `VIRTUAL_FILE` / `VIRTUAL_FILE_ARRAY` 的组件给出, 项目动作只按 id 调用 (P4 的 6 个 id). 目标项目: 文件所在的项目, 否则最近获得焦点的项目, 否则第一个打开的项目. 设置: 开关 (默认开), 监听地址 (默认 `127.0.0.1`), 端口 (默认 `10347`), 改动后立即重启监听; 端口被占用时通知并附 "打开设置" |
| T147 | VSCode 键位方案 (P6.3) | 两份捆绑键位方案: `AutoJs6 (VSCode)` 继承 `$default` (Windows 与 Linux), `AutoJs6 (VSCode, macOS)` 继承 `Mac OS X 10.5+`, 按扩展 `package.json` 的 `key` / `mac` 绑定 7 个 F6 键, 每个动作同时保留两段式快捷键. 被占用的内置动作在方案文件中写成空的 `<action id="..."/>`, 让它们在该方案下不再响应这些键: Windows / Linux 为 Move, ChangeSignature, ChangeTypeSignature, EditPropertyValue, SwitchCoverage; macOS 为 Move, ChangeSignature, ChangeTypeSignature. README "动作与快捷键" 一节列出这些内置快捷键 |
| T148 | 声明文件的挂载方式 (P6.4, D9, D17) | `AdditionalLibraryRootsProvider` 同时实现 JavaScript 插件的标记接口 `JSSyntheticLibraryProvider`, 否则根目录不进 JavaScript 的解析范围 (`JSLibraryMappings` 只收这类提供者), 补全不生效; 两者都在 `autojs6-javascript.xml` 中注册, 没有 JavaScript 插件时不加载. 默认只挂载 AutoJs6 项目 (用 P4.1 的项目模型判断: 内容根是 AutoJs6 项目或位于其中, 或内容根的直接子目录是 AutoJs6 项目); 每个项目可选 自动 / 总是 / 从不 (项目级状态), 设置页另有全局开关; 项目自带 `node_modules/@sm003/autojs6-dts` 时不挂载插件的副本 (项目自己的索引已包含它) |
| T149 | 声明文件的存储与更新 (P6.4, D17, Q89) | 插件内置 npm 包 tarball (版本与 `integrity` 写在 `gradle.properties`, 构建时下载并校验 sha512, `./gradlew updateDeclarations` 改到 npm 上的最新版本); 第一次有项目需要时解压到 IDE 系统目录的 `autojs6/autojs6-dts/<版本>` (只解压 Rhino 用到的部分: `declarations/autojs6`, `declarations/android`, 两个顶层 d.ts 与许可; Node.js 与 Bun 的声明不解压). "检查并下载更新" 只在点击时查询 registry.npmjs.org, 有新版本时先确认再下载, 校验 `integrity` 后解压, 原子切换当前版本并刷新使用插件副本的项目; 每次解压新版本后删除更旧的版本 (内置版本保留), 以及超过 30 分钟的临时目录残留 |
| T150 | 超大的声明文件 (P6.4) | `android` 相关的 d.ts 超过平台默认的 2.5 MB 解析上限, 不加入索引 (平台行为, 不调高上限); 其余 API 的补全不受影响 |
| T151 | project.json Schema (P6.5, D9) | 依据文档站 `api/projectConfig.md` 写 draft-07 Schema, 英文与简体中文各一份 (`$id` 不同, 字段相同, 测试比对); `JsonSchemaProviderFactory` 只对 AutoJs6 项目的 `project.json` 生效 (与运行配置用同一判断), 按插件界面语言选文件, 切换语言后重置 Schema 缓存. 注册在 `autojs6-json.xml`, 2024.2 与 2024.3+ 都加载; 不依赖 JavaScript 插件 |
| T152 | 国际化检查的规则 (P6.7, D8, T16) | `I18nConventionsTest` 覆盖全部包: 两种语言键一致; Kotlin 代码中没有中文; 用户可见文案 (通知, 对话框, 界面组件文字, 动作文字等的赋值与调用参数) 不用字面量; bundle 里没有未使用的键 (按 `message("...")`, `key=` 属性, 动作与工具窗口的约定键, 以 `.` 结尾的前缀判断); 全部 ASCII 标点. 例外只有: 语言自称 ("简体中文"), 单位 (px, ms, dp, KB, MB, GB), 模板变量. P0 遗留的两个未使用键 (`common.plugin.name`, `common.host.required`) 删除 |
| T153 | 测试任务拆分 (P6.4, T3) | `test` 的测试 IDE 加载 IU 的全部捆绑插件 (含 JavaScript); 新任务 `testWithoutJavaScript` 在同一 IDE 中禁用 JavaScript 插件, 只跑 `*WithoutJavaScriptTest`, 模拟 IntelliJ IDEA Community 与 Android Studio; `check` 依赖它. 测试读取沙箱里的插件 jar 时要 `VfsRootAccess.allowRootAccess` |
| T154 | Linux 上接管 "显示覆盖率数据" 的 `Ctrl+Alt+6` (P6.2, Q88 = B) | 插件 XML 只能改本插件动作的快捷键; `Default for XWin` 自己的 `SwitchCoverage` 单键 `Ctrl+Alt+6` 会先于两段式快捷键被执行, 第二键无从等待. 因此应用级服务 `XWinShortcutTakeover` 在第一个项目打开时 (`ExtrasStartupActivity`, EDT) 用公开的 `Keymap.removeShortcut` 去掉这一绑定, 插件卸载时 (`dispose`) 用 `addShortcut` 放回, 都只做一次. 内置键位方案不会保存 (`DefaultKeymapImpl` 的 `SchemeState.NON_PERSISTENT`), 不写入用户设置; GNOME / KDE 与用户复制出的方案继承这一变化, 用户可在 `Keymap` 中给该动作另行绑定. Windows 与 macOS 不受影响. `ShortcutsTest` 断言接管前后与放回后的绑定, 以及接管的幂等 |
| T160 | 伴生包的展示信息 (P9.3, P9.4) | 命令行 1.1.0 的 `inspect --json` 不含包名称, 创建时间与设置分类 / 插件设置的 id; 插件从 `pack.json` 与 `settings/archive.zip!/manifest.json` 只读这些展示用字段 (同扩展的 `readPackFacts`), 只用于汇总与对话框里的列表. 校验只看命令行; 读不出时列表为空, 部署照常按命令行的默认值 |
| T161 | 命令行的两项设置 (P9.1) | "伴生包命令行" 一组: 命令行路径 (可执行文件, npm 生成的 `.cmd`, 包目录或其中的 `dist/cli.js`; 留空查 PATH) 与 Node.js 路径 (只在前者是包目录或脚本时使用, 留空用 PATH 中的 `node`); "检测" 在后台运行 `--version`, 显示找到的位置, 来源 (设置 / PATH) 与版本 |
| T162 | 伴生包的输出位置 (P9.2) | `AutoJs6 Log` 工具窗口的 "伴生包" 标签 (项目级控制台, 关闭标签不丢内容, 下次输出时重新显示): 以 `> autojs6-companion ...` 开头的命令 (不含口令), 命令行 stderr 的原样行, 汇总; 通知带 "显示输出" |
| T163 | 部署设备的默认勾选 (P9.4) | 只有一台就绪设备时默认勾选; 多台时都不勾, 由用户选择, 避免一次误部署到全部设备 |
| T164 | 伴生包任务的名额 (P9.2, P9.6, T47) | 名额在应用级服务 `CompanionCli` 上, 整个 IDE 同一时间只跑一个伴生包任务, 第二个被拒绝并通知; 取消只停止等待, 名额保持到命令行结束, 结果照常写出后才释放 |
| T165 | 索引不可达时的检查 (P9.3) | `inspect --index` 退出码 20 时 stdout 仍是完整报告 (`index.error` 非空, 插件未比对): 照常显示汇总, 加一行 "官方索引不可达" 与错误原文, 通知为警告; 不另跑一次不带 `--index` 的检查 (内容相同) |
| T166 | 设备上 AutoJs6 过旧 (P9.4) | 命令行在步骤 `host` 停下的设备 (AutoJs6 低于 6.8.1, 没有伴生包支持), 汇总里该设备的错误下加一行 "请升级这台设备上的 AutoJs6 后再部署"; 版本判断以命令行为准, 插件不自行读设备上的版本 |
| T167 | 制作时手动输入插件名 (P9.5, Q34 的退化路径) | 命令行低于 1.2.0 时, 插件名在文本框里手动输入 (官方索引里的名称或包名, 可加 `@版本号`, 逗号或空白分隔, 去重后逐个传给 `--plugin`), 可以留空; 列表接口 `CompanionPluginCatalog` 已留好, `CompanionCapabilities.pluginCatalog` 在 1.2.0 之前返回空, 不猜子命令名与输出格式 |
| T168 | 伴生包的单测用假命令行 (P9.1 - P9.6) | 假命令行是测试源码里的 Java 类 `FakeCompanionCli`, 由子 JVM 运行 (Windows 上不依赖 `.cmd` 脚本的引号规则): 按命令回放预置的 stdout, stderr 行与退出码, 可在开始后挂起等待 (模拟长任务与取消), 每次调用记下参数与口令环境变量的 SHA-256 (不记原文) |
| T169 | 制作时覆盖已有文件 (P9.5) | 保存对话框已经询问过替换, 目标文件已存在时加 `--force`; 插件不另做第二次确认 |
| T170 | 口令留空 (P9.4, T46) | 口令框可以留空 (同扩展): 不设环境变量, 命令行跳过加密的设置部分并写进汇总; 取消口令框则取消本次部署 |
| T171 | 子菜单里的短标题 (P9.2) | 三个动作的完整标题是 "伴生包: 检查 / 部署到设备 / 制作" (查找动作, 快捷键设置里用); 在 "伴生包" 子菜单 (右键菜单与 Tools > AutoJs6) 里只显示 "检查", "部署到设备", "制作", 不重复前缀 |
| T172 | 不确认时的重新完整同步 (P4.4, Q81 = B) | `resyncProject(confirm = false)` (测试与内部调用) 直接完整发送, 不比较也不删除; 只有经确认框的 "重新完整同步" 才列出设备上多出的文件 |
| T173 | 多出文件的列出与删除顺序 (P4.4, Q81 = B) | 用 P1.7 的比较 (`ProjectPull.deviceOnlyFiles`, 名称精确比较 (设备区分大小写), 同步的过滤规则排除的文件两边都不列) 在发送前列出每台设备上只在设备文件夹里存在的文件; 勾选列表取消等于取消整个重新同步; 某台设备的完整归档发送成功后才删除它被勾选的文件, 发送失败的设备不删 |
| T174 | 删除的范围 (P4.4, Q81 = B) | 只删被勾选的文件 (`fs.delete`), 删空的文件夹保留 (列表里只有文件, 不替用户决定文件夹的去留); 删除失败按设备计数并警告, 其余照常 |
| T175 | 设备文件列不出时 (P4.4, Q81 = B) | 比较失败 (设备断开, 文件夹不可读等) 只警告 "无法列出设备上多出的文件", 重新完整同步照常进行, 这次不删除任何文件 |
| T176 | 列出后本地新建同名文件 (P4.4, Q81 = B) | 列出之后, 发送之前本地又出现同名文件时, 该文件随归档发送, 不删除 |
| T177 | 口令不进 `GeneralCommandLine` 的环境 (P9.4, T46 补充) | `GeneralCommandLine.createProcess()` 在启动前把命令与环境写进调试日志 (类别 `#com.intellij.execution.configurations.GeneralCommandLine`; 测试框架在用例失败时把调试日志打进测试输出, 用户打开调试日志时写进 idea.log), 所以口令不放进 `environment`, 只在覆写的 `createProcess(ProcessBuilder)` 里加到进程构建器的环境 (242 与 263 都在写日志之后才调用它), 启动后即移除; 回归单测截取该类别的调试日志, 确认有进程启动的记录且其中没有口令 |
| T180 | 发布前全矩阵的组成与结论 (P8.1) | `-PverifyMatrix=full` 取 IntelliJ IDEA (Ultimate 与统一发行版) RELEASE 渠道里 since-build 242 起每个大版本的最新正式版, 2026-11-20 是 8 个 (IU-242.26775.15 至 IU-263.7307.200); 日常的 `verifyPlugin` 仍只跑 242 与最新版, `release.yml` 的校验用 `full`. 8 个版本都是 Compatible, 没有内部 API 与计划移除的 API; 实验性 (`ProjectCloseListener`, 只在 242 / 243 / 251) 与弃用 (243 起 1 处, 251 起 2 处, 262 起 3 处, 263 有 4 处) 在 242 没有替代, 不改代码, 登记在 `docs/api-usage.md`; 262 与 263 在全矩阵里两次都没跑完 (Plugin Verifier 的缓存写满 C 盘, 见 T187), 经维护者同意在 `6689950` 上分段补跑, 都是 Compatible; 报告 `docs/evidence/verify-2026-11-20.md`. 1.1.0 起全矩阵的每个版本各跑两种环境 (`-PverifyOptional=with|without`, `release.yml` 与 `build.yml` 的 `optional` 维度, 3-Probe P9.4, `docs/evidence/verify-2026-11-27.md`) |
| T181 | 设备矩阵的测试方式 (P8.2) | 新测试类 `e2e/DeviceMatrixE3Test` (环境变量 `AUTOJS6_E3_SERIAL` 门控, 同 T92): 四种连接方式 (`SERVER_LAN` 含 mDNS 发现同一台设备, `SERVER_ADB`, `CLIENT_LAN`, `CLIENT_QR` 带一次性令牌并确认未知设备) 各跑四个功能组 (运行与日志, 保存, 项目的保存 / 设备上改动 / 拉取, 设备文件的新建 / 1.5 MiB 上传 / 下载 / 重命名 / 删除), 每种方式最后显式断开并确认不重连; 附加项: 心跳丢失后重连 (经 ADB 连接时 SIGSTOP 宿主, 要求判为心跳超时; 真机另做一次连着局域网时关 Wi-Fi, Android 会重置套接字, 只要求检测到断线并重连), 循环脚本的日志经旋转, 夜间模式与应用语言切换不断, 有第二台设备时的目标设备下拉框. 模拟器上的局域网是模拟器网络: 服务端模式用 `adb emu redir`, 客户端模式用 10.0.2.2, 不测发现 (SKIP); 真机连不到 IDE 地址 (入站防火墙) 时客户端模式改走 `adb reverse` (SKIP 行). 设备上不点按, 设备状态 (服务端模式, 发现, 客户端开关, Wi-Fi, 旋转, 夜间模式, 应用语言) 测后还原 |
| T182 | 6.8.0 一轮的设备 (P8.2) | 没有真机装公开 6.8.0: 维护者选下载 GitHub Release v6.8.0 的 x86_64 包 (36510786 字节) 装进临时 AVD (API 33, 用完即删); 含 P7 的一轮用 XQ-DQ72 装宿主 HEAD 的隔离克隆构建 (维护者选, 非推荐项), 测完装回原包并核对 md5; XQ-AT72 (6641, 早于 P7) 不重装, 作为双设备里的第二台 |
| T183 | `release.yml` 的上传开关与首次上传 (P8.5, T32) | tag `v<版本>` 触发全流程 (版本核对, 文档检查, 全矩阵, build, 签名与签名校验, 上传, GitHub Release 附签名 zip 与 `SHA256SUMS`, 说明取自英文 changelog); 仓库变量 `MARKETPLACE_PUBLISH` 为 `false` 时跳过上传 (首次手动上传过的 1.0.0 打 tag 时用, 因为 Marketplace 不接受重复版本); 手动运行只做检查与签名并把签名 zip 存为产物, 供首次手动上传; 签名与令牌只从环境变量读, 本地 `build` 不受影响 |
| T184 | README 的差异清单 (P8.3) | 差异一节在已有的协议, 设备目录, 快捷键, adb, 宿主显示, 伴生包六条之后加两条: "1.0.0 不含调试 (断点)" 与 "VSCode 扩展没有的功能" (运行配置与目标设备下拉框, 日志过滤与 `文件:行号`, 保存时自动同步, 项目视图设备节点与拖放上传, 声明文件, `project.json` 校验); 十种语言. 1.1.0 起 "1.0.0 不含调试" 一条改为调试的限制 (3-Probe P9.4) |
| T185 | 文档站的 JetBrains 插件说明 (P8.4) | 文档站 `af535c7f` (只本地): `companionPack` 新增 "在 JetBrains IDE 中使用" 一节 (三条命令, 前提, 退化路径的限制), `overview` 的 "使用 PC 开发" 与 `projectConfig` 的运行要求提及本插件, `progress` 与 changelog 十种语言各一条 (注明插件 1.0.0 尚未发布). 没有运行 HTML 生成 (`generator/auto-generate.py`): 文档站工作区有其他会话未提交的改动, 生成会一并带进 HTML, 留给文档站下一次统一重新生成的提交 |
| T186 | changelog 1.0.0 的日期 (P8.6) | `released_date` 先写定稿日 2026/11/20; 实际发布日不同时, 维护者发布前改十种语言的日期并运行 `generate_markdown.py` (`docs/releasing.md` 第 5 节第 0 步), `release.yml` 的 Release 说明与 `plugin.xml` 的 change notes 都取自它 |
| T187 | Plugin Verifier 的缓存位置与全矩阵分组 (P8.1, P8.5) | Plugin Verifier 默认把缓存放在用户目录 `~/.pluginVerifier`, 全矩阵 (8 个版本并行) 时涨到约 15 GB, 2026-11-20 两次把 C 盘 (工作机与本机) 写到告急而中止. `verifyPlugin` 经系统属性 `plugin.verifier.home.dir` (verifier-cli 1.411 的 `PluginVerifierMain` 核实) 把缓存放在 `plugin/build/pluginVerifier` (随 `clean` 删除), `-PpluginVerifierHome=<目录>` 可改; 全矩阵可用 `-PverifySince` / `-PverifyUntil` 收窄到一段大版本 (`printProductsReleases` 同样). 每个 IDE 在 GitHub runner 上占 5 - 6 GB, 所以 `release.yml` 与 `build.yml` 的 full 档分 4 组矩阵作业 (242 - 243, 251 - 252, 253 - 261, 262 起), 最后一组到三个版本时再拆. 1.1.0 起每组再分两种环境 (`-PverifyOptional=with|without`); 本地分段时 `without` 用另一个缓存目录 (`<目录>-without`, 否则离线模式会用到缓存里的 LSP4IJ), 每段两种环境各跑一次, 每次之后检查磁盘 (3-Probe P9.4) |
| T188 | 设备测试发送的客户端版本 (P8.2) | 平台测试里插件类在测试类路径上, `AutoJs6Plugin.version` 是 `unknown` (`PluginLoadingTest` 记录的已知情况); 含 P7.1 的宿主 (6642) 在客户端模式按客户端类型校验最低版本, 拒绝 `unknown` (收到 hello 后立即断开). `AutoJs6DeviceService.testClientVersion` (`@TestOnly`) 让设备矩阵测试发送构建的插件版本; 真实 IDE 里版本取自插件描述符, 不受影响 |
| T189 | E4 清单的 UI 自动化 (P8.1 - P8.5 的 E4 部分) | 源集 `plugin/src/uiTest` (IDE Starter + Driver 263.7307.200, JUnit 5, 测试 JVM 用 JBR 25) 驱动从解压目录启动的真实 IDE (每次一套独立的 config / system / plugins, 装 `buildPlugin` 的 zip, 不用 `runIde`), 加测试专用的探针插件 `plugin/src/uiProbe` (在 IDE 里读写 Swing 组件, 画窗口图, 记录通知; 不用 robot, 不动鼠标键盘, 不截屏). 任务 `:plugin:uiTest` 不在 `check` / `build` 里, 只在本机跑 (`BUILD_GATE_LOCAL=1`: 开窗口, 用本机 adb 与设备). 设备上的模式经辅助脚本切换并还原, 手机上的确认对话框不自动化. 用法与坑见 `docs/e4-automation.md`, 结果见 `docs/evidence/e4-2026-11-22.md` |
| T190 | 行号槽运行图标的悬停提示 (E4 4.7) | 平台默认的 "Run Test" (`withExecutorActions` 自带) 改为插件已有的 "Run on AutoJs6" / "Run AutoJs6 Project" (`RunProducers`, 不新增文案键) |
| T191 | 设备接入 / 断开后主工具栏立即刷新 (E4 3.8) | 目标设备下拉框与运行按钮原来要等下一次鼠标移动才更新; `AutoJs6DeviceService.fireChanged` 末尾 `ActivityTracker.getInstance().inc()` |
| T192 | 只剩一台已信任设备时删不掉 (E4 3.3) | `TrustedDevicesDialog` 的表格模型拿到 `sortedByDescending` 返回的只读单元素列表, Remove 抛 UnsupportedOperationException; 改为 `ArrayList(store.trustedDevices())` |
| T193 | 下拉框选中后弹窗不关 (E4 3.8, 4.13) | 2026.3 的 `keepPopupsForToggles` 默认开, ToggleAction 默认 `KeepPopupOnPerform.IfPreferred`; 目标设备下拉框与日志级别过滤的 ToggleAction 设 `KeepPopupOnPerform.Never` (242 已有该 API) |
| T194 | 设备名里的下划线被当成助记符 (E4 3.8) | "google sdk_gphone64_x86_64" 显示成 "sdkgphone64"; 目标下拉框的设备项与按钮文字用 `setText(text, false)` |
| T195 | 设置页 Detect 找不到命令行时的安装提示 (E4 8.1) | 设置页只写了问题, 通知里才有安装提示; 改为两行 (问题 + 安装提示) |
| T196 | HTTP 命令桥执行动作的上下文组件 (E4 7.6) | `ActionInvoker` 用没挂到窗口上的组件作上下文, 2026.3 的 `tryToExecute` 拒绝 ("target component is not showing"), 桥接的 run / stopAll 都不执行; 执行期间把这个零尺寸组件放进项目窗口的 layeredPane, 结束后移除 |
| T197 | 伴生包任务被取消时的日志 (E4 8.0) | 关闭项目时取消进度, 原来把 ProcessCanceledException 记成 WARN "companion pack task failed" (平台报 "Control-flow exceptions should never be logged"); 取消类异常结束会话 (CANCELLED) 后重新抛出 |
| T198 | IDE 退出时的 WARN (E4 2.x 的 idea.log 检查) | 退出时 `AutoJs6DeviceService.fireChanged` 在已释放的 Application 上取 messageBus (AlreadyDisposedException); 先看 isDisposed, 协议日志适配器把 ControlFlowException / CancellationException 记为 debug |
| T199 | 重新同步通知的两句之间缺句号 (E4 5.7) | "... 3 file(s) sent 1 file(s) only on the device deleted." (中文同样); `AutoJs6ProjectService` 用 ". " 连接 |
| T200 | 制作对话框的折叠 "选项" (E4 8.7) | P9.5 与清单写的是 "选项默认折叠", 实现是平铺的长对话框; 插件名一行在上, 其余放进折叠的 "Options" 组 (与部署对话框同一文案键) |
| T201 | 上传 / 下载取消后没有通知 (E4 6.17) | 指示器被取消时平台调用 onCancel 而不是 onSuccess, `RemoteFsTasks.run` 只在 onSuccess 里报告传输返回的 "已取消, 已传的 N 个保留" 结果; onCancel 同样报告 (work 已正常返回时) |
| T202 | 副本在项目视图里选不中 (E4 6.25) | 平台的 `ProjectView.select` / `selectCB` 按文件选择时到不了项目内容之外的文件 (副本在 IDE 的系统目录), Alt+F1 的 "AutoJs6 Devices (Project View)" 与 "Always Select Opened File" 都选不中; `DeviceProjectView.select` 改用 `TreeUtil.promiseSelect` 加自己的 TreeVisitor, 从设备节点逐级 (contains / canRepresent) 展开到副本的行 |
| T203 | 部署对话框的 "演练" 按钮无效 (E4 8.6) | DialogWrapper 给非 DialogWrapperAction 的按钮点击时先置 `myPerformAction`, 演练动作里再调用 `okAction.actionPerformed` 时 OK 动作看到 "正在执行" 直接返回 (2024.2 与 2026.3 相同); 演练动作自己做校验 (doValidateAll / updateErrorInfo / startTrackingValidation) 再 doOKAction |
| T204 | 部署汇总写出设置与文件的结果 (E4 8.5 手测, F15) | 命令行 `deploy --json` 的每台设备结果里有 `result.settings` (状态, 导入的分类与插件, 留下的加密部分, 锁定项, 包里没有的分类, 口令 none / used / unused, 能否撤销) 与 `result.files` (每个文件的结果, 旧文件是否进回收站), 原先的汇总不解析这两项, 留空口令或口令没用上时看不出留下了什么. `CompanionReports` 解析, `CompanionMessages` 在授权一行之后加 "设置" 与 "文件" 两行 (与 VSCode 扩展输出命令行库的完整汇总一致), bundle 中英各 12 键. 部署到导出它的同一台设备时设备用自己的密钥打开加密部分, 给了口令 (对错都行) 也是 unused, 文案写明这一点 |
| T205 | XWin 快捷键接管在 IDE 退出时不还原 (E4 7.5, F16) | IDE 退出时 Application 先于它的服务销毁, `XWinShortcutTakeover.dispose` 还原 Ctrl+Alt+6 会在已销毁的消息总线上发键位事件, idea.log 记 SEVERE "CE must not be thrown from a dispose() implementation" (Linux 用户每次退出都有). Application 已销毁时只清状态不还原 (内置键位方案不保存); 动态卸载插件 (Application 仍在) 照旧还原 |
| T206 | 删除单个设备文件时的进度报告 (E4 手测, F17) | 只删一项时指示器保持不确定, `RemoteFileOps.delete` 仍设置 fraction, 平台在 idea.log 记 "indeterminate ... setFraction" (INFO, 带插件堆栈); 只有多项时才设置 fraction. E4 自动化的 idea.log 检查也改为捕获平台 INFO 条目里带插件堆栈的 (此前只看 WARN / ERROR 与插件类别) |
| T207 | 新界面工具窗口按钮的图标 (E4 手测, F18) | `AutoJs6IconMappings.json` 外层多包了 `"icons"`: 平台的 IconMapLoader (2024.2 与 2026.3 相同) 把每一层键拼成新界面图标的资源路径, 映射目标成了不存在的 `icons/expui/autojs6/...`, 侧边栏 `AutoJs6` 与 `AutoJs6 Log` 两个按钮只画平台的 1 x 1 空图 (一个黑点), 首拍的 Marketplace 截图里也是. 去掉外层 `icons` (与平台的 `PlatformIconMappings.json` 同形); `IconConventionsTest` 按平台规则拼路径并要求顶层只有 `expui`; 新增界面测试 `IconsUiTest` (不需要设备) 数侧边栏按钮图标画出的像素 |
| T208 | E4 7.5 在 Windows 上自动化 | 平台属性 `keymap.current.os.only` (DefaultKeymap 读取, 非 headless 时默认 true) 设为 false 时 Windows 上的 IDE 也加载 XWin / GNOME / KDE 方案; `E4Ide.context(allKeymaps = true)`, `ExtrasUiTest` 打开它核对三套 Linux 方案的两段式快捷键与键盘分发, 并新增 "不装插件时 Show Coverage Data 恢复 Ctrl+Alt+6" (等同停用插件后恢复). 7.5 不再需要 Linux 桌面 |
| T209 | 日志控制台只用插件自己的过滤器 (Q97 = B) | `DeviceLogPanel` 建控制台时 `TextConsoleBuilderImpl.setUsePredefinedMessageFilter(false)` (2024.2 起就有), 不再套用平台与其他插件登记的预置过滤器 (ConsoleFilterProvider: Java 的 "路径:行号", Spring, Gradle 等), 它们把 `/D: Screen: 1800` 一类的日志行画成点了不打开任何文件的链接; 留 `AutoJs6LogFilter` (设备路径映射到本地文件) 并加平台的 `UrlFilter` (网址链接, 预置时它也在其中). Run 工具窗口与伴生包输出的控制台不变. 单测 `LogServiceTest.testLogConsoleLinksMappedPathsAndWebAddresses`; 预置过滤器在控制台显示后才加载, 所以由 E4 冒烟 (`SmokeUiTest` 的 Q97 一步) 在真实 IDE 里核对 |
| T210 | 1.0.0 先发布后的条目归属 (Q98) | 1.0.0 = 伴生包的命令行 1.1.0 路径 (手动输入插件名, stderr 逐行输出加不确定进度, 取消只停止等待), 已在 `56452b5` 完成并经 E3 / E4 验证. 依赖命令行 1.2.0 的部分移到新阶段 P10 (后续版本, 暂记 1.1.0): P10.1 制作的插件列表 (原 P9.5, Q34 = A), P10.2 按设备进度条 (原 P9.6, Q35 = B), P10.3 真机矩阵的两格 (原 P8.2), P10.4 F13 行, README / changelog / 文档站的伴生包说明与发布. 条目的历史记录不删, 只改归属: P9.5 / P9.6 的条目文字改写为 1.0.0 的范围后勾选, 原文中的列表与进度部分写进 P10.1 / P10.2. 代码里的接口不变 (`CompanionCapabilities` 对任何版本都返回空), 注释改指 P10.1 / P10.2 (`d17dd85`) |
| T211 | 1.0.0 的用户可见文案 (P8.4) | 1.0.0 在命令行升到 1.2.0 之后不会多出插件列表与按设备进度 (`CompanionCapabilities` 恒为空), 所以不再写 "需要 `autojs6-companion` 1.2.0": 制作对话框插件一栏的说明 (中英, `d17dd85`) 只写现在能做的; README 十种语言的制作与进度两段去掉该括注, 差异一节写明这两项计划在以后的版本 (`3a3d009`); 文档站 `companionPack` 的限制一条与 changelog v6.8.0 的对应条目 (十种语言, 含 `api/changelog.md`) 改写, progress 加 2026-11-23 的修订条目 (文档站 `9fd3290a`, 只本地; HTML 按 T185 的做法不重新生成). `plugin.xml` 的描述, 1.0.0 的 changelog 与界面其余文案没有这类说法, 不改; E4 的修复 (T190 - T209) 与 README / 文档站的描述没有矛盾 |
| T212 | 对最终包的 Plugin Verifier 全矩阵复核 (P8.1, P8.5) | E4 修复, Q97 = B 与 T211 之后的最终包 (`d17dd85`, zip 4800822 字节) 在本机按大版本分 8 段校验 (缓存在 `plugin/build/pluginVerifier`, 最多 3.5 GB, 跑完删除; C 盘一直 23 GB): 242 至 263 全部 Compatible, 报出的实验性 / 弃用用法与 2026-11-20 完全相同, `docs/api-usage.md` 的清单不变 (只更新报告的引用); 同一份代码的本机 `build` (plugin 265 项, 3 项跳过) 与 `buildPlugin` 通过; 受影响的界面自动化在本机 IDEA 2026.3 上重跑: `SmokeUiTest` 12 PASS, `CompanionUiTest` 12 PASS (含制作对话框 8.7) 与 1 项预期的失败 (8.8 要装公开 6.8.0 的第二台设备, 当天没有接上, 该项代码未改, E4 已通过). 报告 `docs/evidence/verify-2026-11-23.md`. 1.1.0 的候选包按同样的分段, 每段两种环境 (`-PverifyOptional=with|without`) 复核 (3-Probe P9.4 `verify-2026-11-27.md`, P10.4 补跑) |
| T213 | Marketplace 截图入库 (P8.4, Q99 先行) | 维护者在 E4 选定的暗色 9 张 (`ScreenshotsUiTest`, 1500 x 950, 英文界面, 设备序列号与二维码文本已遮盖) 复制到 `docs/marketplace/` (共约 1.4 MB), 文件名按上传顺序编号 `01-connect.png` - `09-deploy.png`, 每张的说明文字在 `docs/releasing.md` 第 5.1 节; 原件仍在看板笔记 `e4-screenshots/dark` |
| T214 | `docs/releasing.md` 的 1.0.0 步骤 (P8.5, P8.6) | 与 E4 清单第 11 节对齐, 第 5 节分为发布前准备, 演练与首次上传, 审核通过后打 tag 三段, 每步写明由谁做; `released_date` 改为首次上传 Marketplace 的那天并重新生成 (change notes 带日期并打进 zip, 上传后不再改, 否则 tag 构建的 zip 与上传的不一致); 新增 "Marketplace 表单" 一节 (许可证, 标签, 截图顺序与说明, 链接), 可直接照填; 分工, 命令与退回办法另见交接清单 `notes/jetbrains/jb-release-prep-handoff.md` |
| T215 | 1.0.0 的发布记录 (P8.6) | 2026-11-26 发布: Marketplace 插件 id 36490 (xmlId 即插件 id), 插件页 `https://plugins.jetbrains.com/plugin/36490-autojs6-official`, 上传当天审核通过并公开; 签名构建可复现: tag `v1.0.0` 构建的签名 zip 与之前手动运行 Release (45778461581) 下载并上传的逐字节相同 (4803187 字节, SHA256 `333e0560...3df5`), 以后同一提交的手动运行与 tag 运行可以互相替代核对; Marketplace 上的文件略大 (4808541 字节), 是它在上传后另加了自己的签名; README 加 Marketplace 版本徽章, 安装说明给 JetBrains Marketplace 与 GitHub Releases 加链接 (十种语言) |
| T216 | 伴生包的安全取消 (P10.5, Q101) | 命令行 >= 1.2.0 (`CompanionCapabilities.progressFormat` 非空) 时部署与制作都带 `--events` 并保持子进程的标准输入打开. 第一次点进度的取消: 往标准输入写一行 `cancel` (只写一次, 进程已结束时写失败不算), "伴生包" 标签写一行说明 (部署: 等当前步骤完成后停止, 进行中的安装做完, AutoJs6 已开始的任务等它结束, 没开始的步骤不再做; 制作: 进行中的下载停止, 伴生包不写出, 已开始写入时除外), 进度文字改为 "正在停止部署 (等当前步骤完成)" (`4e1197e` 起不再带包名, 进度标题里已有) / "正在停止制作 <名称>"; 不停止等待, 继续读到末行 result / error 与进程结束才收尾, 同一时刻只一个伴生包操作的名额也到那时才释放 (期间再发起显示 "忙"). 结果: 部署按 result 的 report 呈现, 被拦下的设备 (`cancelled`) 与没做的步骤 (`undone` 里 `: CANCELLED` 的项: AutoJs6, 插件, 权限, 应用设置) 逐台列出, 汇总带已取消台数并提示再次部署即可补齐; 通知级别: 有失败 (30) 为错误, 有取消 (32) 为警告; 取消到达时剩下的步骤都已开始 (0 / 31) 写明没有遗漏, 按结果照常通知. 制作被取消 (末行 error 32) 写明没有写出伴生包, 信息通知, 不做自动检查; 取消到达时已开始写入 (result 0) 写明伴生包已写出, 不做自动检查 (用户要的是停下), 通知照常. 口令仍只经环境变量 `AUTOJS6_COMPANION_PASSWORD` (带 `--events` 时命令行也只认它), 标准输入只写 `cancel`. 保持 1.0.0 的 "只停止等待" (P9.6, 命令行在后台跑完): 命令行低于 1.2.0, 检查 (`inspect` 不接受取消), 项目正在关闭 (包括已写出 `cancel` 之后: 命令行仍会安全停下, 只是结果不再显示在该项目里). 所以关闭项目与取消几乎同时发生时, 哪一种都不会让设备停在半途 |
| T217 | 再次取消与 IDE 退出 (P10.5, Q101) | 参考命令行 (第二次 Ctrl+C 强行结束, 退出码 130) 与 VSCode 扩展 (取消后进度通知换成不可取消的, 等当前步骤完成), 选 VSCode 的做法: IDE 里不提供强行结束. 平台的进度取消一次后显示为正在停止, 取消按钮不再可点, 所以没有 "第二次取消"; 等待期间进度文字一直是 "正在停止 ...". 理由: 强行结束会让设备停在半途 (正是安全取消要避免的), 也拿不到 result 行; 命令行自己有任务超时 (`taskTimeoutMs`), 不会无限等. 130 只用于退出码的说明 (`CompanionExit.INTERRUPTED`, 命令行被外部中断时). IDE 退出时仍在等: 平台先问是否结束后台任务; 插件不额外结束子进程 (标准输入关闭不算取消) |
| T218 | 制作的插件列表与进度的呈现 (P10.1, P10.2) | 列表: 命令行 >= 1.2.0 时在后台运行 `plugins --json` (不带 `--refresh`, 命令行自己缓存一小时), 解析时忽略未知字段, 只有预发布版的插件命令行本来就不列; 对话框按标题排序 (不区分大小写), 有筛选框 (标题, 短名, 包名, 说明), 已选计数 (可以不选), 选中项下方显示说明, 包名, ABI 与所需 AutoJs6 版本; 选中项按列表顺序各经 `--plugin` 传入, 另有 "其他插件" 输入框给不在列表里的插件或 `名称@versionCode` (与勾选项重复时提示, 含退役的旧短名). 取列表失败 (退出码 20, 输出不是 JSON 等) 时 "伴生包" 标签写明原因, 本次退回手动输入, 说明文字换成失败的那一种; 低于 1.2.0 时手动输入, 说明里提示 `npm install -g autojs6-companion@latest` 可得到列表 (T211 只约束 1.0.0 时的说明). 进度: `--events` 的事件行不写进 "伴生包" 标签 (标签仍只写命令行, 汇总与 stderr, 与 1.0.0 一致), 末行 result 的 report 与 `--json` 同形, 交给原有的解析; 部署是确定进度 (先设 `isIndeterminate = false` 再设 fraction, T206), 制作是不确定进度加阶段文字 (下载百分比, 解析, 写包条目数, 自检); 未知事件与格式错误的行只计数, 不报错 |

## 3. 目标与范围

目标:

- JetBrains IDE 用户不用切到 VSCode 就能完成 AutoJs6 的日常开发: 连接, 运行, 看日志, 保存, 同步项目, 管理设备文件, 检查, 部署与制作伴生包.
- 对齐基线: VSCode 扩展 1.1.0 的全部非调试功能 + 1.3.0 的伴生包命令 ("检查", "部署到设备", "制作", Q33). 伴生包的部署需要设备上的 AutoJs6 6.8.1+ (与扩展 1.3.0 一致); 本插件其余功能仍只依赖已公开的 6.8.0.
- 行为与 VSCode 扩展一致 (同一套协议, 同样的端口, 同样的项目模板与同步语义), 两个编辑器可以混用.
- 贴合 JetBrains 的习惯: 运行配置, 工具窗口, 设置页, 键位方案.

非目标:

- 断点调试 (3-Probe 的 P9, 插件 1.1.0; 2026-11-27 已完成 1.1.0 候选, `f032696`, 见 3-Probe ROADMAP P9.4).
- 语言支持 (语法, 补全引擎, 检查): 由 IDE 自带的 JavaScript 支持承担, 本插件只挂声明文件 (D9).
- 设备投屏, 布局检查器, 打包应用: 不在本路线图.
- 对 AutoJs6 6.8.0 以下版本的兼容 (T7).

现状 (调研结论, 细节见 `notes/jetbrains/research-01` 与 `research-02`):

- VSCode 扩展 1.1.0: `src/*.ts` 约 5000 行, 38 条命令, 22 个配置项, 两个视图; 协议 v2 (握手, 心跳, bye, 重连, 请求 / 响应, 分块, 配对, mDNS, 二维码).
- 宿主只认 VSCode: 客户端模式握手要求 `extensionVersion >= 1.0.13` (`version.properties` 的 `VSCODE_EXT_REQUIRED_VERSION`), 约 12 条界面文案写死 VSCode.
- JetBrains 平台: 自定义虚拟文件系统的扩展点标为 Internal; 项目视图只接受本地目录; F6 系列是内置重构快捷键; IDEA 2026.1 起免费层带 JS / TS 核心支持, Android Studio 没有 JavaScript 插件.
- 本仓库已有骨架 (P0.1 - P0.3, P0.7, 2026-11-19), 尚无功能代码.

## 4. 身份表

| 项 | 值 |
|---|---|
| 仓库目录 | `D:/idea-projects/AutoJs6-JetBrains-Plugin` |
| GitHub 仓库 | `SuperMonster003/AutoJs6-JetBrains-Plugin` (2026-11-26 建仓并公开) |
| Marketplace 名称 / 厂商 | `AutoJs6 Official` / `SuperMonster003` (Q100); 插件页 https://plugins.jetbrains.com/plugin/36490-autojs6-official (id 36490) |
| 插件 id | `io.github.supermonster003.autojs6.jetbrains` |
| Gradle 根项目名 / 模块 | `autojs6-jetbrains-plugin` / `protocol`, `plugin` |
| 包名 | `io.github.supermonster003.autojs6.devprotocol` (protocol), `io.github.supermonster003.autojs6.jetbrains` (plugin) |
| 版本 | `1.0.0` |
| since-build / JVM | 242 (2024.2) / 21 |
| 发布产物 | `autojs6-jetbrains-plugin-<版本>.zip` (签名) |
| 工具窗口 | `AutoJs6` (侧边), `AutoJs6 Log` (底部) |
| 设置入口 | Settings > Tools > AutoJs6 |
| 运行配置类型 | `AutoJs6 Script`, `AutoJs6 Project` |
| 端口 | 监听 6347, HTTP 命令桥 10347, 设备默认端口 7347 (D16) |
| 握手 | `extensionVersion: "1.1.0"`, `client: "jetbrains"`, `clientVersion: <插件版本>` (T5) |
| 最低宿主 | AutoJs6 6.8.0 (T7) |
| 界面语言 / 文档语言 | en, zh-CN / README 与 changelog 十种 (D8) |
| 许可证 | GPL-3.0 (T28) |
| 对齐基线 | `AutoJs6-VSCode-Extension` 1.1.0 (提交 3b5fb29) 的非调试功能 + 1.3.0 的伴生包命令 (Q33) |
| 伴生包命令行 | `autojs6-companion` >= 1.1.0 (npm, 需要 Node.js 22+), 只在 P9 的动作里使用 (T45) |

规范: 标点与提交身份按 `D:/idea-projects/COMMON_AGENTS.md` (ASCII 标点; 提交用仓库级 `SuperMonster003` 的 noreply 身份, 不加 attribution 行); 多语言按 `.claude/rules/all-languages.md`. 本仓库不是 AutoJs6 宿主插件 (不是 APK), `AUTOJS6_PLUGIN_NEW_REPO_AGENTS.md` 不适用.

## 5. 架构

```text
电脑 (IDE 进程)                                              手机
+----------------------------------------------------+        +---------------------------+
| plugin 模块 (IntelliJ 平台)                        |        | AutoJs6 宿主 6.8.0+       |
|  工具窗口 AutoJs6: 设备树, 设备文件树              |        |  pluginclient             |
|  工具窗口 AutoJs6 Log: 每设备一个控制台            |  6347  |   客户端模式: 连到 IDE    |
|  运行配置, 动作, 设备下拉框, 状态栏, 设置          | <------+                           |
|  HTTP 命令桥 127.0.0.1:10347                       |  7347  |   服务端模式: 监听 7347   |
|  (可选) JavaScript: 声明文件库; JSON: Schema       | ------>+   mDNS _autojs6._tcp      |
+--------------------------+-------------------------+  ADB   |                           |
| protocol 模块 (纯 JVM)   |                         | 转发   |  握手身份字段, 文案 (P7)  |
|  帧, 握手, 心跳, bye, 重连, 请求 / 响应, 分块      |        +---------------------------+
|  v1 命令, 项目 zip 与同步清单, 拉取比较, 配对令牌  |
|  ADB 封装, mDNS 浏览                               |
+----------------------------------------------------+
```

- `protocol` 不认识 IDE: 它向上提供设备连接对象 (事件: 日志, 状态, 断开原因) 与类型化的命令 / 请求接口; `plugin` 把它们接到工具窗口, 动作与运行配置上.
- 四种连接方式: 设备连入 IDE (局域网, 二维码), IDE 连设备 (局域网含 mDNS 发现, ADB 转发).
- 调试 (3-Probe 的 P9) 在 `plugin` 里新增一个可选依赖配置, 复用 `protocol` 的请求通道与这里的设备选择. 已完成 (3-Probe P9.2 / P9.3): 可选依赖配置 `autojs6-lsp4ij.xml` (依赖 `com.redhat.devtools.lsp4ij`), 不依赖 LSP4IJ 的部分在 `autojs6-debug.xml`.

## 6. 阶段

### 6.1 总览

| 阶段 | 内容 | 仓库 | 条目数 | 状态 |
|---|---|---|---|---|
| P0 | 骨架与评估: 仓库骨架, CI, changelog 与 README 生成器, 三个 spike (远程文件打开方式, 运行会话, 设备目录进项目视图), 图标 | 本仓库 | 7 | 完成 (7 / 7) |
| P1 | 协议核心 (`protocol` 模块) | 本仓库 | 7 | 完成 (7 / 7) |
| P2 | 设备连接与管理界面 | 本仓库 | 9 | 完成 (9 / 9) |
| P3 | 运行, 停止, 日志, 保存 | 本仓库 | 6 | 完成 (6 / 6, 2026-11-19) |
| P4 | 项目: 新建, 运行, 同步, 拉取, 保存时自动同步 | 本仓库 | 6 | 完成 (6 / 6, 2026-11-19) |
| P5 | 远程文件 (含项目视图的设备节点, Q32) | 本仓库 | 8 | 完成 (8 / 8, 2026-11-19) |
| P6 | 增强与周边: HTTP 命令桥, 快捷键与键位方案, 声明文件, Schema, 杂项, 国际化收尾 | 本仓库 | 7 | 完成 (7 / 7, 2026-11-20) |
| P7 | 宿主配套: 握手身份字段, 文案通用化, 协议文档, 脚本生命周期事件 | 宿主, VSCode 扩展 | 4 | 完成 (P7.1 - P7.3 2026-11-18, P7.4 2026-11-19) |
| P8 | 验证, 文档, 发布 1.0.0 | 全部 | 6 | 完成 (6 / 6, 2026-11-26: 1.0.0 发布到 Marketplace 与 GitHub Release; 命令行 1.2.0 的三处按 Q98 移到 P10) |
| P9 | 伴生包命令: 检查, 部署到设备, 制作 (Q33, 在 P8 之前完成) | 本仓库 | 7 | 完成 (7 / 7, 2026-11-23: P9.5 / P9.6 按 Q98 = 先发布改写为命令行 1.1.0 的路径后勾选, 插件列表与按设备进度条移到 P10) |
| P10 | 伴生包补齐 (插件 1.1.0, Q102; Q98 = 先发布后从 1.0.0 移出): 制作的插件列表, 按设备进度条, 真机矩阵的两格, 文档, 对齐表与发布, 安全取消 (Q101) | 本仓库, 文档站 | 5 | 完成 (5 / 5, 2026-12-05 发布 1.1.0, 最后一个版本; 2026-11-27 完成 4 / 5. P10.1, P10.2, P10.3, P10.5 已验收. P10.4 候选完成, 等发布; 2026-11-28 候选重打为 `6133e03`, 发布改由 3-probe 主题带; 2026-11-30 候选重打为 `0ea6bc8`, 同日再重打为 `a9f2879`) |

合计 72 条: 1.0.0 范围 67 条 (立项 59 条, 2026-11-18 按 Q33 新增 P9 的 7 条, 2026-11-19 按 Q32 = 做新增 P5.8), 后续版本 5 条 (P10, 2026-11-23 按 Q98 = 先发布新增 4 条, 2026-11-27 按 Q101 = 并入 P10 新增 P10.5; Q102 定为插件 1.1.0). 每条开头的圆括号标注仓库 (插件 = 本仓库); 验收标准写在条目末尾; "设备" 指 `COMMON_AGENTS.md` > 可用测试设备里装有 AutoJs6 6.8.0 或更高版本的机器.

### 6.2 依赖与批次建议

- P0.1 (骨架) 最先; P0.2, P0.3, P0.7 紧跟其后, 建议同一个子会话. P0.4 - P0.6 三个 spike 在隔离副本 (`E:/.cache/<子会话名>`) 里做, 只产出笔记, 不提交产品代码.
- P1 只依赖 P0.1. P2 依赖 P1; P3 依赖 P2.1 / P2.9, P3.3 还依赖 P7.4 定稿的帧格式 (Q31 = A); P4 依赖 P1.7 与 P3.1; P5 依赖 P1.7, P2.8 (P5.2 按 Q30 = A, P5.7 / P5.8 按 Q32 = 做, 排在 P5 最后); P6 各条依赖 P2.1 / P2.2, 彼此独立; P9 (伴生包命令) 依赖 P2.2 (设置页) 与 P2.4 (ADB), 与 P3 - P6 互不依赖, 可与 P4 / P6 并行, 编号虽在 P8 之后但要在 P8 之前完成; P9.5 与 P9.6 依赖命令行 `autojs6-companion` 1.2.0 (Q34 = A 的列出索引插件的子命令, Q35 = B 的机器可读进度输出, 都由 companion 主题做, 已登记到 `D:/idea-projects/.claude/boards/companion.md`): 命令行 1.2.0 未发布时这两条只能实现退化路径, 插件列表与按设备进度条不能验收 (2026-11-23 按 Q98 = 先发布, 这两部分移到 P10, P9.5 / P9.6 只含命令行 1.1.0 的路径); P8 在最后.
- P7 (宿主) 与本仓库的代码互不依赖 (握手字段名已在附录 B 定下), 可以随时并行; 宿主工作区同一时刻只放一个写宿主的子会话, 与其他主题的宿主子会话由各自的调度会话错开. P7.3 要改 VSCode 扩展仓库, 与 3-Probe 的 P5 (同一仓库) 错开. P7.4 按 Q31 = A 做 (2026-11-19 与批次 3 并行).
- 本仓库同一时刻最多两个子会话 (T30): 例如 P3 与 P5, 或 P4 与 P6.
- P10 (后续版本, 2026-11-23 按 Q98 新增) 依赖命令行 `autojs6-companion` 1.2.0 (companion 主题, 截至 2026-11-23 尚未立项): P10.1, P10.2 与 P10.5 (2026-11-27 按 Q101 新增) 都改 `companion` 包, 宜在命令行 1.2.0 发布后放进同一张卡片 (2026-11-27 命令行 1.2.0 已发布, 三条在 jb-p10-companion 同卡); P10.3 依赖三者; P10.4 最后 (Q102: 与 3-Probe P9 的调试同为插件 1.1.0, 在同一版本上重打候选并补跑校验). 3-Probe 的 P9 (JetBrains 调试) 同样写本仓库, 与本阶段的卡片错开, 两个主题合计同一时刻最多两个写者 (T30).
- 建议批次: 批次 1 = [P0.1 + P0.2 + P0.3 + P0.7] + [P7.1 + P7.2 + P7.3]; 批次 2 = [P1.1 - P1.7] + [P0.4 + P0.5 + P0.6]; 批次 3 = [P2.1 - P2.9]; 批次 4 = [P3] + [P5]; 批次 5 = [P4] + [P6]; 批次 6 = [P9] (也可与批次 5 的 P4 或 P6 之一对调, 同一时刻仍最多两个写者); 批次 7 = [P8], P7.4 按 Q31 的结论插入.

## P0 骨架与评估

状态: 完成 (7 / 7). P0.1 - P0.3, P0.7 已完成 (2026-11-19, jb-p0-skeleton); P0.4 - P0.6 已完成 (2026-11-19, jb-p0-spikes, 只产出笔记, 未用设备). 先读 `notes/jetbrains/research-02`.

### P0.1 仓库骨架 (T1, T2, T3)

- [x] (插件) Gradle Wrapper 与多模块 (`protocol`, `plugin`), IntelliJ Platform Gradle Plugin 2.x, Kotlin, JVM 21; `plugin.xml`: id, 名称 `AutoJs6`, 厂商, 描述占位, 硬依赖 `com.intellij.modules.platform`, since-build 242, 不设 until-build, 按功能拆分的 `xi:include` 配置文件骨架 (T30).
- [x] (插件) `.gitignore`, `LICENSE` (GPL-3.0), 仓库 `AGENTS.md` (构建与测试命令, 标点与多语言规则, 提交身份, 文件边界, 本路线图的维护方式), 构建脚本断言 `protocol` 模块不依赖 IntelliJ 平台.
- 验收: `gradlew build`, `:plugin:buildPlugin`, `:plugin:verifyPluginProjectConfiguration` 通过; 产物 zip 能在本机某个 IDE 里从磁盘安装并在插件列表里显示 (E4, 维护者确认或由子会话在沙箱 IDE 日志里确认已加载).
- 结果 (2026-11-19, `9c1796b`): Gradle Wrapper 9.8.2 (带 sha256 校验), IntelliJ Platform Gradle Plugin 2.20.1 (settings 插件统一仓库), Kotlin 2.3.21 (T41), JVM 21, 编译与测试目标 IU 2024.2.6 (T40), 配置缓存与构建缓存开启. 模块 `protocol` (产物 `autojs6-devprotocol-1.0.0.jar`, 目前只有 `ProtocolDefaults` 常量) 与 `plugin` (`AutoJs6Plugin`, `AutoJs6Bundle`, `AutoJs6Icons`). `plugin.xml`: id, 名称 `AutoJs6`, 厂商, 英文为主的描述占位, 硬依赖只有 `com.intellij.modules.platform`, since-build 242 且无 until-build (由 Gradle 写入), 可选依赖 `JavaScript` 与 `com.intellij.modules.json` 各一个空配置 (核实: 2024.2 的 product-info 把 `com.intellij.modules.json` 列为平台插件别名, 2024.3 起是独立模块, T3 说的两种情况都能激活), 6 个 `xi:include` 功能配置 (connection, run, log, project, remotefs, extras). bundle 骨架两种语言 (键按功能前缀分段). `.gitignore`, `LICENSE` (GPL-3.0 原文, 复制自 VSCode 扩展), `AGENTS.md`. `protocol` 的断言任务 `verifyPlatformIndependence` 挂在 `check` 上: 不得应用平台 Gradle 插件, compileClasspath 只允许 kotlin-stdlib / annotations / gson, runtimeClasspath 必须为空, 源码不得 import 平台包或协程. E1: `gradlew build` 通过 (protocol 3 个 JUnit 5 单测; plugin 14 个测试, 其中平台测试 `PluginLoadingTest` 确认插件连同全部 `xi:include` 在测试 IDE 中加载并启用, 硬依赖只有平台, until-build 为空, change-notes 非空, protocol 的类与插件类由同一个类加载器加载, 本插件经自身类加载器取描述符 (T48; 平台测试里取不到, 走 `unknown` 分支)), `:plugin:buildPlugin` (产物 `autojs6-jetbrains-plugin-1.0.0.zip`, 17 KB), `:plugin:verifyPluginProjectConfiguration` 通过. 从磁盘安装并目检属 E4, 留给维护者; 子会话不运行 runIde.

### P0.2 CI 与兼容性校验 (T26, D4)

- [x] (插件) `.github/workflows/build.yml` (ubuntu 与 windows: 构建, 单测, Plugin Verifier 对 2024.2 与最新正式版), `markdown.yml`; Plugin Verifier 的 IDE 列表配置成 "日常两端, 发布前全矩阵" 两档.
- 验收: 本地 `verifyPlugin` 对 242 与最新正式版无 compatibility problems; 工作流文件就绪 (GitHub 仓库未建时不能实际运行, 在汇报里写明).
- 结果 (2026-11-19, `9c1796b`): `build.yml`: ubuntu 与 windows 两个 job 运行 `build :plugin:buildPlugin :plugin:verifyPluginProjectConfiguration`, ubuntu 上传插件 zip, 失败时上传测试报告; 之后 ubuntu 上的 verify job 运行 `:plugin:verifyPlugin` (先释放磁盘空间), 手动运行可选 `verify_matrix = full`. `markdown.yml` 在两个系统上跑生成脚本的检查模式与其单测. Verifier 两档由 `-PverifyMatrix=daily|full` 选择 (T43). E1: `:plugin:verifyPlugin` (daily) 在 IU-242.26775.15 与 IU-263.7307.200 (2026.3) 上都是 Compatible, 无 compatibility problems 与内部 API (2026-11-19); 首次运行时 2026.3 把插件查询 (`PluginManagerCore.getPlugin`, 以及换用的 `PluginManager.findEnabledPlugin`) 判为内部 API, 已改为经自身类加载器取描述符 (T48). GitHub 仓库未建, 两个工作流都还没有实际运行过.

### P0.3 changelog 与 README 生成器 (T27, D8)

- [x] (插件) `.changelog/lang_*.json` 十种语言 (首个条目 1.0.0, 内容随功能阶段补充), `.python/generate_markdown.py` 与检查脚本 (移植自 VSCode 扩展仓库), README 十语言骨架 (安装, 功能, 使用, 动作与快捷键, 设置, 与 VSCode 扩展的差异, 更新日志), 由英文 changelog 生成 `plugin.xml` 的 change-notes.
- 验收: 生成脚本的检查模式通过; 十种语言文件齐全, ASCII 标点.
- 结果 (2026-11-19, `9c1796b`): `.python/generate_markdown.py` 与其单测移植自 VSCode 扩展 (`3b5fb29`), 差别是版本号改读 `gradle.properties` 的 `pluginVersion` (缺失或不一致都报错, 单测覆盖). `.changelog/lang_*.json` 十种语言的首个版本 v1.0.0 (提示: 适用的 IDE 与 AutoJs6 版本; 新增: 插件本身; 标签与日期约定见 T42). README 十语言骨架 (`.readme/lang_*.json` 每种 55 个键, `common.json`, `template_readme.md`): 开发中说明, 安装, 功能, 使用, 动作与快捷键 (附录 C 的建议表), 设置, 与 VSCode 扩展的差异, 隐私与网络, 更新日志 (最新 3 个版本), 多语言文档; 根目录 `README.md` 为简体中文版. `plugin.xml` 的 change-notes 在构建时由 `plugin/build.gradle.kts` 把 `lang_en.json` 渲染为 HTML (反引号转 `<code>`, Markdown 链接转 `<a>`). E1: `py -3 .python/generate_markdown.py --check` 输出 `MARKDOWN_OK languages=10 artifacts=21 mode=check`, `py -3 -m unittest discover -s .python/tests` 13 个通过; 打包后的 `plugin.xml` 含 v1.0.0 的 change-notes.

### P0.4 spike: 远程文件的打开与保存 (T11)

- [x] (插件, 隔离副本, 不提交产品代码) 两个最小原型: (a) 本地临时副本 + 保存回传; (b) 自定义虚拟文件系统. 比较: Plugin Verifier 的内部 API 报告, 语言功能是否可用 (高亮, 补全), 保存失败与设备断开时的表现, 外部改动检测, 多设备同名文件, 大文件.
- 产出: `notes/jetbrains/spike-remote-file.md`. 验收: 给出推荐方案与数据, 登记待决 Q30 (按推荐项先行).
- 结果 (2026-11-19, 不提交, jb-p0-spikes): 隔离副本里做了 (a) 本地副本 (系统目录) + 保存后后台回传, (a2) 本地副本放在自定义 scratch 根下, (b) `DeprecatedVirtualFileSystem` 子类 (`autojs6://<设备 id>/<路径>`) 三个原型, 设备端是内存假实现; 平台测试 20 项全部通过 (IU 2024.2.6 + 捆绑 JavaScript 插件). 数据: Verifier 对两种做法都不报内部 API (它不检查扩展点, `com.intellij.virtualFileSystem` 在官方扩展点清单里标 Internal); 补全两者都可用, 守护进程高亮两者默认都没有 (T71, 加提供者或用 scratch 根后恢复); (a) 保存是本地写盘, 回传在后台线程, 断开 / 写失败 / 设备端已改 (fs.stat 比较 mtime 与 md5) 都能识别且不覆盖; (b) 打开时 fs.stat 与 fs.read, 保存时 fs.write 都在 EDT 上同步请求设备 (保存在写操作内), 写失败弹平台模态框 "Cannot Save Files", 设备端改动不会自动重载文档, 实现 `NonPhysicalFileSystem` 时文档根本不保存; 多设备同名文件两者都能区分; 3.3 MB 文件两者都超过代码智能上限 (2.5 MB). 推荐 (a); Q30 已决 = A (2026-11-19 02:05). 另发现 Kotlin 编译选项问题 (T70). 笔记 `notes/jetbrains/spike-remote-file.md`.

### P0.5 spike: 运行会话 (T9)

- [x] (插件, 隔离副本) 评估运行配置的执行形态: (a) 宿主新增脚本生命周期事件, 会话持续到脚本结束, 停止按钮与 Ctrl+F2 可停 (对 6.8.0 退化为命令发出即结束); (b) 命令发出即结束, 停止只用 AutoJs6 动作. 同时确认 "日志只在 AutoJs6 Log 显示, Run 工具窗口不另开控制台" 的做法 (隐藏的运行内容, 或把设备日志标签登记为运行内容).
- 产出: `notes/jetbrains/spike-run-session.md`, 含宿主事件的帧格式草案 (供 P7.4). 验收: 登记待决 Q31, 由维护者拍板 (决定 P7.4 做不做).
- 结果 (2026-11-19, 不提交, jb-p0-spikes): 原型 `ProcessHandler` 代表 "这次运行在目标设备上启动的脚本", 最后一台设备报告结束 (假的生命周期事件) 时终止, 断开即结束, 不声明新 feature 的宿主 (6.8.0) 发出即结束; 重新运行先停旧会话 (命令序列 run, stop, run); 平台测试 8 项全部通过. 停止入口: Ctrl+F2 / Run 菜单 Stop 只认 RunContentManager 显示的运行内容, 隐藏内容停不了, 设备日志标签不能登记为运行内容 (T72). 宿主 6.8.0 不回报脚本开始与结束, 也不保存 IDE hello 的 features; 帧格式草案 (`script.lifecycle` feature, `type: "script"`, `event: started / ended`, `id`, `command`, `executionId`, `reason: success / error / stopped`) 与宿主改动量 (约 250 行代码 + 150 行测试 + protocol.md 一节 + changelog, 约 1 个会话日) 见笔记. Q31 已决 = A (2026-11-19 02:05, P7.4 要做). 笔记 `notes/jetbrains/spike-run-session.md`.

### P0.6 spike: 设备目录进项目视图 (D14)

- [x] (插件, 隔离副本) 试验在项目视图里追加 "AutoJs6 设备" 节点 (树结构提供者或非本地根), 评估: 是否要用内部 API, 与 P0.4 结论的关系, 搜索 / 索引 / 版本控制对该节点的影响.
- 产出: `notes/jetbrains/spike-project-view-node.md`. 验收: 给出 "可行 (做法与约 2 条的条目) / 不可行 (原因)" 的结论, 登记待决 Q32 请维护者拍板.
- 结果 (2026-11-19, 不提交, jb-p0-spikes): 可行. `TreeStructureProvider` 在项目视图根部 (内容根与 External Libraries 之后) 追加 "AutoJs6 Devices" 节点, 子树为设备 -> 根目录 -> 懒加载的目录与文件; 内部 API 0 (识别根节点用 `parent.value is Project`, 不引用 `ProjectViewProjectNode`); 打开方式随 Q30 ((a) 双击下载副本, (b) 节点直接带 VirtualFile), 两者都支持在项目视图中选中; 设备文件不进任何搜索范围, 索引与版本控制. 非本地内容根 (`autojs6://` 加为内容根) 平台能接受, 但需要 (b), 加根即递归扫描设备, URL 写进模块配置, 仍不进文件名索引, 不采用. 平台测试 5 项全部通过. 做的话约 2 条 (改写 P5.7 + 新 P5.8), 约 1 - 1.5 个会话日, 不改宿主; Q32 已决 = 做 (2026-11-19 02:05). 笔记 `notes/jetbrains/spike-project-view-node.md`.

### P0.7 图标 (T24)

- [x] (插件) `pluginIcon.svg` / `pluginIcon_dark.svg` (40x40), 工具窗口图标 (经典界面 13x13 与新界面 20x20, 亮 / 暗), 设备状态与文件类型用到的自定义图标; 其余用平台自带图标.
- 验收: 尺寸与命名符合 JetBrains 图标规范 (脚本断言); 亮暗主题截图由维护者目检 (E4).
- 结果 (2026-11-19, `9c1796b`): 以 VSCode 扩展的 `assets/icons/autojs6.svg` (六边形 + A) 为底, 全部单色, 亮暗各一份 (颜色约定见 T44): `META-INF/pluginIcon.svg` / `_dark` (40x40, 可见部分 36x36, 约 0.5 KB); 工具窗口 `AutoJs6` 与 `AutoJs6 Log` (六边形内三条日志线) 的经典界面 `icons/toolWindow*.svg` 13x13, 新界面 `expui/autojs6/toolWindow*@20x20.svg` 20x20 与紧凑模式 16x16, 由 `AutoJs6IconMappings.json` 映射 (`iconMapper` 已在 `plugin.xml` 注册); 16x16 的 `autojs6` (动作与文件模板), `device` 与 `deviceDisconnected` (设备树与下拉框; 重连中用平台的动画图标). 脚本断言 `IconConventionsTest` (5 项: 插件图标尺寸与体积, 每个图标都有同尺寸的暗色版, 按位置的尺寸与 lowerCamelCase 命名, 单色且为规定颜色, 不用 text / image / style / use, 新界面映射完整) 随 `gradlew build` 通过; 平台测试确认图标能加载. 亮暗预览图 `D:/idea-projects/.claude/boards/notes/jetbrains/p0-7-icons-preview.png` 供维护者目检 (E4). `.aj6pack` 的文件类型图标在 P9.2 新增.

## P1 协议核心 (`protocol` 模块)

状态: 完成 (7 / 7). P1.1 - P1.7 已完成 (2026-11-19, jb-p1-protocol, `7767377` / `6809844`). 不需要设备 (全部对着假设备端). 先读 `notes/jetbrains/research-01` 的 "协议面" 与 `AutoJs6-VSCode-Extension/protocol.md`; 行为以扩展的 `src/protocol.ts`, `src/device.ts`, `src/sync.ts`, `src/pullCore.ts` 为准.

### P1.1 帧与消息模型

- [x] (插件) 8 字节帧头 (int32BE 长度 + int32BE 类型), JSON 帧与 BYTES 帧, 单帧上限 64 MB, 类型非法或超限视为失步并断开; 消息模型 (hello, command, bytes_command, log, ping, pong, bye, request, response).
- 验收: 单测覆盖粘包, 拆包, 超限, 非法类型, 非 UTF-8 载荷.
- 结果 (2026-11-19, `7767377`): 包 `devprotocol.frame`: `FrameEncoder` (超过 64 MB 的载荷在发送前抛 `FrameTooLargeException`), 增量的 `FrameDecoder` (半包与粘包) 与读线程用的阻塞 `FrameReader` (先校验帧头再分配载荷, 损坏的长度不会分配内存); 帧头的类型不是 1 / 2 或长度为负 / 超过 64 MB 时抛 `FrameDesyncException`, 连接据此以 `ProtocolDesync` 断开. 包 `devprotocol.message`: 信封 `Message` (id, type, data 树, md5), `MessageCodec` (严格的 UTF-8 解码; 非 UTF-8, 非 JSON, 非对象, 没有字符串 type 都抛 `MalformedMessageException`, 连接记录后忽略该帧并保持连接), 类型化载荷 `DeviceHello` (宽容解析, 缺省 `protocol_version` 视为 1), `ClientHello` (附录 B 的字段), `ResponseData`, `ByeReason` (四种原因与是否可重连), `Features`, `Messages` 构造器. E1: `FrameCodecTest` 6 项 (帧头, 粘包与拆包, 逐字节送入与空载荷, 超限 / 负长度 / 非法类型, 发送端拒绝超限, 流式读取的拆包与流中断), `MessageCodecTest` 6 项 (九种消息往返, 附录 B 的 hello 字段与 `ide` 截断, 平台名, 设备 hello 的宽容解析, 非 UTF-8 等非法载荷, bye 原因); E2: `HandshakeTest` 里对着假设备端的两项 (非法帧头断开连接; 非 UTF-8 的 JSON 帧与设备发来的 BYTES 帧被忽略, 连接保持).

### P1.2 假设备端 (测试夹具, T25)

- [x] (插件) 进程内的假 AutoJs6: 可扮演服务端模式 (监听) 与客户端模式 (主动连入), 行为可脚本化 (握手延迟, 丢心跳, 拒绝握手, 不发 bye 直接断开, 回报指定 features), 内存文件系统实现 `fs.*`.
- 验收: 夹具自身有单测; 之后各条的单测都用它.
- 结果 (2026-11-19, `7767377`): `protocol/src/testFixtures` (T62) 的 `FakeAutoJs6`: `listen` 扮演服务端模式 (接受连接后先发 hello), `connect` 扮演客户端模式 (连入后发 hello, 记录 `pending`, 带 `errorMessage` 时关闭, 最终 hello 后视为已连接). `FakeBehavior` 可在连接中途修改: 设备名 / id / 版本 / versionCode / 协议版本 / features (可缺省), `qr_token`, hello 延迟, 不发 hello, 不回 pong, 不回请求, 请求延迟, 收到 IDE 的 hello 即不发 bye 关闭 (拒绝握手), 设备侧定时 ping, 按方法注入错误与自定义应答. `FakePeer` 记录 IDE 发来的全部消息与 BYTES 帧, 可从设备侧发日志, 命令, `bye` (半关闭后关闭), 原始字节 (失步测试) 或直接断开, 并提供等待方法. `FakeFileSystem` 按宿主 `DevPluginRequestHandler` 实现 `sys.info`, `fs.*` 与 `script.run`: 相同的错误短语, 外部存储根目录之外 `Access denied`, `/sdcard` 别名, 分块读 (`offset` / `length` / `eof`), `append` 写, `fs.list { hash }` 对不超过 16 MB 的文件给 md5, 单次读取 32 MB 上限, 目录在前按小写名称排序. E1: `FakeAutoJs6Test` 6 项以原始 socket 驱动 (不经产品的连接代码): 服务端模式先发 hello 并回 pong, 各项脚本化行为, 设备侧动作, 客户端模式的 pending 与拒绝, 请求经内存文件系统 (含注入错误与自定义应答), 文件系统语义逐条对照宿主. P1.1 与 P1.3 - P1.7 的连接单测都用它.

### P1.3 握手与版本 (T5, T7)

- [x] (插件) 等设备先发 hello, 回 hello (`extensionVersion` 兼容值, `protocolVersion`, `features`, `name`, `platform`, `client`, `clientVersion`, `ide`); 握手超时; 最低宿主版本检查 (6.8.0, 版本号取已发布的 6.8.0 的 versionCode); features 协商; `errorMessage` 与 `pending` (配对用的两段式 hello, 界面在 P2.7).
- 验收: 单测覆盖正常握手, 超时, 版本过低, 设备带 `qr_token`, pending 后允许与拒绝.
- 结果 (2026-11-19, `7767377`): 包 `devprotocol.connection`: `DeviceConnection` 的状态 `HANDSHAKING` -> (`AWAITING_APPROVAL`) -> `ATTACHED` -> `CLOSED`. 收到设备 hello 后按 T64 检查最低宿主 (versionCode 6640, 协议 2), 不满足时回带 `errorMessage` 的 hello 并以 `RejectKind.VERSION` 断开; 回复的 hello 由 `ClientIdentity` 生成 (`extensionVersion` 1.1.0, `client` jetbrains, `clientVersion`, `ide` 按 T60); `hasFeature` 查设备声明的能力, `sharedFeatures` 是双方都声明的能力. 设备连入时经 `PairingHandler` (T65): 有效 `qr_token` 直接接受并记住, 已信任直接接受, 否则先发 `pending` hello (设备声明 `pairing` 时) 再询问: 允许 / 允许并记住 / 拒绝 (带 `errorMessage` 断开) / 90 s 未答视为拒绝. 拒绝文案经 `HandshakeTexts` 由插件提供. E2: `HandshakeTest` 16 项 (含 P1.1 的 2 项): 正常握手与 hello 的全部字段, features 协商 (含本插件不声明的 `dap`), 握手超时, 慢 hello 在超时内, 三种过低的设备 (6.7.0, versionCode 6639 的 6.8.0 预发布版, 协议 1) 被拒且设备收到原因, 不重连; 有效令牌, 已信任设备带过期令牌, pending 后允许并记住 (询问期间不计握手超时, 无心跳, pending hello 也带客户端身份), 仅本次允许, 拒绝, 无人回答, 不声明 `pairing` 的设备不发 pending hello, 询问期间设备离开不报错, 没有配对处理器时直接接受.

### P1.4 心跳与断开语义

- [x] (插件) ping / pong (间隔与超时可配, 任何入站消息都算存活), `bye` 四种原因 (user, shutdown, restart, replaced) 的发送与处理, 区分意外断开与对方有意关闭.
- 验收: 单测覆盖心跳超时判定断开, 收到 `bye(user)` 后不重连, 同一目标的新连接替换旧连接.
- 结果 (2026-11-19, `7767377`): 心跳与 VSCode 扩展相同: 空闲达到间隔 (默认 15 s, 0 关闭) 才发 ping, 之后在超时 (默认 10 s) 内没有任何入站字节即以 `HeartbeatTimeout` 断开; 设备的 ping 立即回 pong; 选项每次计时前重新读取. `disconnect(reason)` 在握手完成后先发 `bye` 再半关闭 (T66), 握手前直接关闭; 收到设备的 `bye` 记下原因, 之后的流结束算作 `PeerBye`. `DeviceManager` 按设备 id 只保留一个连接, 同一设备的新连接到来时旧连接收到 `bye(replaced)`. E2: `HeartbeatAndByeTest` 10 项: 不回 pong 的设备被心跳断开并自动重连, 回 pong 时连接保持且空闲期间持续 ping, 持续发日志而不回 pong 的设备不被断开, 本端 `bye(user)` 不重连且不再恢复, 设备 `bye(user)` 不重连, 设备 `bye(shutdown)` / `bye(restart)` 后重连且仍可恢复, 不发 bye 的断开属意外, `disconnectAll(shutdown)` 发 `bye(shutdown)` 且保留恢复记录, 同一设备的新连接替换旧连接 (`bye(replaced)`), 心跳可关闭.
- 补充 (2026-11-19, `6809844`): 修正心跳的竞态: `heartbeatTick` 原先先发 ping 再登记超时定时器, 回环上 pong 可能在登记之前到达, 读线程看不到待取消的定时器, 200 ms 后误判 `HeartbeatTimeout` (P1.7 的超时用例空闲约 2 s, 5 轮里 4 轮被误断). 现在先登记再发送, 定时器触发时若 ping 之后收到过任何字节就不断开, 过期的定时器不影响新的 ping, `pingTimeout` 改为 `@Volatile`. 新增 `idleConnectionSurvivesManyHeartbeats` (FAST 心跳下空闲 3 s 不断开), `HeartbeatAndByeTest` 为 11 项.
- 补充 (2026-11-30, `1a7c3ca`, 3-Probe 批次 24 probe-jb-ci-requests, 3-Probe T323 / T324): ubuntu 的 CI 两次失败于 `DeviceRequestsTest.withoutChunkedSupportFilesGoInOneRequest` (heartbeat timed out). 根因是测试支撑 `FAST` 的心跳 (间隔 150 ms, 时限 200 ms) 用在传 4 MiB 单帧的用例上: 假对端在读线程上解码这一帧 (冷 JVM 约 130 ms, CPU 繁忙时 350 - 380 ms), 读不到后面的 ping. 不是产品缺陷. `DeviceRequestsTest` 改用 `FAST_WITHOUT_HEARTBEAT`, 心跳归 `HeartbeatAndByeTest` 测; 新增 `aLargeFrameInTransitCountsAsLiveness` (按收到的字节算存活). Linux (工作机 WSL, Zulu 21.0.13, 4 核加 8 个忙循环, 每次新 JVM): 修复前 50 次 18 次失败, 修复后 50 / 50; 空闲 50 / 50.
- 补充 (2026-11-30, `a9f2879`, 3-Probe Q239 = 随 1.1.0 修, 3-Probe T325): ping 的时限原先从入队算起, 而 ping 排在已入队的大帧 (运行 / 保存项目的 zip) 之后, 慢连接上一帧传 25 - 30 s 以上时, 正在收数据的设备也可能被判为 `HeartbeatTimeout`. 现在还在排队时从设备最后一次收走字节算起, 写出之后从写出算起; 发送缓冲固定为 256 KiB; 停止读取或不回答的设备照旧断开, 其他出站数据不算存活. 1.0.0 就有这个缺陷 (只影响慢 Wi-Fi 上的大项目; 手机自己的 ping 与脚本日志会掩盖它, 约六成会断). 用例 3 项, 四种变异各 5 / 5 失败; 真机 `SlowLinkRealDeviceE3Test` (G8441, 1 MiB/s, 36 MiB 的项目): 修复前第 29 秒断开, 修复后 13 / 13. 手机一侧 60 s 只认完整消息的上限与 VSCode 扩展的同样写法登记为 3-Probe Q240. 两处都已在 2026-11-30 修好 (批次 25): 宿主 6.8.1 按收到的字节算存活, 接收一帧的途中每 5 s 发一次 ping (宿主 7a84e0932, 3-Probe T326 - T328), VSCode 扩展 1.4.0 照 T325 改 (4eaec11, T329 / T330); 本插件的代码与 1.1.0 候选没有变. `SlowLinkRealDeviceE3Test` 加了速率参数 (`AUTOJS6_E3_KIB_PER_SECOND`): G8441 装着改后的宿主, 400 KiB/s, 36 MiB 的项目 93 s 传完, 1.1.0 候选的代码与 1.0.0 的心跳写法各 13 / 13 (后者靠宿主途中的 ping 保持连接). 本插件作为接收方在途中不发 ping, 登记为 3-Probe Q241 (1.2.0).

### P1.5 两个方向的连接

- [x] (插件) 主动连接 (IP, 域名, 自定义端口, IPv6, 连接超时, keepAlive) 与监听 (接受设备连入, 端口占用返回类型化错误); 连接对象的生命周期与事件 (状态, 日志行, 断开原因).
- 验收: 单测两个方向各走通一次完整会话; 端口占用不抛未处理异常.
- 结果 (2026-11-19, `7767377`): `DeviceManager.connect(target)` 在工作线程上解析地址并连接 (连接超时, `TCP_NODELAY`, keepAlive, 平台支持时空闲 10 s 起探测), 握手完成后才完成 future; 失败为类型化异常 (`DeviceConnectException` / `ConnectTimeoutException`, `HandshakeRejectedException`, `ConnectionClosedException`, `AlreadyConnectedException`, `AlreadyConnectingException`). `ConnectionTarget` (局域网或 ADB, 键 `lan:<地址>` / `adb:<序列号>`) 与 `Endpoint.parse` (IP, 域名, `host:port`, `[ipv6]:port`, 裸 IPv6, 规则同扩展); ADB 目标每次连接前经 `TargetHooks.prepare` 取转发端口, 连接结束后 `cleanup`. `startServer(port, host)` 端口被占时抛 `PortInUseException`, 其他失败抛 `ListenException`, 同端口重复启动直接返回; 监听线程出错时回调 `onServerError`. 事件: 连接级 `ConnectionListener` (attached, awaiting approval, rejected, log, command, message, disconnected) 与管理器级 `DeviceManagerListener` (另有重连事件与 `onChanged`), 线程约定见 T63. E2: `ConnectionDirectionsTest` 8 项: IDE 连设备的完整会话 (运行命令, 日志, 设备命令, 请求, 断开, 事件顺序, 断开后不再发送), 设备连 IDE 的完整会话 (设备 `bye(user)` 后本端不重连), 经 `localhost` 与 IPv6 `[::1]` 连接, 拒绝连接 / 未知主机 / 不可达地址 (连接超时 300 ms) 的类型化错误, 端口占用返回 `PortInUseException` 且没有未处理异常, 已连接的目标不能重复连接, ADB 目标的准备与清理, 地址解析.

### P1.6 自动重连与恢复

- [x] (插件) 主动连接意外断开后的重连: 指数退避 (1 s 起, 上限可配), 时间窗与最大次数, 立即重试, 取消; 显式断开后不重连; "上次连接" 的记录接口 (持久化由 `plugin` 实现).
- 验收: 单测覆盖退避序列, 窗口结束后停止并回报一次, 取消, 显式断开不重连.
- 结果 (2026-11-19, `7767377`): 与 VSCode 扩展相同: 本端主动建立的连接意外断开 (原因允许重连, 不是本端关闭, 设置开启) 时开始重连, 延时 `ReconnectBackoff` = 1 s, 2 s, 4 s ... 上限 `reconnectMaxDelayMillis` (至少 100 ms); 时间窗 (默认 300 s, 0 不限) 或最大次数 (0 不限) 用完时结束并回报一次 `onReconnectFailed`; 版本被拒立即结束. `startReconnect(target, cause, immediate)`, `retryNow(key)`, `cancelReconnect(key?)`, 手动 `connect` 取消同一目标的重连. "上次连接": `LastConnectionStore` (load / remember / forget, 由 `plugin` 持久化), 握手完成即记录, 任一方 `bye(user)` 时删除, `restoreLastConnections()` 对记录的目标立即开始重连. E2: `ReconnectTest` 10 项: 退避序列, 窗口结束后只回报一次且之后可立即重连成功, 次数上限, 取消后不再尝试, 立即重试跳过等待, 手动连接取消重连, 显式断开不重连, 自动重连设置关闭时不重连, 上次连接的记录 / 恢复 / 删除, 版本被拒结束重连过程.

### P1.7 命令, 请求与同步算法

- [x] (插件) v1 命令 (`run`, `stop`, `rerun`, `stopAll`, `save`, 带 `path` 的相对路径), 项目 zip + `bytes_command` (`run_project`, `save_project`, `override`, `deletedFiles`); 请求 / 响应 (id 分配, 30 s / 120 s 超时, 错误短语映射为类型化异常), `sys.info`, `fs.*`, `script.run` 的类型化接口; 分块读写 (1 MiB, 进度回调, 可取消).
- [x] (插件) 同步清单与比较 (全量, 增量, 删除, 重置), 拉取比较 (`fs.list` 带 hash, 新增 / 修改 / 仅本地, 无 md5 时按内容比较), `project.json` 的 ignore 规则.
- 验收: 单测对照扩展的 sync / pull / remoteFs 用例; 3 MiB 文件分块上传下载后 md5 一致.
- 结果 (2026-11-19, `6809844`, 代码先行于 `7767377`): 包 `devprotocol.command`: `ScriptCommand` (`run`, `stop`, `rerun` (T61), `stopAll`, `save`), `ScriptPayload` (`id` 为本地路径 (T10), `path` 转为 POSIX 相对路径), `ProjectCommand` (`run_project`, `save_project`) 与 `Commands.projectCommand` (`md5`, `override`, `deletedFiles`); 连接上的 `run` / `rerun` / `save` / `stop` / `stopAll` / `sendProject` (先发 zip 的 BYTES 帧再发 `bytes_command`, 连接已关闭时返回 false). 包 `devprotocol.request`: `DeviceRequests` 的类型化接口 `sysInfo`, `roots`, `list` (可带 hash), `stat`, `read`, `write`, `mkdir`, `delete`, `rename`, `runScript`; 请求 id 按连接递增, 响应按 id 匹配 (乱序可用, 未知 id 与超时后迟到的响应被忽略), 默认超时 30 s, `fs.read` / `fs.write` 120 s (`ConnectionOptions`), 超时为 `RequestTimeoutException`, 连接断开时未完成的请求为 `ConnectionClosedException`, 未连接为 `NotConnectedException`, 错误短语按 T68 映射; `readFile` / `writeFile` 在设备声明 `fs.chunked` 且超过 1 MiB 时分块 (读: 先 `fs.stat`, 再 `offset` / `length` 直到 `eof`; 写: 首块覆盖或创建, 后续 `append`), 带进度回调与 `CancellationFlag`, 取消时 `TransferCancelledException` 用 `upload` 区分方向, 上传在首块之后取消时 `deviceFileMayBeIncomplete`; 未声明 `fs.chunked` 时一次请求, 单独发起的分块读与追加写抛 `UnsupportedFeatureException` (旧设备会忽略 `offset` 与 `append`); `RemotePaths`. 包 `devprotocol.sync`: `ProjectConfig` 与 `ProjectIgnore` (`project.json` 的 `ignore`, 按真实路径的路径分量前缀匹配, 同扩展), `ProjectWalker` (跳过符号链接), `SyncManifest` (T67) 与 `ProjectSync.diff` / `reset` (空清单为全量 `override`, 之后增量加 `deletedFiles`, 超过一帧抛 `ProjectTooLargeException`, T69), `ProjectPull` (`locateRemoteProject`, `listRemoteFiles` (`fs.list { hash: true }`, 被忽略的目录不进入), `computeChanges` (新增 / 修改 / 仅本地, 无 md5 时同大小且不超过 8 MB 的文件下载后按内容比较), `plan`, `writeLocalFile` (不许越出项目目录)). 本条对先行代码的修正: 应答在工作线程上完成, `listRemoteFiles` 的子目录结果与父目录的回调曾同时写一张 `TreeMap` (全量构建里丢过条目), 改为先记文件再依次进入子目录, 结果表用 `ConcurrentSkipListMap`; `computeChanges` 的结果集合同样改为并发安全. E2: `DeviceRequestsTest` 11 项 (各方法与参数, 五种错误短语与通用错误, 路径含短语不改类型, 超时与迟到的响应, 断开与未连接, 乱序响应, 3 MiB 文件分 3 块上传与下载后 md5 一致且 `append` 为 [false, true, true], 进度回调, 尾块与小文件, 上传取消后设备只留首块, 下载取消, 无 `fs.chunked` 时一次请求), `CommandsTest` 3 项, `ProjectSyncTest` 11 项 (扩展 `sync.test.ts` 的全量 / 增量与删除 / 无变化 / 重置, 修改时间不变而大小变化, zip 条目的路径, 内容与时间, ignore 规则, 大小写不敏感的文件系统, 符号链接 (Windows 无权限时跳过, CI 的 ubuntu 执行), 清单往返, 超过 64 MB), `ProjectPullTest` 6 项 (扩展 `pull.test.ts` 的 locate / listRemoteFiles / computeChanges / writeLocalFile, 加对着假设备端的完整拉取与不返回 md5 的旧设备). 扩展 `remoteFs.test.ts` 是文件夹上传的用例, 属 P5; 其中协议层的部分 (分块写的 `append` 序列与二进制内容, 取消后只留首块, 名称含错误短语) 已由 `DeviceRequestsTest` 覆盖. `protocol` 单测合计 97 项 (含 P1.4 补充的 1 项).

## P2 设备连接与管理界面

状态: 完成 (2026-11-19, jb-p2-connection, 协议层 `42830dd`, 插件层 `8129ea8`). 设备: G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 一台真机 + 假设备端 (多设备). E3 由 `RealDeviceE3Test` 驱动 (T92), 两轮: 首轮 27 / 28 (失败一项是测试把目标设备的监听挂在了应用级服务上, 改为可挂接后) 第二轮 28 / 28; 下载 3 / 3. 依赖 P1.

### P2.1 应用级服务 (T4, T8)

- [x] (插件) 设备管理服务 (连接表, 事件主题), 监听服务 (启动后监听 6347, 端口占用时通知并带 "打开设置" 动作), 随 IDE 退出发送 `bye(shutdown)` 并释放; 多个项目窗口共享.
- 验收: 平台测试覆盖服务生命周期; 关闭 IDE 后设备端显示对方正常关闭 (E3).
- 结果 (2026-11-19, `42830dd` / `8129ea8`): 应用级服务 `AutoJs6DeviceService` (一个 `ProtocolRuntime` + `DeviceManager`, 全部项目窗口共享; 视图订阅消息主题 `DevicesListener`, 需要逐个协议事件的功能用 `addListener`), 第一个项目打开时 (`AutoJs6StartupActivity`) 按设置监听 6347 并恢复上次的连接; 端口被占用时只发通知 (带 "打开设置"), 其他连接方式照常; 应用退出时 `DeviceManager.dispose` 给每台设备发 `bye(shutdown)`, 最多等 1.5 s 让写线程送出再关闭运行时. 连接通知也在本条完成 (T87). E2: `DeviceServiceTest` (监听与设备连入, 释放时设备收到 `bye(shutdown)`, 端口被占用只报告不抛出, Apply 改端口与关闭监听). E3: G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641), 服务端模式 (ADB) 与客户端模式两种连接在 IDE 关闭时设备日志都出现 `peer said bye: shutdown`, ADB 转发随之移除.

### P2.2 设置页与持久化 (T15, 附录 D)

- [x] (插件) Settings > Tools > AutoJs6: 附录 D 的全部设置项 (与 VSCode 扩展的 22 项一一对应, 另加本插件新增的几项), 应用级持久化; 修改端口后重启监听; 语言设置 (T16).
- 验收: 平台测试覆盖读写与默认值; 设置项与附录 D 一致 (脚本核对).
- 结果 (2026-11-19, `8129ea8`): `AutoJs6Settings` (应用级, `autojs6.xml`, 不漫游) 含附录 D 的 22 项与新增 5 项 (`listenOnStartup`, `autoSyncOnSave`, `mountDeclarations`, `logLevel`, `companionPath`), 取值钳制同扩展的 `settings.ts`. Settings > Tools > AutoJs6 (`AutoJs6SettingsConfigurable`, Kotlin UI DSL): 语言 ("跟随 IDE" 写出当前实际语言, T91); 连接 (本机端口与 "监听设备连入", 设备端口, 未知设备询问与 "管理已信任设备...", 局域网发现, 启动时恢复; "超时与自动重连" 折叠); ADB (路径与浏览, 下一行写出自动检测到的路径, 来源与版本, 重新检测 / 下载或重新下载 / 删除已下载的副本); 日志; 保存与同步; "高级" 折叠 (HTTP 命令服务, 声明文件, 伴生包命令行). Apply 后按变化重启或停止监听 (T88). 后续阶段才用到的设置 (日志级别, 保存时同步, 声明文件, HTTP, 伴生包) 现在就保存, 实现时直接读取. E2: `SettingsTest` 5 项 (默认值, 只写改动值的序列化往返, 钳制, 语言, 设置页构建 / reset / apply 并通知旧值), `SettingsAppendixTest` 2 项 (解析附录 D 表格: 22 个键全部映射且默认值一致, 新增行数等于新增项), `ConnectionUiModelTest` (语言设置切换文案). 设置页外观属 E4.

### P2.3 连接入口

- [x] (插件) "建立设备连接" 弹窗: 服务端模式 (局域网: 显示本机 IP, 过滤虚拟网卡, 默认网关接口优先; 二维码), 客户端模式 (局域网: 输入 IP / 域名 / 端口, 含发现的设备; ADB), 历史记录与清理; 断开全部, 断开指定设备, 重新连接上次的设备, 停止自动重连; IDE 启动时恢复上次由插件主动建立的连接.
- 验收: 真机上四种方式各连接成功一次 (E3); 显式断开后重启 IDE 不恢复.
- 结果 (2026-11-19, `42830dd` / `8129ea8`): "建立设备连接..." (`AutoJs6.ConnectDevice`; 工具窗口工具栏, 状态栏弹窗, 目标设备下拉框与 Tools > AutoJs6 里都有) 列出: 设备连接本机 (局域网: 本机地址列表, 过滤与排序按 T86, 可复制, 可直接显示二维码, 未监听时说明并链接到设置), 显示连接二维码, 连接到设备 (局域网: 输入 IP / 域名 / 端口并校验, 局域网发现的设备, 历史记录折叠显示并可清除), 连接到设备 (ADB: 一台直接连, 多台弹出选择), 重新连接, 停止重连, 断开所有设备, 管理已信任设备; 断开单台在设备列表与状态栏的右键菜单. 恢复与忘记按 T89. 连接失败的通知带 "排查方法". E3 (G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641)): 四种方式各连接成功一次 (IDE 连设备: 局域网 `192.168.3.x:7347` 与 ADB; 设备连 IDE: 客户端模式经 `adb reverse` 输入地址, 与二维码令牌); IDE 重启 (新服务 `ensureStarted`) 后恢复 ADB 连接, 显式断开后再重启不恢复. 设备经 Wi-Fi 连入本机 (要过 Windows 防火墙) 与界面属 E4.

### P2.4 ADB (D11, T13)

- [x] (插件) adb 探测 (顺序见 T13), `adb devices -l` 解析 (三个平台的换行), `forward` 随机端口与断开时 `forward --remove`; 探测不到时的一键下载 (许可确认, 进度, 解压, 校验 zip 完整), 设置里可重新下载与删除.
- 验收: 单测覆盖输出解析; 真机 ADB 连接 (E3); 在没有 adb 的环境变量下走通下载并连接 (E3, Windows).
- 结果 (2026-11-19, `42830dd` / `8129ea8`): `protocol` 的 `adb` 包: `AdbLocator` (T13 顺序: 设置 (文件或目录) > PATH > ANDROID_HOME > ANDROID_SDK_ROOT > IDE 的 Android SDK (`android.sdk.path`) > 常见目录 > 已下载的副本, 每个候选用 `adb version` 探测), `AdbDevice.parseList` (`\n` / `\r\n` / `\r`, 各种状态, 显示名), `Adb.forward` (`tcp:0` 随机端口) / `removeForward`, `AdbForwardHooks` (连接前检查设备在线并转发, 连接结束移除), `PlatformTools` (按平台的下载地址; 解压时逐项读取以校验 CRC, 防路径穿越, 暂存目录后替换旧副本, POSIX 设可执行位). 插件 `AutoJs6AdbService`: 下载前的确认对话框 (来源, 保存位置, 许可链接与接受勾选), 后台下载带进度可取消, 装好后探测版本并通知; 找不到 adb 时连接流程提供 "下载 adb..." 与 "打开设置"; 设置页可重新下载与删除. E1: `AdbTest` 8 项. E3: G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 经 ADB 连接成功, 连接期间该设备有一条到 7347 的转发, 断开与 IDE 关闭后转发移除; 下载: 测试 IDE 里真实下载 platform-tools 一次 (r37.0.3, 7 s), 解压校验, 空环境 (无 PATH / SDK 变量与常见目录) 下检测为已下载的副本并能运行 `adb version`, 删除副本. 未做: 用下载的 adb 连接设备 (会重启全部会话共用的 adb 服务, T93), 见 Q61. Q61 = A (2026-11-19 13:26): 由维护者在 E4 从磁盘安装插件时, 选一个没有其他会话使用设备的时候走一次 "下载 adb 后连接", 已列入附录 H.

### P2.5 局域网发现 (T14)

- [x] (插件) JmDNS 逐接口浏览 `_autojs6._tcp`, 解析 TXT (`v`, `p`, `n`, `id`), 列入连接列表 ("发现" 前缀), 设置开关.
- 验收: 真机开启服务端模式与局域网发现后出现在列表并能连接 (E3).
- 结果 (2026-11-19, `42830dd` / `8129ea8`): 分层与 JmDNS 按 T85; 局域网连接对话框里 "局域网内发现的设备" 一组 (搜索中图标, 约 8 s 后无结果时给出说明, 双击连接), 设置关闭时显示 "局域网发现已关闭" 与打开设置的链接. E3: G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 开启服务端模式与局域网发现后 20 s 内被发现 (名称, AutoJs6 6.8.1, 协议 2, 端口 7347), 并经局域网连接成功.

### P2.6 二维码 (T14)

- [x] (插件) 二维码对话框: 内容 `autojs6://connect?host=..&port=..&name=..&alt=..&v=2&token=..`, 切换网络接口, 调整大小并记住, 可复制的文本, 一次性令牌 (10 分钟, 刷新时更新).
- 验收: 单测覆盖内容生成与令牌的有效期和一次性; 真机扫码后自动连接并被信任 (E3 + 维护者扫码).
- 结果 (2026-11-19, `42830dd` / `8129ea8`): `protocol` 的 `pairing/QrConnect`: `QrConnectPayload` 生成与解析 (编码同 URLSearchParams, 名称至多 24 个字符), `QrTokenStore` (12 位 base64url 一次性令牌, 10 分钟有效). 插件 `QrCodeDialog` (非模态, 只开一个): 网络下拉框 (T86), 白底二维码 (ZXing core 3.5.4, L 级纠错, 2 模块边距), 尺寸滑块 (200 - 900, 记住), 加粗的地址, 可复制的文本, "刷新" 作废旧令牌并重新列出网络, 未监听时说明并链接到设置. E1: `QrConnectTest` 5 项, `ConnectionUiModelTest` (渲染后用 ZXing 解码得到原文, 不超过 41 模块). E2: `DeviceServiceTest` (令牌接入不询问, 之后被信任, 令牌只能用一次). E3: 设备按扫码后的路径带令牌连入, 不询问即接入并被信任. 维护者用手机扫屏幕上的二维码属 E4.

### P2.7 配对

- [x] (插件) 未知设备 (设备连入) 的确认: 允许并记住 / 仅本次允许 / 拒绝, 90 s 无响应视为拒绝, 期间发 `pending` hello; 已信任设备列表与管理对话框; "确认未知设备" 设置关闭时跳过询问.
- 验收: 真机上三种选择各走一次 (E3 + 维护者在手机与 IDE 上操作); 移除信任后再次询问.
- 结果 (2026-11-19, `42830dd` / `8129ea8`): `AutoJs6PairingService` (实现协议的 `PairingHandler`): 未知设备连入时发粘性通知 "允许并记住 / 仅本次允许 / 拒绝" (设备列表与状态栏里也能回答), 90 s 无回答由协议按拒绝处理, 期间设备收到 `pending` hello (T65), 回答后或设备离开时收回通知; 已信任设备的管理对话框 (名称, 设备 ID, 信任时间, 可多选移除, 确定后生效); "未知设备连入前先询问" 关闭时不询问. E2: `DeviceServiceTest` (三种回答, 移除信任后再次询问, 关闭询问). E3 (G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641), 客户端模式): 未知设备被询问, 仅本次允许 (接入, 不记住), 允许并记住 (接入并信任), 已信任设备直接接入, 移除信任后再次询问, 拒绝 (不接入), 关闭询问后直接接入. 回答在 IDE 一侧 (测试代答), 手机上只显示等待确认, 无需操作.

### P2.8 设备树与状态栏 (D6)

- [x] (插件) 侧边工具窗口 `AutoJs6` 的 "设备" 区: 设备名, 连接方式, 应用与协议版本, 状态 (已连接 / 重连中); 右键与双击: 显示日志, 运行, 保存, 浏览文件, 断开; 没有设备时的引导 (连接按钮, 二维码按钮, 一句说明). 状态栏部件 `AutoJs6: N` (点击列出设备与操作, 重连中显示次数).
- 验收: 平台测试覆盖模型; 界面由维护者目检 (E4).
- 结果 (2026-11-19, `8129ea8`): 工具窗口 `AutoJs6` (右侧) 的 "设备" 内容: 列表每行设备名, 地址, 连接方式, AutoJs6 与协议版本, 等待确认 / 重连中 (第几次, 最后的错误) 的状态, 悬停提示 (设备, ID, 版本, 协议, 连接方式, 连接时间); 工具栏 (建立连接, 断开, 重新连接, 停止重连, 断开全部); 右键菜单组 `AutoJs6.DevicePopup` (现有 "断开连接", P3 - P5 的显示日志, 运行, 保存, 浏览文件加入同一组), 双击执行 `AutoJs6.ShowDeviceLog` (P3.4 注册后生效); 没有设备时的引导 (建立设备连接, 显示二维码, 一句说明). 设备文件区在 P5.1 加入同一工具窗口. 状态栏部件 `AutoJs6: N` (重连中另显示个数), 悬停列出设备与监听端口, 点击弹出设备与 "建立新连接...", 设备项进入它的动作, 重连项可立即重试或停止. E2: `ConnectionUiModelTest` (状态栏文字), `DeviceServiceTest` (列表模型的已连接 / 等待确认). 外观由维护者目检 (E4).

### P2.9 目标设备下拉框 (D15)

- [x] (插件) 主工具栏的目标设备下拉框: "全部设备" 与各已连接设备; 选择按项目记住; 没有设备时显示 "连接设备..." 并打开连接弹窗; 选中的设备断开后回到 "全部设备".
- 验收: 平台测试覆盖选择逻辑; 两台设备时运行只发到选中的那台 (E3, 可用假设备端 + 一台真机).
- 结果 (2026-11-19, `8129ea8`): `TargetDeviceComboAction` 与 `AutoJs6TargetDeviceService`, 位置与规则按 T90: "全部设备 (N)" / 设备名 / 没有设备时 "连接设备..." (弹出连接方式); P3 的运行与保存从 `targets()` 取目标. E2: `ConnectionUiModelTest` (下拉框文字, `TargetSelection` 的回落与重置规则), `DeviceServiceTest` (两个假设备端时只有选中的收到命令). E3 (G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 经 ADB + 假设备端): 选真机时运行的脚本只在真机输出标记, 假设备收不到命令; 选假设备时只有它收到 `run`, 真机无输出; 假设备断开后回到全部设备.

## P3 运行, 停止, 日志, 保存

状态: 完成 (6 / 6, 2026-11-19, jb-p3-run; E3 在 XQ-AT72 上两轮全部通过, 报告 `notes/jetbrains/jb-p3-run-e3-report.md`; 外观与交互待 E4, 清单在报告里). 设备: 真机一台. 依赖 P2.1, P2.9; P3.3 按 Q31 = A, 依赖 P7.4 定稿的帧格式.

### P3.1 动作

- [x] (插件) 运行脚本, 指定设备运行, 重新运行, 停止当前脚本, 停止所有脚本, 保存到设备 (目标随下拉框), 保存到指定设备; 入口: 编辑器右键, 项目视图右键, 工具栏, Tools > AutoJs6 菜单; 编辑器里未保存的内容以编辑器文本为准; 不按扩展名过滤 (宿主按文件名选择引擎: js, ts, lua, node.js, bun.js, quickjs.js, py); `save` 带相对项目根的路径 (设置可关).
- 验收: 平台测试覆盖动作可用性与发送的命令内容; 真机上各动作生效 (E3).
- 结果 (2026-11-19, `ff85e1a`): 包 `run`: 动作 `AutoJs6.RunScript` (运行), `RunScriptOnDevice` (指定设备运行), `RerunScript` (`rerun`, T61), `StopScript` (`stop`), `StopAllScripts` (`stopAll`, 不需要文件), `SaveToDevice` (目标随下拉框), `SaveToSpecificDevice`; 入口: 编辑器与项目视图右键的 `AutoJs6` 子菜单, Tools > AutoJs6, 主工具栏下拉框右侧 (运行, 停止, 保存), 设备列表与状态栏的设备菜单 (对该设备运行, 全部停止, 保存), 日志标签的工具栏 (全部停止). 接受的文件, 可见性与目标见 T100, id 与载荷见 T101 (`save` 带相对路径, 设置 `keepRelativePath` 可关), 动作不建运行会话 (T102), 一台设备时不弹对话框 (T110). 平台测试 `RunActionsTest` 6 项 (菜单与工具栏归属, 可用性, 未保存的编辑器文本与相对路径, 重新运行 / 停止 / 全部停止, 目标来自上下文 / 下拉框 / 对话框, 没有设备时的引导). E3 (2026-11-19, `72638f3`, XQ-AT72, 宿主 6641 与含 P7.4 的 6642 各一轮): 通过. 运行的是编辑器里未保存的文本, 2000 行在 0.5 - 0.7 秒内到齐; 重新运行先停掉旧实例; 停止与全部停止 (工具栏, 不选文件) 后设备上的循环脚本不再输出; 保存带相对路径到工作目录下的 `aj6-jb-e3-<tag>/sub/`, 关掉 `keepRelativePath` 后直接存到工作目录, 两次都有通知.

### P3.2 运行配置 (D7)

- [x] (插件) 配置类型 `AutoJs6 Script` 与 `AutoJs6 Project`; 编辑界面 (文件或项目目录, 目标设备: 跟随下拉框 / 指定设备 / 每次询问); 从文件与 `project.json` 自动生成配置; 行号槽运行图标 (JS / TS 文件与 project.json, 在对应的可选依赖生效时).
- 验收: 平台测试覆盖配置的保存恢复与自动生成; Shift+F10 能运行当前配置 (E3).
- 结果 (2026-11-19, `ff85e1a`): 配置类型 `AutoJs6 Script` (文件) 与 `AutoJs6 Project` (含 `project.json` 的目录); 编辑界面: 路径, 目标设备 (跟随下拉框, 并写出当前实际的目标 / 指定设备, 未连接时保留并显示名称 / 每次询问); 校验文件或项目是否存在. 生成器: 脚本文件 (引擎扩展名) 与 AutoJs6 项目的目录或 `project.json`, 何时提供见 Q66 (已按 A 先行), 与 Node.js 配置的取舍见 T104; 行号槽图标在 JS / TS 文件与 `project.json` 的第一行, 只在 JavaScript 插件 / JSON 模块存在时注册. 平台测试 `RunConfigurationTest` 6 项 (保存恢复, 校验与请求, 编辑界面, 按 Q66 从上下文生成, 行号槽图标, 经运行器运行并显示每台设备). E3 (2026-11-19, `72638f3`): 通过. `AutoJs6 Script` 配置经运行器执行, 脚本在设备上运行并输出日志 (两种宿主). 从上下文生成配置由平台测试覆盖, 真实 IDE 里按 Shift+F10 留给 E4.

### P3.3 运行会话 (T9, T72, Q31 = A)

- [x] (插件) 按 Q31 = A 实现: 运行配置的会话代表这次运行在目标设备上启动的脚本, 收到 `script.lifecycle` 的 ended (或设备断开) 时结束, 对不声明该 feature 的宿主发出即结束; Run 工具窗口显示状态标签 (T72: 无控制台, 每台目标设备的状态与 "打开日志"), 不自动激活, 运行后激活 AutoJs6 Log 对应设备的标签; 停止与 Ctrl+F2 发 v1 `stop`, 重新运行先停旧会话 (平台的 restart: 先 `destroyProcess` 发 `stop`, 再 `run`, 与 T61 的 `rerun` 动作并存). `protocol` 模块增加 `script` 事件的解析 (帧模型一个新类型, 单测, 帧格式以 P7.4 写进 protocol.md 的为准), 不新增条目.
- 验收: 写明预期并在真机上验证 (E3); 对 6.8.0 与含 P7.4 的开发版各验证一次 (E3).
- 结果 (2026-11-19, `fc56a77` / `ff85e1a`): `devprotocol` 解析 `script` 事件并在握手里声明 `script.lifecycle` (T109, `ScriptEventTest` 8 项, 假设备端可模拟启动失败, 运行时长与错误). `AutoJs6RunProcessHandler`: 每台目标设备一个状态, 收到本次运行 id 的 `ended` 或设备断开时该设备结束, 宿主不声明该 feature 时发出即结束 ("已发送"); 所有设备结束时会话结束. Run 工具窗口状态标签 (无控制台, 每台设备的状态与 "打开日志", 不激活工具窗口, 运行时显示设备的日志标签, T111); 停止与 Ctrl+F2 发 v1 `stop`, 超时与退出码见 T112, 运行器与重新运行见 T113. 预期: 6.8.0 (6641) 上每台设备 "已发送", 退出码 0; 含 P7.4 的宿主上 "运行中" -> "已结束, 用时 N 秒", 停止后 "已停止" 且设备上脚本结束, 脚本出错时 "失败" 且退出码 1. 平台测试 `RunSessionTest` 6 项 (随脚本结束, 无 feature 时发出即结束, 停止, 失败与断开的退出码, 多台设备逐台结束, 项目运行发送打包结果). E3 (2026-11-19, `72638f3`): 通过. 6641: "已发送", 退出码 0, 出错的脚本也是已发送. 6642 (P7.4): 随脚本结束 (FINISHED, 带用时); 脚本出错时 FAILED, 退出码 1, 状态写出错误; 循环脚本的停止与重启两轮都是运行中 -> 已停止, 退出码 0, 约 0.6 秒后设备上的脚本停止.

### P3.4 日志工具窗口 (D6)

- [x] (插件) 底部工具窗口 `AutoJs6 Log`: 每台设备一个标签, 设备接入时自动显示 (设置可关), 断开后保留并标记或移除 (设置), 清空, 自动滚动; 插件自身的调试日志 (设置开关, 写到 IDE 日志的独立类别).
- 验收: 真机运行循环输出脚本, 日志连续无丢失; 旋转屏幕, 切换语言后日志不中断 (E3, 方法见 VSCode 扩展 roadmap 第 8 节).
- 结果 (2026-11-19, `3ec8d7a`): 包 `log`: `AutoJs6LogService` (项目级, 每台在本项目打开期间接入过的设备一个 `DeviceLogChannel` 与 `AutoJs6 Log` 的一个标签; 接入时按设置显示工具窗口 (只在有焦点的项目), 断开后按设置标记或移除; 公开入口 `showDeviceLog` 供运行, 设备文件与项目同步使用), 每个标签的工具栏: 级别过滤, 清空, 自动滚动, 全部停止; 缓冲上限 20000 条 / 4000000 字符; 系统行与关闭规则见 T105, 插件调试日志见 T108. 平台测试 `LogServiceTest` 6 项 (每台设备一个标签与系统行, 3000 行无丢失, 断开后移除, 级别过滤, 链接, 调试日志开关). E3 (2026-11-19, `72638f3`): 通过. 2000 行的紧凑循环完整且有序 (两轮); 循环脚本在宿主位于前台时旋转屏幕与切换夜间模式, 日志不断档 (6641: 74 -> 193 -> 319 行, 6642: 44 -> 165 -> 289 行, 序号连续); 断开时日志标签有系统行并标为已断开. 宿主切换界面语言在 Android 12 上无法不点按完成, 留给 E4.

### P3.5 日志跳转与过滤 (D9, T21)

- [x] (插件) 级别着色与级别过滤; 文件:行号 超链接 (映射表: 最近运行的文件, 项目同步根); 异常堆栈里的多行都能识别.
- 验收: 单测覆盖日志行解析与路径映射; 真机上抛异常的脚本, 点击堆栈行跳到本地源码 (E3 + E4).
- 结果 (2026-11-19, `3ec8d7a` / `ff85e1a`): `LogLines` 解析级别前缀 (没有前缀的帧沿用上一帧的级别), 级别着色用平台的日志颜色 (V / D / I / W / E), 级别过滤见 T106; `LogLocations` 识别 Rhino 消息 `(main.js#3)`, 堆栈行 `at $remote/main.js:3`, `main.js:3:7`, Windows 与设备路径, 一条多行的堆栈逐行识别; 控制台过滤器 `AutoJs6LogFilter` 按映射表 (T107) 生成链接, 运行与保存时登记文件, `script` 事件登记 AutoJs6 报告的名称. 单测 `LogLinesTest` 6 项, 平台测试 `LogServiceTest` 的链接项. E3 (2026-11-19, `72638f3`): 通过. 设备报错的 `$remote/err.js#3` 与堆栈行 `at boom ($remote/err.js:3:0)`, `at $remote/err.js:5:0` 都是链接, 点击打开本地文件并定位到对应行 (编辑器里的脚本与运行配置的脚本各一例, 两种宿主一致). E4: 待维护者目检 (清单在 E3 报告里).
- Q97 = B (2026-11-23, `2236724`, jb-e4-guide, T209): 日志控制台不再套用平台的预置控制台过滤器, "文字: 数字" 形式的日志行不再被画成 "路径:行号" 链接; 设备路径的链接 (`AutoJs6LogFilter`) 照旧, 网址链接改由插件自己加的 `UrlFilter` 提供.

### P3.6 通知与引导

- [x] (插件) 设备接入 / 断开的通知 (设备名与地址), 没有设备时执行动作的引导 (打开连接弹窗), 握手失败与版本过低的提示, 所有通知归入一个通知组 (可在 IDE 设置里调整).
- 验收: 平台测试覆盖通知内容; 文案两种语言齐全.
- 说明 (2026-11-19, P2): 接入, 断开, 被拒 (含版本过低), 重连失败, 端口被占用与手动连接失败的通知已在 P2 完成 (T87, 通知组 `AutoJs6` 与 `AutoJs6 Pairing`); 本条剩没有设备时执行动作的引导与平台测试.
- 结果 (2026-11-19, `ff85e1a` / `32cd009`): 没有设备时的引导见 T114 (连接弹窗 + `AutoJs6` 组的警告通知, 运行配置指定的设备未连接时写明设备名与配置名); 文案在 `AutoJs6Bundle` 英文与简体中文两份里齐全 (`BundleConventionsTest` 通过). 平台测试 `RunActionsTest.testNoDeviceOpensTheConnectPopupWithANotification` (运行, 全部停止, 保存三个动作都打开连接弹窗, 通知的组, 标题, 类型, 正文与动作, 运行配置的设备未连接). E3: 不需要 (没有设备时的行为).

## P4 项目

状态: 完成 (6 / 6, 2026-11-19, jb-p4-project, `ae0aff4` / `b2cab55` / `5e62a73` / `9b052fc`). 设备: XQ-AT72 (QV710AF65F, Android 12, 宿主 6.8.1 debug 6641) 一台真机 + 假设备端. E3 由 `ProjectRealDeviceE3Test` 驱动 (环境变量 `AUTOJS6_E3_SERIAL`, 同 T92), 只在工作目录下的临时目录 `jb-p4-e3-<随机串>*` 里操作, 测完删除并核对无残留, 服务端模式与 adb forward 还原; 两轮: 首轮 35 / 36 (唯一失败是测试没等消息总线送达的通知), 第二轮 36 / 36. 报告 `notes/jetbrains/jb-p4-project-e3-report.md` (含 E4 清单). 依赖 P1.7, P3.1.

### P4.1 项目模型

- [x] (插件) 由目录或 `project.json` 解析项目 (name, main, ignore 等), ignore 规则与扩展一致, 遍历时跳过被忽略的目录; 判断一个文件属于哪个 AutoJs6 项目.
- 验收: 单测覆盖解析, 无效项目的错误提示, ignore.
- 结果 (2026-11-19, `ae0aff4`): 包 `project`: `AutoJs6Projects` (由文件或路径解析所属项目: 向上找最近的 AutoJs6 `project.json`, 其他工具的 `project.json` 跳过, 无法解析的停止向上并报原因; 按文件 URL 与修改戳缓存; 替换 run 包的 `AutoJs6ProjectDetector`, 运行配置 `AutoJs6 Project` 与行号槽同用), `AutoJs6Project` (名称, 设备上的文件夹名, 项目 id, main, `includes` / `relativePath`; 忽略规则用 P1.7 的 `ProjectIgnore`, 遍历时不进入被忽略的目录), `InvalidProjectException` (路径不存在, 不在项目里, `project.json` 无效, 只有其他工具的 `project.json`) 的双语提示; 六个项目动作的 id 与公共基类 `AutoJs6ProjectAction` (目标的取法见 T131). 派生决策 T130, T131. 平台测试 `AutoJs6ProjectsTest` 9 项 (项目与嵌套文件, 名称回落与默认值, 被忽略的文件和目录, 嵌套项目优先, 无效 `project.json` 停止向上, 不是对象的 `project.json`, 其他工具的 `project.json`, 不在项目里与不存在的路径, 改过的 `project.json` 重新解析).

### P4.2 新建项目 (T23)

- [x] (插件) 动作 "新建 AutoJs6 项目" (选空目录或新建目录, 复制模板且不覆盖已有文件), IDE 的新建项目入口集成 (各 IDE 的入口不同, 至少覆盖 IDEA 与 WebStorm), 完成后提示声明文件的两种方式 (自动挂载, 或 npm 脚本).
- 验收: 平台测试覆盖模板复制; 新建的项目能直接 "运行项目" (E3).
- 结果 (2026-11-19, `b2cab55`): 模板 6 个文件 (取自 VSCode 扩展, 见 T134) 放在资源 `/projectTemplate/`, `ProjectTemplate` 复制并替换占位符 (项目名按 JSON 转义, 包名末段按 Q82 = A (2026-11-20 已决)); 动作 `New AutoJs6 Project...` (`NewProjectAction`, 文件夹选择框, 非空文件夹先确认且只补缺的文件, 见 T136), IDE 新建项目对话框的两种入口 (`AutoJs6ProjectGenerator` 经 `directoryProjectGenerator`, IDEA 经 `newProjectWizard.generator` 的 `AutoJs6NewProjectWizard`, 见 T135), 完成后打开 `main.js` 并发声明文件的通知 (两种方式, 附 "打开设置"; 项目打开后经启动活动执行, 只用公开 API, `9b052fc`, 见 T139). 派生决策 T134 - T136, T139, 待决 Q82. 平台测试 `NewProjectTest` 6 项 (复制到新文件夹, 已有文件的文件夹先问且不覆盖, 预设文件夹的动作, 生成器填充与通知, 包名末段, 项目名的 JSON 转义); 真机: 新建的项目直接 "运行项目", 设备输出模板的 `Hello, AutoJs6 6.8.1` (E3). 两个 IDE 的对话框外观由 E4 目检.

### P4.3 运行项目与保存项目

- [x] (插件) 运行项目 (zip + `run_project`), 保存项目到设备 (增量: md5 比较, `deletedFiles`), 同步清单按项目持久化 (T12), 进度与取消.
- 验收: 真机: 保存含子目录的项目, 本地删除一个文件后再次保存, 设备上对应文件被删除 (E3).
- 结果 (2026-11-19, `ae0aff4`, 发送前先保存编辑器 `5e62a73`): `AutoJs6ProjectService` (运行, 重新运行, 保存, 完整同步; 先保存该项目里未保存的编辑器, 在可取消的后台任务里逐台设备打包发送, 见 T133), `AutoJs6ProjectSync` (两份同步清单, 也是运行服务的默认打包器, 运行配置 `AutoJs6 Project` 同走增量; 宿主缓存的清单按连接只在内存, 设备文件夹的按设备 + 项目存工作区, 最多 200 条, 见 T132). 派生决策 T132, T133. 平台测试 `ProjectSyncTest` 6 项 (运行与保存只发改动和删除, 先保存该项目的编辑器而不动其他编辑器, 换连接后删除仍到达设备文件夹, 完整同步先确认并发送全部, 重新运行先 stopAll, 打包失败只报一次并跳过其他设备); 真机: 含子目录的项目保存 (被忽略的目录不发送), 本地删除一个文件后再次保存只发改动, 设备上对应文件被删除, md5 一致 (E3).

### P4.4 重新完整同步

- [x] (插件) 强制全量覆盖 (`override`), 重置同步清单.
- 验收: 真机上执行后设备目录与本地一致 (E3).
- 结果 (2026-11-19, `ae0aff4`): 动作 `Resync AutoJs6 Project` 先确认 ("发送项目全部文件并覆盖同名文件"), 再对每台目标设备发送完整归档 (`override`) 并重置两份清单; 只在设备文件夹里存在的文件保留 (同扩展; Q81 已决 = B (2026-11-20, 非推荐项): 先列出设备上多出的文件, 勾选确认后删除, 已于 2026-11-20 实施, 见下一行). 平台测试见 P4.3 (完整同步先确认并发送全部); 真机: 先在设备端改动, 完整同步发送全部 4 个文件, 之后设备文件夹与本地一致 (E3).
- 结果 (2026-11-20, `548c901`, jb-p9-companion, Q81 = B): 经确认框的重新完整同步在发送前用 P1.7 的比较 (`ProjectPull.deviceOnlyFiles`) 列出每台设备文件夹里本地没有的文件; 有则弹出 "设备上多出的文件" 勾选列表 (默认都不勾 (Q95 = A), 上方 "全部文件" 复选框, 下方显示将删除的数量), 取消列表即取消本次同步; "重新同步" 后某台设备的完整归档发送成功才对它被勾选的文件逐个 `fs.delete`, 通知删除了几个, 删除失败的按设备警告; 没有多出的文件时不弹出, 列不出时只警告并照常同步 (T172 - T176). 平台测试 4 项 (列出并删除勾选项, 列不出时继续, 删除失败的报告, 列表默认不勾) 与协议单测; E3 在 XQ-AT72 (QV710AF65F, Android 12, 宿主 6.8.1 debug 6641 未重装, 服务端模式经 ADB) 22 / 22 通过 (报告 `notes/jetbrains/jb-p9-companion-e3-report.md` 第 2 节).

### P4.5 从设备拉取变更

- [x] (插件) 比较设备上的项目副本与本地 (P1.7 的拉取比较), 多选对话框 (新增, 修改; 仅本地存在的只提示), 逐文件差异预览 (IDE 自带的差异查看器), 拉取 (大文件分块) 并刷新本地文件.
- 验收: 真机: 在设备端修改一个文件, 新增一个文件, 拉取后本地一致, 再次比较无差异 (E3).
- 结果 (2026-11-19, `5e62a73`, 设备选择改用公开的列表渲染 `9b052fc`): `AutoJs6ProjectPull` (先保存该项目的编辑器, 用 P1.7 的 `ProjectPull.plan` 比较, 一台设备的选取, 设备上没有该项目与 "一致" 的提示, 可取消的后台拉取: 逐个文件分块下载, 写入后刷新 VFS, 失败或取消时保留已写的文件), 对话框 `PullChangesDialog` (新增与修改默认全选, 全选复选框, 只在本地存在的文件只说明, 差异按钮与双击用 IDE 的差异查看器, 新增文件对空白), 动作 `Pull Project Changes from Device...`. 派生决策 T137. 平台测试 `ProjectPullTest` 6 项 (比较, 拉取勾选的, 再比较无差异; 设备上没有该项目; 中途失败保留已拉取的; 设备的选取; 差异视图的两侧内容; 对话框的行与勾选); 真机: 设备端修改一个, 新增两个 (含 2.5 MiB 文件分块), 拉取后 md5 一致, 只在本地的文件保留, IDE 看到新文件, 再次比较 0 项变更 (E3).

### P4.6 保存时自动同步 (D9, T20)

- [x] (插件) 设置开关 (默认关); 保存后去抖, 项目内文件做增量保存项目, 其余脚本文件保存到设备; 状态栏短提示, 失败通知一次.
- 验收: 平台测试覆盖触发条件与去抖; 真机上开启后修改并保存, 设备文件随之更新 (E3).
- 结果 (2026-11-19, `5e62a73`, 测试在高负载机器上的等待 `9b052fc`): 设置 `autoSyncOnSave` (默认关, 设置页 P2.2 已有), 应用级监听 `AutoSyncSaveListener` (只认 IDE 的保存) 与项目级服务 `AutoJs6AutoSync` (500 ms 去抖并重新计时, 项目文件做增量保存项目, 项目外的引擎脚本保存到设备, 其余跳过, 只发已连接的目标设备, 状态栏短提示, 连续失败只通知一次; 细节见 T138). 派生决策 T138. 平台测试 `AutoSyncTest` 7 项 (项目文件在最后一次保存后保存一次, 每次保存重新计时, 项目外的脚本, 不发送的文件, 无设置或无设备时什么都不做, 只发目标设备, 失败通知一次直到成功); 真机: 开启后修改并保存, 设备文件随之更新, 被忽略的文件不发送, 项目外脚本保存到工作目录, 关闭后不发送 (E3).

## P5 远程文件

状态: 完成 (8 / 8, 2026-11-19, jb-p5-remotefs, `52b4759` / `dd5ebcf` / `1af3eed` / `b6d14a9` / `31790d4`). 设备: G8441 (BH900ASK9E, Android 9, 宿主 6.8.1 debug 6641) 一台真机 + 假设备端. E3 由 `RemoteFsRealDeviceE3Test` 驱动 (环境变量 `AUTOJS6_E3_SERIAL`, 同 T92), 只在工作目录与外部存储下的临时目录 `jb-p5-e3-<随机串>/` 里操作, 测完删除并核对无残留, 服务端模式与 adb forward 还原; 两轮: 首轮 58 / 60 (一项是测试对断开时横幅文字的预期写错, 一项是 T127 的发现), 第二轮 60 / 60. 报告 `notes/jetbrains/jb-p5-remotefs-e3-report.md` (含 E4 清单). 依赖 P1.7, P2.8; P5.2 按 Q30 = A; P5.7 / P5.8 按 Q32 = 做, 依赖 P5.1 (目录缓存) 与 P5.3 - P5.5 (动作), 排在 P5 的最后.

### P5.1 设备文件树 (D6)

- [x] (插件) 侧边工具窗口 `AutoJs6` 的 "设备文件" 区: 每台设备两个根 (工作目录, 外部存储), 懒加载, 刷新, 目录在前并按名称排序 (中文按拼音), 文件类型图标, 设备断开后置灰.
- 验收: 平台测试覆盖树模型 (对着假设备端); 真机上浏览工作目录 (E3).
- 结果 (2026-11-19, `52b4759`): 包 `remotefs`: 应用级目录缓存 `DeviceFileCache` (P5.7 共用; 设备 = 已连接或本次 IDE 运行中连接过的, 断开后保留已加载的列表; `fs.roots` 每次连接问一次; 目录按需 `fs.list`, 同一目录的并发请求合并, 强制刷新排在进行中的请求之后; `refresh` / `invalidate`; 重连后重新加载已加载的目录), 工具窗口 `AutoJs6` 下半部的 "设备文件" 区 (`DeviceFilesPanel`, 与 "设备" 区在可拖动并记住比例的上下分栏里; 对 `connection` 包只改了 `AutoJs6ToolWindowFactory` 的组装), 树 `DeviceFilesTree` (设备, 两个根, 目录在前, 名称按 `Collator(zh-CN)` 排序即中文按拼音, 文件类型图标与大小, "加载中" 与错误行, 断开的设备置灰, 未列出的目录显示 "设备已断开, 尚未列出", 首次出现的设备自动展开, 列表变化时就地更新并保留展开状态, 速搜), 刷新动作 `AutoJs6.RefreshDeviceFiles`, 错误短语的双语提示 `RemoteFsErrors` (T68 的五种短语, 超时, 未连接, 取消). 派生决策 T115. 平台测试 `DeviceFilesTreeTest` 8 项 (对着假设备端: 结构与懒加载 (展开前不请求, 折叠再展开走缓存), 目录在前与拼音顺序, 刷新与单目录失效, 断开后保留列表与重连后重新加载, 列表失败与重试, 加载中占位, 错误文案). E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 两个根 (工作目录 `/storage/emulated/0/Scripts`, 外部存储 `/storage/emulated/0`) 都列出, 工作目录 74 项; 临时目录里的 `中.js`, `b.js`, `z/`, `啊.js` 排为 z, b.js, 啊.js, 中.js (目录在前, 中文按拼音).

### P5.2 打开, 编辑, 保存回设备 (Q30 = A, T71)

- [x] (插件) 按 Q30 = A: 下载到 `<IDE 系统目录>/autojs6/remote-copies/<设备键>/<设备路径>` 的本地副本 (设备键 = 清洗后的设备 id + 哈希), 用本地文件系统打开; 副本与设备文件的对应关系持久化 (重启后仍能回传), 打开时先 fs.stat 检查是否过期; 保存后在后台回传 (先比较 mtime 与 md5, 不一致视为冲突, 提供比较 / 覆盖 / 用设备版本); 断开或失败时编辑器横幅显示 "尚未上传" 并可重试; 写入许可 (`NonProjectFileWritingAccessExtension`), 标签标题 (`EditorTabTitleProvider`, 标题含设备名) 与守护进程高亮 (T71). 单击或双击打开设备文件, 按扩展名识别文件类型, 用 IDE 的保存写回设备; 保存失败, 设备断开, 设备端文件已变化时的提示; 超过上限的文件提示改用下载. 副本的清理时机 (关闭标签, 断开, IDE 退出, 或按容量) 由本条定.
- 验收: 真机: 打开设备上的脚本, 修改保存, 设备上的内容更新; 断开设备后保存给出明确提示 (E3); 设备文件的语法错误有高亮; 断开时保存后连上可重试成功 (E3).
- 结果 (2026-11-19, `dd5ebcf`): 包 `remotefs.copies`: 副本表 `RemoteCopies` (位置与对应表见 T116, 重启后仍能回传), 引擎 `RemoteFiles` (应用级, 测试可另建: 打开前 `fs.stat` 复核, 下载, IDE 保存后后台回传, 冲突判定, 重试, 覆盖, 使用设备版本, 丢弃, 释放), `RemoteCopyOpener` (可取消的后台任务, 打开后按扩展名识别类型; 超过 20 MiB 提示用 "下载"; 冲突的 "比较" 用 IDE 的差异视图), 编辑器横幅 `RemoteCopyBanner` (尚未上传 + 原因 + 重试, 上传中, 冲突: 比较 / 覆盖设备文件 / 使用设备版本, 设备上已删除: 重新上传 / 丢弃本地副本, 设备未连接), `NonProjectFileWritingAccessExtension` (不问 "编辑项目外的文件"), `EditorTabTitleProvider` (标题 `名称 [设备名]`, 悬停为设备与路径), `DefaultHighlightingSettingProvider` (order="first", 副本按项目文件高亮, T71), 保存监听 (`BulkFileListener`, 只认 IDE 的保存), 编辑器与项目关闭监听 (清理时机 T118), 都登记在 `autojs6-remotefs.xml`; 设备文件区双击或回车打开 (T117). 不用自定义 VFS, 内部 API 0. 派生决策 T116 - T119. 平台测试 `RemoteCopiesTest` 12 项 (对着假设备端: 下载一次与设备变化后重新下载并重新加载编辑器, 打开的错误与上限, 保存回传与四个扩展, 冲突与比较 / 覆盖 / 使用设备版本, 只改时间不算冲突 (md5), 设备上删除后重新上传与丢弃, 断开时保存与重连后自动回传 (对应表落盘), 上传失败与重试, 释放已同步的副本, 恢复的标签复核设备, 对应表跨重启 (上传中记为尚未上传, 过期与缺文件的条目), 本地路径的清洗与冲突后缀). E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 打开后副本位于 `remote-copies/<设备键>/<设备路径>`, 修改保存后设备内容更新; 设备上改过再保存为冲突 (比较 / 覆盖 / 使用设备版本), 设备文件保留, 选覆盖后同步; 断开后保存记为尚未上传, 横幅 "尚未上传到 Sony G8441: 设备未连接" 带重试, 重连后自动回传成功. 语法高亮在 E4 目检.

### P5.3 文件操作

- [x] (插件) 新建文件, 新建文件夹, 重命名, 删除 (确认, 目录递归), 复制路径, 在设备上运行 (`script.run`); 错误短语 (`Not found`, `Already exists`, `Is a directory`, `Not a directory`, `Access denied`) 映射为两种语言的提示.
- 验收: 平台测试对着假设备端覆盖各操作与错误; 真机各做一次 (E3).
- 结果 (2026-11-19, `1af3eed`): 包 `remotefs.ops` 的 `RemoteFileOps` (新建文件, 新建文件夹, 重命名, 删除 (目录递归), 在设备上运行 (`script.run`), 名称检查), 包 `remotefs.actions` 的动作 (设备文件区右键菜单: 新建文件..., 新建文件夹..., 在设备上运行, 上传与下载 (P5.4 / P5.5), 复制设备路径, 重命名..., 删除...; 树内的 Delete 与重命名快捷键), 删除的确认框, 名称输入框的即时检查, 失败提示用 P5.1 的 `RemoteFsErrors` (T68 的五种短语映射为中英两种提示, 其他信息原样附上). "在设备上运行" 之后打开该设备的日志标签 (`AutoJs6LogService.showDeviceLog`, 已接上). 重命名与删除对本地副本的处理见 T120, 可用性见 T122. 平台测试 `RemoteFileOpsTest` 7 项 (对着假设备端: 新建与五种错误的提示, 重命名 (已存在, 不存在, 根, 同名不发请求), 重命名后副本跟随新路径并回传到新路径, 旧目录移出缓存, 删除 (递归, 被包含的选中项只发一次请求, 失败汇总, 拒绝访问, 根), 删除后已同步的副本关闭而已编辑的标为设备上已删除, 运行与失败, 名称检查). E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 新建文件, 新建文件夹, 重命名, 删除 (目录递归), 在设备上运行 (日志行到达) 各一次; 五种短语都在真机上出现并给出对应提示. 父路径是文件时新建文件, AutoJs6 回的不是 `Not a directory:` 短语而是 Java 的原生消息 `<路径> (Not a directory)`, 首轮只显示 "设备返回错误", 已按 T127 补认这类结尾 (`31790d4`), 第二轮通过.

### P5.4 上传

- [x] (插件) 上传当前文件到此目录, 上传多个文件, 上传文件夹 (多选, 保留目录结构与空目录, 同名目录合并, 同名文件覆盖, 跳过符号链接并提示, 可取消且已上传内容保留, 进度显示当前路径), 从项目视图拖放到设备文件树.
- 验收: 单测覆盖文件夹遍历与合并规则; 真机上传含子目录与空目录的文件夹后结构一致 (E3).
- 结果 (2026-11-19, `1af3eed`): `UploadPlan` (不跟随符号链接, 空文件夹照建, 按名称排序) 与 `RemoteTransfers.upload` (同名文件夹合并, 同名文件覆盖, 同名的是文件时该文件夹记为失败, 取消后已上传的保留, 结束后刷新已列出的目录); 动作 "上传当前文件到此目录" (先保存编辑器), "上传多个文件...", "上传文件夹..." (都可多选), 从项目视图拖放到设备文件树 (放在文件夹上传到其中, 放在文件上传到其所在文件夹, 拖动时高亮目标行); 结果通知 (个数, 大小, 跳过的链接, 失败数与第一项原因). 取消与失败的规则见 T121. 单测 `RemoteTransfersTest` 的遍历 (链接在 Windows 无权限时跳过该部分, CI 的 ubuntu 执行) 与合并规则 (对着假设备端). E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 上传含子目录与空目录的文件夹 (4 个文件, 含顶层共 6 个文件夹) 后设备上的结构与每个文件的 md5 一致; 再次上传 (改一个文件, 加一个文件, 设备上另有一个文件) 为合并: 改过的覆盖, 新的加入, 设备上独有的保留. 本机 (Windows) 无权限创建符号链接, 跳过链接的规则由单测在 CI 的 ubuntu 覆盖.

### P5.5 下载

- [x] (插件) 下载文件或目录到本地 (选择目标目录, 进度, 取消), "下载目录到本地并打开为项目" (D14 的替代做法; 下载后可用保存项目 / 拉取变更继续同步).
- 验收: 真机下载一个项目目录后本地内容与设备一致 (md5), 并能作为 AutoJs6 项目运行 (E3).
- 结果 (2026-11-19, `1af3eed`): `RemoteTransfers.planDownload` / `download` (目录递归, 本地名称清洗与 `~n`, 列不出的目录记为失败而其余照常, 每个文件先写临时文件再原子替换), 动作 "下载到本地..." (选目标目录, 已有同名条目先确认) 与 "下载并打开为项目..." (选父目录, 建同名文件夹, 全部成功后打开; 规则见 T122), 可取消的进度, 结果通知, 下载后刷新本地 VFS. 单测 `RemoteTransfersTest`: 嵌套目录与空目录, 名称清洗与大小写冲突, 被包含的选中项不重复, 列目录失败. E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 下载项目目录 (6 个文件, 5 个文件夹, 含空目录) 后与设备逐个 md5 一致, 识别为 AutoJs6 项目, 以 "运行项目" 发到设备后日志行到达.

### P5.6 分块传输与进度

- [x] (插件) 超过 1 MiB 的文件按 1 MiB 分块读写 (对端声明 `fs.chunked` 时), 可取消的进度, 取消后的提示 (设备上的文件可能不完整).
- 验收: 真机: 3 MiB 随机文件上传再下载, md5 一致; 中途取消不留下卡住的任务 (E3).
- 结果 (2026-11-19, `1af3eed`): 上传与下载用 P1.7 的 `writeFile` / `readFile` (设备声明 `fs.chunked` 且超过 1 MiB 时按 1 MiB 分块), 进度按块更新, `RemoteFsFutures.awaitTransfer` 在用户取消时只设置 `CancellationFlag`, 等正在传的一块完成后由协议层抛出 `TransferCancelledException`, 不中途丢弃请求; 上传被取消且设备文件可能不完整时通知里写明路径 (T121). 单测 `RemoteTransfersTest`: 3 MiB 随机文件上传 3 次 `fs.write`, 下载 3 次 `fs.read`, md5 一致, 进度有中间值; 上传中途取消: 首块之后停止, 设备上只留 1 MiB 并提示不完整, 后续文件不传, 之后不再发块且设备立即应答下一个请求; 下载中途取消: 已完成的文件保留, 不留半个文件. E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 设备声明 `fs.chunked`; 3 MiB 随机文件上传 0.5 - 0.7 s, 下载 0.5 s, md5 一致, 进度有中间值; 上传中途取消: 任务结束并写明可能不完整的文件, 设备上留 2 MiB (取消时第二块已在传, 等它完成后停止), 设备 13 - 14 ms 内应答下一个请求, 之后重传成功; 下载中途取消不留半个文件, 设备照常应答.

### P5.7 项目视图的设备节点 (D14, Q32 = 做)

- [x] (插件) `TreeStructureProvider` 在项目视图根部追加 "AutoJs6 设备" 节点 (只在有已连接或已记住的设备时; 设置可关), 子节点为每台设备的两个根 (工作目录, 外部存储), 目录懒加载并与 P5.1 共用目录缓存, 后台线程不直接请求设备 (缓存未命中时先显示 "加载中" 再异步刷新); 连接, 断开, 刷新时更新; 断开置灰; 双击按 Q30 = A 的方式打开 (下载副本); `contains` 支持在项目视图中选中与自动滚动. 识别根节点用 `parent.value is Project`, 不用内部 API.
- 验收: 平台测试 (`TestProjectTreeStructure`) 覆盖结构, 懒加载与 contains; 真机浏览与打开 (E3); 外观目检 (E4).
- 结果 (2026-11-19, `b6d14a9`): 包 `remotefs.projectview`: `DevicesTreeStructureProvider` (项目根由 `parent.value is Project` 识别, 内部 API 0), 节点 `DevicesGroupNode` / `DeviceMachineNode` / `DeviceRootNode` / `DeviceEntryNode` / `DevicePlaceholderNode` (与 P5.1 共用 `DeviceFileCache` 与排序, 文件类型图标, 断开置灰), `DeviceProjectViewRefresher` (只刷新设备节点), "Select In" 目标与 "Always Select Opened File" 的监听; 设置项 `showDevicesInProjectView` 与设置页的复选框 (共享的设置类与设置页各加一行, 附录 D). 位置, 懒加载与选中的规则见 T123 - T125. 平台测试 `DeviceProjectViewTest` 7 项 (`TestProjectTreeStructure` 对着假设备端): 无设备或关闭设置时不显示, 两个根与懒加载 (展开前 0 次列目录, "加载中", 拼音排序, 缓存共用, 列目录失败显示错误且不重复请求), `contains` / `canRepresent` 认出本地副本, 选中前列出上级文件夹, 断开置灰且不发请求. E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 设备节点排在项目文件夹与 External Libraries 之后, 设备下两个根; 展开外部存储与临时目录, 目录在前; 从项目视图打开设备文件 (下载副本), `contains` / `canRepresent` 认出副本所在的各级行; 断开后设备行置灰并保留已列出的内容. 外观在 E4 目检.

### P5.8 设备节点上的操作与文档 (D14, Q32 = 做)

- [x] (插件) 右键菜单复用 P5.3 - P5.5 的动作 (新建, 重命名, 删除, 复制路径, 在设备上运行, 上传到此目录, 下载), 从项目视图的本地目录拖放到设备节点上传; README 的 "与 VSCode 扩展的差异" 写明设备目录不进搜索与版本控制.
- 验收: 平台测试覆盖动作的可用性与数据键; 真机各做一次 (E3).
- 结果 (2026-11-19, `b6d14a9`): 右键菜单组 `AutoJs6.ProjectViewDeviceFiles` (复用设备文件区的全部动作, 只在选中设备行时显示), 动作从 `PlatformCoreDataKeys.SELECTED_ITEMS` 取选中的设备文件 (节点或其值); 设备文件夹与文件节点接受项目视图里本地文件与文件夹的拖放并上传 (P5.4 的规则, 先保存未保存的修改); 规则见 T126. README "与 VSCode 扩展的差异" 改写设备目录一行 (在工具窗口与项目视图中浏览, 本地副本, 不进搜索, 索引与版本控制; 原先占位的 "项目视图只接受本地目录" 已不成立), changelog 1.0.0 加一条功能, 十种语言都已写并生成. 平台测试 (`DeviceProjectViewTest`): 菜单组已加入 `ProjectViewPopupMenu`, 设备 / 混合 / 空选中时的可见性, 各动作 (新建, 重命名, 删除, 运行, 上传, 下载, 下载并打开为项目, 复制路径, 刷新) 的可用性与 `SELECTED_ITEMS` 数据键, 拖放 (`PsiFileNode` / `PsiDirectoryNode` 的本地路径, 放在文件夹与文件上的目标路径). E3 (2026-11-19, G8441, `RemoteFsRealDeviceE3Test`): 从项目视图的设备行执行新建文件, 新建文件夹, 重命名, 复制路径, 在设备上运行 (日志行到达), 删除 (确认) 各一次; 项目视图里的本地文件夹拖放到设备文件夹后上传, 子目录一并上传; 从设备行下载到本地成功.

## P6 增强与周边

状态: 完成 (7 / 7, 2026-11-20, jb-p6-extras). 各条彼此独立, 依赖 P2.1 / P2.2. 设备: P6.1 需要真机一台.

### P6.1 HTTP 命令桥 (T17)

- [x] (插件) `GET http://127.0.0.1:10347/exec?cmd=<命令>&path=<路径>`, 16 个 `cmd` 与 VSCode 扩展一致 (viewDocument, connect, disconnectAll, run, runOnDevice, stop, stopAll, rerun, save, saveToDevice, newUntitledFile, newProject, runProject, saveProject, showQrCode, rerunProject); 设置: 开关, 地址, 端口; 端口占用时通知.
- 验收: 平台测试覆盖路由与参数解析; 真机上用 curl 触发 run 生效 (E3).
- 结果 (2026-11-20, `784bd6e` / `990d655` / `091318d` / `ce00fe4`): `extras.http.AutoJs6HttpBridge` (应用级服务, 第一个项目打开时启动), 16 个 `cmd` 与扩展的 `DEVICE_TRIGGERABLE_COMMANDS` 同序 (`HttpCommand`), 行为见 T146; 设置页的开关, 地址, 端口 (P2.2 已有) 改动后立即重启监听; 端口被占用时通知并附 "打开设置". 平台测试 (`HttpCommandTest`, `HttpBridgeTest`): 参数解析 (`+` 与百分号编码, 重复参数, `file://` URI, 非法路径), 16 个命令到动作 id 的映射全部指向已注册的动作, 路由 (404, 响应正文), 文件与项目路径检查, `newProject` 的目标文件夹 (与 P4.2 的 `NewProjectAction.TARGET_DIR` 是同一个键), 未知命令通知, 端口占用通知, 设置改动后重启. E3 (2026-11-20, G8441, `HttpBridgeRealDeviceE3Test`, 第 16 轮 16 / 16, 测试修正 `ad54ea1`; 之前几轮的失败都在测试侧: 测试数据管理器不读命令桥的上下文组件, 测试在 EDT 上用 sleep 等待使经 `invokeLater` 执行的停止命令推迟到下一次等待, 慢设备上断开后 forward 稍后才移除; 测试的清理另外删除 `runProject` 在宿主 `cache/remote_project/` 下解包的项目缓存, 报告 `notes/jetbrains/jb-p6-extras-e3-report.md`): 用 curl 请求真实的命令桥, `run` 后设备日志出现脚本输出, `stopAll` 与 `stop` 让循环脚本停止, `rerun`, `save` (设备上的内容与本地一致), `runProject` (项目入口的输出到达), 未知命令与不存在的文件给出通知; 报告 `D:/idea-projects/.claude/boards/notes/jetbrains/jb-p6-extras-e3-report.md`.

### P6.2 默认快捷键 (D7, 附录 C)

- [x] (插件) 两段式快捷键 Ctrl+Alt+6 接字母 (附录 C 的建议表), 在 Windows, macOS, Linux 的默认键位下核对无冲突后定稿并更新附录 C; 所有动作都能在 Keymap 设置里重新绑定, 都能在 "查找动作" 里搜到.
- 验收: 脚本核对 `plugin.xml` 里的快捷键与附录 C 一致; 冲突核对结果写进本条.
- 结果 (2026-11-19, `784bd6e` / `990d655` / `ce00fe4`): 附录 C 定稿, 第一段按系统区分 (T145): Windows 与 Linux `Ctrl+Alt+6`, macOS `Ctrl+Cmd+6` (Q88 = B, 2026-11-20 改定, `b5a0621`; 此前按 A 先行时 Linux 用 `Ctrl+Alt+Shift+6`). 冲突核对 (IU 2024.2.6 与 2026.3 的 `$default`, `Mac OS X 10.5+`, `Mac OS X`, `Default for XWin` 以及 GNOME / KDE 键位): Windows 与 macOS 的第一段在各自键位中没有绑定, 也不是其他两段式快捷键的第一段; Linux 的 `Ctrl+Alt+6` 在 `Default for XWin` 中是 Show Coverage Data, 由插件在运行时接管 (T154, 不写入用户设置, 卸载时放回); 第二段在两段式前缀下不存在冲突. `ShortcutsTest` 从附录 C 读表, 断言附录 C 的 10 个动作 (含 P4.2 的三个项目动作) 在四个键位中的两段式快捷键与表一致, 第一段只属于本插件 (Linux 在接管后), 接管去掉并放回 Show Coverage Data 的 `Ctrl+Alt+6` 且只做一次, 每个动作都有可搜索的文字 (Find Action 与 Keymap 设置). P6.3 的两套 VSCode 键位方案继承 `$default` 与 `Mac OS X 10.5+`, 不受 Q88 影响.

### P6.3 VSCode 键位方案 (D7, T22)

- [x] (插件) 捆绑键位方案 `AutoJs6 (VSCode)` (Windows / Linux 与 macOS 各一份): F6 运行脚本, Ctrl+F6 停止当前脚本, Ctrl+Shift+F6 停止所有脚本, Alt+F6 运行项目, Ctrl+Alt+F6 建立设备连接, Ctrl+Alt+Shift+F6 断开所有连接, Alt+Shift+F6 查看在线文档; README 写明该方案下被覆盖的内置快捷键.
- 验收: 平台测试断言方案加载且 7 个键绑定到对应动作; 切换方案后 F6 运行脚本 (E4).
- 结果 (2026-11-19, `784bd6e` / `788767b`): 捆绑键位方案 `AutoJs6 (VSCode)` (继承 `$default`) 与 `AutoJs6 (VSCode, macOS)` (继承 `Mac OS X 10.5+`, 按扩展的 `mac` 键: 运行项目 `Cmd+F6`, 连接 `Ctrl+Cmd+F6`, 断开所有 `Ctrl+Cmd+Shift+F6`, 文档 `Cmd+Shift+F6`), 两段式快捷键在方案中保留; 被覆盖的内置快捷键见 T147, README "动作与快捷键" 写明 (十种语言). `ShortcutsTest`: 两个方案已加载, 7 个键绑定到对应动作且只绑定本插件的动作, 被覆盖的内置动作在方案中没有这些键. 切换方案后 F6 运行脚本留给 E4.

### P6.4 声明文件自动挂载 (D9, D17, T18)

- [x] (插件) JavaScript 可选依赖的配置文件; 判断 AutoJs6 项目; 优先使用项目 `node_modules/@sm003/autojs6-dts`; 否则解压内置压缩包并注册为 JS 库 (只对该项目生效); 设置里显示当前声明文件的来源与版本, 可检查并下载更新; 构建时把当时的 npm 版本打进插件.
- 验收: 平台测试 (带 JavaScript 插件的测试环境) 断言库已注册; WebStorm 或 IDEA 里新建项目后不装 npm 包也有 `auto`, `images` 等的补全 (E4); 没有 JavaScript 支持的 IDE 里插件正常加载且不报错 (Plugin Verifier + Android Studio 冒烟).
- 结果 (2026-11-20, `091318d` / `788767b` / `ad54ea1`): `autojs6-javascript.xml` 注册声明文件库 (T148) 与项目级设置页 `设置 > 工具 > AutoJs6 > 声明文件` (当前来源与版本, 本项目 自动 / 总是 / 从不, 插件副本的版本, 检查并下载更新); 存储与更新见 T149, 内置版本固定在 `gradle.properties` (Q89 已决 = A, 2026-11-20); 动作 `Tools > AutoJs6 > 在此项目中挂载 AutoJs6 声明文件`. README 与 Marketplace 描述 (plugin.xml) 写明隐私与网络 (T29: 不做遥测, 网络只有设备连接, mDNS 与确认后的下载; 命令桥默认只接受本机请求). 平台测试: `ProjectDeclarationsTest` (默认只挂 AutoJs6 项目, 三种选择与全局开关, 项目自带副本优先, 内置包只在需要时解压, 设置文字), `DeclarationsStoreTest` 等存储与更新测试, `DeclarationsJsTest` (带 JavaScript 插件: 库已注册, 根目录进入 JavaScript 解析范围, `auto.` 有补全), `DeclarationsWithoutJavaScriptTest` (新任务 `testWithoutJavaScript`, T153: 禁用 JavaScript 插件时插件正常加载, 不注册挂载相关的类与动作, Schema 仍生效). 不装 npm 包的补全与 Android Studio 冒烟留给 E4.

### P6.5 project.json 补全与校验 (D9, T19)

- [x] (插件) Schema 文件 (依据文档站 `api/projectConfig.md`), 经 JSON Schema 提供者只作用于 AutoJs6 项目的 `project.json`; 字段说明两种语言; 2024.2 (JSON 在平台内) 与 2024.3+ (独立模块) 都生效.
- 验收: 平台测试断言 Schema 匹配到 `project.json`; 写错字段类型时有错误提示 (E4).
- 结果 (2026-11-20, `091318d`): `resources/schemas/autojs6-project.schema.json` 与 `.zh_CN` 两份 draft-07 Schema (依据文档站 `api/projectConfig.md` 的全部字段, T151), `JsonSchemaProviderFactory` 只作用于 AutoJs6 项目的 `project.json`, 随插件界面语言切换. 平台测试 (`ProjectConfigSchemaTest`): Schema 匹配到 AutoJs6 项目的 `project.json`, 不匹配其他 json 与非 AutoJs6 项目, 两种语言字段一致 (只有 `$id` 不同), 切换语言后换用对应文件, 字段类型写错时报错; 无 JavaScript 插件时同样生效 (`DeclarationsWithoutJavaScriptTest`). 编辑器中的错误显示留给 E4.

### P6.6 杂项动作

- [x] (插件) 查看在线文档, 新建 AutoJs6 脚本文件 (对应扩展的 "新建文件"), 选择设备 (列出设备与操作), Tools > AutoJs6 菜单分组, 编辑器工具栏按钮 (对应扩展标题栏的 8 个按钮: 连接, 运行, 停止, 停止所有, 保存, 运行项目, 保存项目, 新建项目).
- 验收: 平台测试覆盖动作注册与可用性; 附录 A 的 F11 行全部对应到动作.
- 结果 (2026-11-19, `784bd6e`): 动作 `查看在线文档` (docs.autojs6.com, 按界面语言), `新建 AutoJs6 脚本文件` (JavaScript 草稿文件, 也在 `File > New`), `选择设备...` (列出已连接的设备与可用操作, 无设备时提供连接); `Tools > AutoJs6` 菜单分组; 脚本编辑器的浮动工具栏 (`EditorContextBarMenu`) 提供扩展标题栏的 8 个按钮 (连接, 运行, 停止, 停止所有, 保存, 运行项目, 保存项目, 新建项目, 项目动作按 id 引用 P4 的动作). 附录 A 的 F11 行全部对应到动作. 平台测试 (`ExtrasActionsTest`): 动作注册, 分组, 可用性, 工具栏只在 AutoJs6 脚本编辑器中出现, 8 个按钮的 id 全部已注册.

### P6.7 国际化收尾 (D8, T16)

- [x] (插件) 全部用户可见文案走 bundle (英文与简体中文), 语言设置 (auto / en / zh-cn) 生效, 检查脚本 (两种语言键一致, 没有硬编码文案, ASCII 标点).
- 验收: 检查脚本通过; 切换语言设置后界面文案随之改变 (E4).
- 结果 (2026-11-20, `091318d`): 国际化检查 `I18nConventionsTest` (规则见 T152) 覆盖全部包并随 `check` 运行, 与 `BundleConventionsTest` (键一致, ASCII 标点, T91 的格式约定) 一起通过. 修正他人代码只为让检查通过: 删除 P0 遗留未使用的键 `common.plugin.name` 与 `common.host.required`, 并相应调整 P0 的 `PluginLoadingTest` / `BundleConventionsTest` 断言. 语言设置 (auto / en / zh-cn) 由 P2.2 实现, 切换后界面文案随之改变留给 E4.

## P7 宿主配套

状态: 完成. P7.1 - P7.3 (2026-11-18, 子会话 jb-p7-host); P7.4 (2026-11-19, 子会话 jb-p7-lifecycle, Q31 = A). 仓库: 宿主 `D:/idea-projects/AutoJs6` (共享工作区, 只提交自己的文件, 不推送), `D:/idea-projects/AutoJs6-VSCode-Extension` (P7.3). 设备: 真机一台. 先读 `notes/jetbrains/research-01` 的 "宿主侧只认 VSCode 的地方".

### P7.1 握手身份字段 (D10, T5, 附录 B)

- [x] (宿主) `pluginclient`: 解析 hello 的 `client`, `clientVersion`, `ide`; 没有 `client` 视为 `vscode`; 按客户端类型校验最低版本 (`version.properties` 新增 `JETBRAINS_PLUGIN_REQUIRED_VERSION`, 初值 1.0.0; 未知类型只要求协议版本); 连接对象保存客户端类型供界面使用; 单测.
- 验收: JVM 单测覆盖三种 hello (无 client, vscode, jetbrains) 与版本过低; 真机: 用最小客户端脚本以 `client: "jetbrains"` 握手成功 (E3).
- 结果 (2026-11-18, 宿主 1b693bb17, 均未推送): 新类 `pluginclient/DevClientIdentity` 解析 hello 的 `client` / `clientVersion` / `ide` 并按连接保存 (`JsonSocket.peerIdentity`); 缺省或 `vscode` 比较 `extensionVersion >= VSCODE_EXT_REQUIRED_VERSION` (1.0.13, 未改), `jetbrains` 比较 `clientVersion >= JETBRAINS_PLUGIN_REQUIRED_VERSION` (`version.properties` 新增, 1.0.0, 经 `BuildConfig` 读取), 其他类型只要求 `protocolVersion >= 2`; 校验只在客户端模式 (T50). E1: `DevClientIdentityTest` 9 项通过 (无 client, vscode, jetbrains 有无 ide, 版本过低或缺省, 其他类型按协议版本, 字段格式错误, 超长名称, BuildConfig 取值). E3: 见 P7.2 的结果.

### P7.2 文案与界面通用化 (D10)

- [x] (宿主) 约 12 条写死 VSCode 的字符串改为带客户端名称参数或中性表述 (11 个 values 目录全部写全); 客户端 / 服务端管理器对话框显示客户端类型与 IDE 名称 (JetBrains 用独立图标); 关于或设置页里 VSCode 插件的最低版本与项目地址旁增加 JetBrains 插件的对应条目; changelog 十种语言.
- 验收: `ApplicationTextPunctuationTest` 与翻译检查通过; 真机上以两种客户端身份连接, 提示与管理器显示正确 (E3 + 截图).
- 结果 (2026-11-18, 宿主 1b693bb17 + ebdd75d20, 均未推送): 14 条字符串 11 个目录写全 (T52, T54), 握手被拒的说明按类型二选一 (T51); 服务端模式的连接 / 断开提示, 客户端模式的等待确认提示, 解压项目失败的回报都带客户端名称 (`ide`, 否则类型名); 客户端模式管理器增加 "客户端" 与 "客户端版本" 两行, 服务端模式的行标题为 "<客户端> - <主机> [平台]", JetBrains IDE 用独立图标 `drawable/ic_jetbrains_ide_black_48dp.xml` (方块镂空 `</>` 与下划线, 不是 JetBrains 商标); 宿主没有关于页或设置页的最低版本条目, 最低版本与项目地址只出现在客户端模式握手被拒的对话框里, JetBrains 的对应条目加在那里 (仓库地址 `url_github_autojs6_jetbrains_plugin_repo`); changelog 6.8.1 一条十种语言 (improvement, 紧跟 "VSCode 解压失败原因" 那条) 并生成. E1: `check_translations.py` CHANGELOG_TRANSLATIONS_OK, `generate_markdown.py --check` MARKDOWN_OK (22 个生成文件); 宿主没有 `ApplicationTextPunctuationTest`, 用脚本按 `COMMON_AGENTS.md` 的标点规则检查 187 条字符串值与 10 条 changelog, 0 问题; `:app:assembleAppDebug` 成功. E3: XQ-AT72 (QV710AF65F, Android 12, en-US, 本构建 6642 debug, USB; 服务端模式经 `adb forward`, 客户端模式经 `adb reverse`), `py -3.12 -I -u tools/jetbrains-p7/dev_client_identity_check.py -s QV710AF65F` 14 / 14 PASS: 两种身份同时连服务端模式, 管理器两行图标与版本正确, JetBrains `bye(user)` 后 VSCode 连接不受影响, 客户端模式 JetBrains 1.0.0 先 `pending` 后连上, `clientVersion` 0.9.0 与 VSCode `extensionVersion` 1.0.12 各自按类型被拒, VSCode 1.3.0 照常连上. 证据 `AutoJs6/docs/dev/evidence/jetbrains-p7-client-identity-20261118.md`, 截图 9 张在 `notes/jetbrains/p7-evidence/`.

### P7.3 协议文档与扩展握手

- [x] (VSCode 扩展) `protocol.md` 第 3 节增补 `client` / `clientVersion` / `ide` 字段与兼容规则 (附录 B); 扩展的 hello 增加 `client: "vscode"` 与 `clientVersion` (随扩展下一个版本带出, 不单独发版), `npm test` 更新.
- 验收: `npm test` 通过; 文档与附录 B 一致. 与 3-Probe 的 P5 (同一仓库) 错开进行.
- 结果 (2026-11-18, VSCode 扩展 1037732, 未推送, 未升版本, 未打包): `protocol.md` 第 3 节的 hello 示例与版本校验说明增补 `client` / `clientVersion` / `ide`, 新增 3.2 节 "客户端身份" (字段表, 按类型的校验表, 显示规则, 6.8.0 及更早的兼容, 服务端模式不校验, JetBrains 插件 hello 示例), 3.1 的等待确认提示与第 9 节示例同步; 扩展的 hello 增加 `client: "vscode"` 与 `clientVersion` (随 1.3.0 带出, T53); `npm test` 78 / 78 连续 3 次; 顺带修了配对测试 3 处原有的时序抖动 (attach 后先等 hello 到达再断言; 改前 HEAD 8 次失败 3 次); 发行历史 v1.3.0 十种语言一条并生成 (`generate_markdown --check` OK, `.python/tests` 13 项 OK). 与 3-Probe 的 P5 无冲突 (提交时扩展工作区只有本卡片的改动).

### P7.4 脚本生命周期事件 (Q31 = A)

- [x] (宿主) 按 Q31 = A: 在开发连接上回报由 IDE 启动的脚本的开始与结束 (帧格式按 P0.5 的草案: `script.lifecycle` feature, `type: "script"`, `event: started / ended`, `id`, `command`, `executionId`, `reason`), 写进 `protocol.md`, changelog 十种语言.
- 验收: JVM 单测 + 真机: 运行一个 3 秒后结束的脚本, IDE 侧会话随之结束 (E3).
- 结果 (2026-11-19, 宿主 288e6a8bf + 77da502ec, VSCode 扩展 c56b54a, 均未推送): Q31 = A. 宿主新增 feature `script.lifecycle` (hello 与 `sys.info` 声明); 对端也声明时, 由该连接的 `run` / `rerun` / `run_project` 命令与 `script.run` 请求启动的脚本以 `script` 帧报告: 每个执行恰好一条 `started` (在 `onStart`, 即 TypeScript 编译与引擎创建之后) 与一条 `ended` (`reason` success / error / stopped, `error` 一行摘要, `durationMs`), 字段 `id` (原样回传), `command`, `executionId`, `name`, `ts`; 没有得到执行的启动只发一条 `executionId: null` 的 `ended` (T81); rerun 先报旧的结束 (T83); `stopAll` 每个脚本一条; 断开不补发; 新请求 `script.list` 与重连后的接管 (T80); `script.run` 结果附带 `executionId` (T84). 实现: 新类 `pluginclient/RemoteScriptLifecycle` (全局 `ScriptExecutionListener` 在第一个登记的启动时注册一次; 记录只存数值并弱引用连接, 执行结束即删, 连接关闭时去掉连接; 启动进行期间暂存尚未认领的执行的事件以处理短脚本的竞态), 响应处理器按来源连接路由, `run_project` 改用返回执行的 `ProjectLauncher.launch(service, prepare)` 重载 (`ProjectLauncher` 未改); 不声明的连接不登记, 行为不变. 文档: protocol.md 第 12 节 "脚本生命周期" (启用, 事件, 规则, `script.list`, 兼容) 与第 3 / 4 / 6 节的引用; 宿主 changelog 6.8.1 十语言一条 (improvement, 紧跟 JetBrains 识别那条), 扩展发行历史 v1.3.0 十语言一条. E1: `RemoteScriptLifecycleTest` 17 项 (开始 / 成功 / 出错 / 停止, rerun 的两种顺序, 先结束后登记与先开始后登记的竞态, 开始前失败, 其他执行不报告, 只发给声明了 feature 且启动它的连接, 监听器只注册一次, 连接关闭, `script.list` 与接管, 没有执行的启动, 永不运行的执行, `stopAll`, 原因与摘要) 与回归 `RemoteScriptExecutionsTest` 5, `DevClientIdentityTest` 9, `StaticReferenceGuardTest` 9 (白名单不变) 全部通过; `check_translations.py` CHANGELOG_TRANSLATIONS_OK, 宿主与扩展 `generate_markdown.py --check` MARKDOWN_OK, 20 条新 changelog 标点 0 问题; `:app:assembleAppDebug` 成功. E3: XQ-AT72 (QV710AF65F, Android 12, 本构建 6642 debug, 服务端模式经 `adb forward`), `py -3.12 -I -u tools/jetbrains-p7/dev_script_lifecycle_check.py -s QV710AF65F` 两轮全部通过 (27 / 27; 临时装 TypeScript Engine 0.7.1 后 28 / 28): 3 秒脚本 `started` / `ended (success)` 且 durationMs 3015, `executionId` 等于脚本里的 `engines.myEngine().id`; 出错的脚本 `ended (error)` 带摘要; `stop` 为 `stopped`; `rerun` 为 "旧 started, 旧 ended (stopped), 新 started (rerun), 新 ended", 旧执行无迟到事件; 立即结束的脚本得到完整一对; `.ts` 脚本的 `started` 在编译之后 (命令到 `started` 1875 ms), 未装编译器插件时为同一时刻的 `started` + `ended (error)`; Node.js 脚本的插件运行时启动计入执行时长; 不声明的连接收不到 `script` 帧, 其脚本也不报告给他人; `script.list` 的 `own`, `stopAll` 每个脚本一条, `script.run` 与 `run_project` 的事件, 重连后接管仍在运行的脚本且不补发已结束的. 证据 `AutoJs6/docs/dev/evidence/jetbrains-p7-script-lifecycle-20261119.md`. 插件侧 (P3.3) 以 protocol.md 第 12 节为准; P1 的帧模型加 `script` 事件类型由 P3.3 的卡片做 (Q31 的落实, 不新增条目).

## P8 验证, 文档, 发布 1.0.0

状态: 能做的部分已完成 (2026-11-20, jb-p8-release, `6689950`); 2026-11-22 E4 清单的自动化部分完成 (jb-e4-guide, T189), P8.1 勾选; 2026-11-23 E4 手测完成 (T204 - T208). 其余 5 条未勾选, 各条下的进度行写明剩余事项与在等什么 (命令行 1.2.0, 证书, 发布操作). 设备: 6.8.0 一轮用临时 AVD 装公开包 (没有真机装 6.8.0, T182), 含 P7 的一轮用 XQ-DQ72 装宿主 HEAD (测完装回原包), 双设备的第二台是 XQ-AT72. 2026-11-23 发布收尾 (jb-release-prep, Q98 = 先发布): 依赖命令行 1.2.0 的三处移到 P10, P8.2 - P8.5 与 P8.6 第一项勾选; 剩 P8.6 第二项 (维护者的发布操作). 2026-11-26 (jb-release-guide): 1.0.0 发布, P8.6 第二项勾选, P8 完成 (6 / 6).

### P8.1 兼容性校验

- [x] (插件) Plugin Verifier 对 242 至当时最新的全部大版本无 compatibility problems; 内部 API 与实验性 API 的用法清单及理由入库 `docs/api-usage.md`; 冒烟清单 (E4): IDEA 最新版, WebStorm 最新版, Android Studio 最新稳定版, PyCharm, 以及 2024.2 的任一 IDE, 各自安装, 连接, 运行, 看日志.
- 进度 (2026-11-20, `6689950`, jb-p8-release): `docs/api-usage.md` (实验性 `ProjectCloseListener` 3 处, 弃用 4 种用法, 逐版本表) 与校验报告 `docs/evidence/verify-2026-11-20.md`: 242 至 261 六个版本 Compatible; 262 Compatible (3 处弃用); 263 Compatible (4 处弃用; 262 与 263 在 `6689950` 上分段补跑). 全矩阵 (8 个版本并行) 两次都在 6 / 8 之后中止: Plugin Verifier 的缓存 `~/.pluginVerifier` 涨到约 15 GB, 先写满工作机的 C 盘, 再让本机 C 盘只剩约 4.8 GB, 被负责构建队列的会话结束; 改为缓存放构建目录, 全矩阵可分段, 工作流分 4 组 (T187), 262 / 263 经维护者同意后分段补跑. 五款 IDE 冒烟清单在看板笔记 `jb-p8-release-e4-checklist.md` 第 2 节. 剩: 五款 IDE 冒烟 (等维护者).
- 结果 (2026-11-22, `be10d89`, jb-e4-guide): 五款 IDE 冒烟改由 E4 界面自动化 `SmokeUiTest` 完成 (T189, 维护者在批次 8 要求 "尽量减少用户操作, 优先自动化"): IntelliJ IDEA 2026.3 (IU-263.7307.200), WebStorm 2026.3, PyCharm 2026.3.0.1, Android Studio Rabbit 2 2026.2.2 Patch 2, IntelliJ IDEA 2024.2.6 各自从解压目录启动, 装 `buildPlugin` 的 zip, 经 `Connect to Device (ADB)` 连接小米平板 (6.8.1 开发版), 运行脚本, `AutoJs6 Log` 有行, Stop All, Disconnect All, 无 IDE 错误报告与插件 WARN, 都是 10 PASS. Android Studio 关闭时进程以 0xC0000409 退出, 不装插件时同样如此, 是 IDE 自身的问题. 报告 `docs/evidence/e4-2026-11-22.md` 第 3 节.
- 结果 (2026-11-23, jb-release-prep): 发布前对最终包复核 (T212): E4 修复 (T190 - T208), Q97 = B (T209) 与发布收尾的文案 (T211) 之后的包 (`d17dd85`, 4800822 字节) 在本机按大版本分 8 段校验, 242 至 263 全部 Compatible, 用法与 2026-11-20 相同; 本机 `build` 与 `buildPlugin` 通过; 界面自动化复跑 `SmokeUiTest` 12 PASS, `CompanionUiTest` 8.7 通过 (8.8 缺 6.8.0 设备, 预期失败, 见报告); 报告 `docs/evidence/verify-2026-11-23.md`.
- 验收: 校验报告入库 `docs/evidence/`; 冒烟清单由维护者逐项确认.

### P8.2 真机端到端

- [x] (插件) 矩阵: 连接方式 (设备连入局域网, 二维码, IDE 连设备局域网含发现, ADB) x 功能组 (运行与日志, 保存, 项目同步与拉取, 远程文件); 宿主 6.8.0 与含 P7 的开发版各一轮; 伴生包三个动作 (检查, 演练与部署含加密设置, 制作后检查) 在 6.8.1+ 的开发版上一轮, 并确认 6.8.0 的设备部署失败时提示升级 (P9); 两台设备时下拉框语义; 心跳断线重连, 显式断开不重连, 屏幕旋转与语言切换不断日志 (方法照 VSCode 扩展 roadmap 第 8 节).
- 进度 (2026-11-20, `6689950`, jb-p8-release): `e2e/DeviceMatrixE3Test` (T181), 报告 `docs/evidence/device-matrix-2026-11-20.md`. 宿主 6.8.0 一轮 (临时 AVD, 公开包 6640): 54 PASS, 1 SKIP (模拟器没有组播发现). 含 P7 的一轮 (XQ-DQ72 装宿主 HEAD 6642, 双设备加 XQ-AT72 6641): 四种连接方式 x 四个功能组, 真实 mDNS 发现, 心跳超时 (SIGSTOP) 与关 Wi-Fi 后重连, 旋转 / 夜间模式 / 应用语言切换不断日志, 双设备下拉框语义全部通过; run A 的 4 项失败已查明并修正 (测试 IDE 的插件版本是 `unknown` 被含 P7.1 的宿主拒绝, T188; 真机关 Wi-Fi 时 Android 重置套接字; 双设备检查早于监听器), 复跑通过. 本机的局域网入站不通, 真机客户端模式经 `adb reverse` 测. 伴生包一轮 (命令行 1.1.0 的退化路径): 68 PASS, 6.8.0 部署失败时提示升级. 剩: 制作的插件列表与按设备进度两格等命令行 1.2.0; 真实扫码, 手机上的确认, 入站放行时的局域网客户端模式, 设置页切换语言等 E4 (等维护者).
- E4 进度 (2026-11-22, `be10d89`, jb-e4-guide): 清单第 3 - 8 节由界面自动化在 IntelliJ IDEA 2026.3 上核对 (T189; 平板 6.8.1 开发版 + G8441 公开版 6.8.0): 连接与运行 47 PASS, 项目 20 PASS, 远程文件 40 PASS, 增强与周边 18 PASS 4 SKIP (Windows 上没有 Linux 键位方案), 伴生包 13 PASS (含 6.8.0 设备演练失败时提示升级); 发现并修复 14 处缺陷 (T190 - T203), 待决 Q96 / Q97. 剩 (等维护者, 手测清单 `jb-e4-guide-manual-checklist.md` 第 2 批): 真实扫码, 手机上的配对确认, 放行入站端口后的局域网客户端模式, 宿主设置页切换语言, 加密包的口令框; 3.1 (Q61 下载 adb) 等维护者定时机. 命令行 1.2.0 的两格同上.
- E4 手测 (2026-11-23, `590a767`, jb-e4-guide): 手测第 2 批由维护者在小米平板上做完: 真实扫码, 手机上的配对确认, 放行入站端口后的局域网客户端模式 (允许并信任, 再连不问), 宿主切换语言时日志不断, 加密包的口令框 (不回显, 取消不部署, 留空跳过加密部分并在汇总写明) 全部通过; 3.1 下载 adb 通过 (全机 adb 服务没有重启); 7.5 改为在 Windows 上自动化 (T208, ExtrasUiTest 23 PASS); 修复 F15 - F18 (T204 - T207). 报告 `docs/evidence/e4-2026-11-22.md` 第 8 节. 剩: 命令行 1.2.0 的两格 (制作的插件列表, 按设备进度).
- 结果 (2026-11-23, jb-release-prep): 按 Q98 = 先发布, 命令行 1.2.0 的两格 (制作的插件列表, 按设备进度) 移到 P10.3, 不属 1.0.0. 1.0.0 的矩阵已全部通过或登记原因: 四种连接方式 x 四个功能组 (6.8.0 与含 P7 的开发版各一轮, 模拟器没有组播发现的 1 项 SKIP 已登记), 伴生包三个动作在命令行 1.1.0 路径上的一轮与 6.8.0 的升级提示, 双设备下拉框, 心跳断线重连与显式断开, 旋转与语言切换不断日志, 以及 E4 的真实扫码, 手机上的确认与局域网客户端模式 (报告 `docs/evidence/device-matrix-2026-11-20.md`, `docs/evidence/e4-2026-11-22.md`); 勾选.
- 验收: 矩阵全部通过或逐项登记原因; 报告入库 `docs/evidence/`.

### P8.3 对齐表定稿

- [x] (插件) 附录 A 每一行 (含 F13 伴生包) 标注实现位置与验证结果; 与 VSCode 扩展的差异清单 (不移植的 v1 兼容, 设备目录进工作区的替代做法, 快捷键, adb 来源, 伴生包需要另装命令行与 Node.js) 写进 README.
- 进度 (2026-11-20, `6689950`, jb-p8-release): 附录 A 每一行已标注实现位置与验证结果, F13 注明 P9.5 / P9.6 为命令行 1.1.0 的退化路径; README 差异清单十种语言 (T184). 剩: F13 行的终稿等命令行 1.2.0.
- E4 进度 (2026-11-22, `be10d89`, jb-e4-guide): 本条没有 E4 项; E4 修复的 14 处缺陷 (T190 - T203) 都在附录 A 已标注的实现位置内, 标注不变. 剩: 同上.
- E4 手测 (2026-11-23, `590a767`, jb-e4-guide): 手测中修复的 F15 - F18 (T204 - T207) 都在附录 A 已标注的实现位置内, 标注不变. 剩: F13 行的终稿等命令行 1.2.0.
- 结果 (2026-11-23, jb-release-prep): F13 行按 1.0.0 的范围定稿 (P9.5 / P9.6 是命令行 1.1.0 的路径, 已验证; 插件列表与按设备进度属 P10, 该行的终稿在 P10.4); README 差异一节十种语言写明 "1.0.0 手动输入插件名, 部署不按设备显示进度, 两项计划在以后的版本" (T211); 附录 A 没有未标注的行, 勾选.
- 验收: 附录 A 没有未标注的行.

### P8.4 文档

- [x] (插件) README 十种语言定稿 (安装, 功能, 使用, 动作与快捷键, 设置, 伴生包, 差异, 隐私与网络说明, 更新日志); `plugin.xml` 的描述 (英文为主, 附中文); Marketplace 页面用的截图 (维护者截取或确认); 文档站 `api/projectConfig.md` 等提到 VSCode 插件的地方补充 JetBrains 插件 (按文档站已有语言集合).
- 进度 (2026-11-20, `6689950`, jb-p8-release): README 十种语言定稿 (伴生包一节保持现状), `plugin.xml` 的描述 (英文在前, 附中文), Marketplace 截图清单 (E4 清单第 10 节), 文档站 `af535c7f` (只本地, HTML 未重新生成, T185); `generate_markdown.py --check` 通过. 剩: README 伴生包一节的终稿等命令行 1.2.0; 截图由维护者截取.
- E4 进度 (2026-11-22, `be10d89`, jb-e4-guide): Marketplace 截图改由界面自动化截取 (`ScreenshotsUiTest`, 清单第 10 节的 8 个场景 9 张, 英文, 亮色与暗色各一套, 每张 1500 x 950, 设备序列号与二维码文本已遮盖), 候选在看板笔记 `e4-screenshots/`; 第 9 节中文界面另跑一遍 (见报告第 4 节). 剩: 维护者挑选截图 (手测清单第 1 批); README 伴生包一节同上.
- E4 手测 (2026-11-23, `590a767`, jb-e4-guide): 维护者选定暗色全部 9 张; 首拍的侧边栏 `AutoJs6` / `AutoJs6 Log` 按钮只有黑点 (F18, T207), 修复后亮 / 暗两套重拍 (各 17 PASS) 并替换候选, 上架用 `e4-screenshots/dark`. 剩: README 伴生包一节的终稿等命令行 1.2.0.
- 结果 (2026-11-23, jb-release-prep): README 十种语言的伴生包一节按 1.0.0 定稿 (去掉 "需要 `autojs6-companion` 1.2.0" 的括注, 差异一节写明两项计划在以后的版本, `3a3d009`), 制作对话框的说明文字同样改 (`d17dd85`), 文档站 `companionPack` 的限制一条, changelog 十种语言与 progress 同步改写 (`9fd3290a`, 只本地) (T211); `plugin.xml` 的描述没有对 1.0.0 不准确的说法 (首句英文, 无禁用词), 不改; Marketplace 截图: 维护者选定的暗色 9 张入库 `docs/marketplace/` (T213, Q99 按推荐先行), 顺序与说明文字在 `docs/releasing.md`; `generate_markdown.py --check` 与 `.python/tests` 通过; 勾选.
- 验收: 生成脚本的检查模式通过; 描述符合 Marketplace 的格式要求 (首句英文, 无禁用词).

### P8.5 发布流程 (D12)

- [x] (插件) `release.yml`: tag 触发, 全矩阵校验, `signPlugin`, `publishPlugin`, GitHub Release 附签名 zip; `docs/releasing.md` 写明签名证书与令牌的准备方法及所需的仓库 secrets; 本地构建的 zip 从磁盘安装验证.
- 进度 (2026-11-20, `6689950`, jb-p8-release): `release.yml` (T183; 全矩阵分 4 组, T187) 与 `docs/releasing.md`; 本地 `buildPlugin` 通过 (`6689950`, 与 `build` 和日常 `verifyPlugin` 一起, `autojs6-jetbrains-plugin-1.0.0.zip` 4786038 字节). 剩: 从磁盘安装验证 (E4 清单第 1 节, 等维护者); 没有证书, `signPlugin` 未跑 (等维护者准备证书).
- E4 进度 (2026-11-22, `be10d89`, jb-e4-guide): 含 F1 - F14 修复的 `buildPlugin` zip 已由五款 IDE 的冒烟与第 3 - 10 节的自动化装用 (插件名 AutoJs6, 1.0.0, 厂商 SuperMonster003, 启用); 真实的 "Install Plugin from Disk", 停用 / 启用与卸载重装后设置保留 (清单 1.1, 1.2) 在手测清单第 1 批, 由 jb-e4-guide 启动干净的 IDEA 2026.3 后维护者操作. 剩: 1.1 / 1.2 手测; `signPlugin` 同上.
- E4 手测 (2026-11-23, `590a767`, jb-e4-guide): 维护者在干净的 IntelliJ IDEA 2026.3 里从磁盘安装 zip, 停用 / 启用, 卸载重装后设置保留, 都通过 (清单 1.1, 1.2); 含 F15 - F18 修复的 `buildPlugin` 本地通过. 剩: `signPlugin` 等维护者准备证书.
- 结果 (2026-11-23, jb-release-prep): 最终代码上本地 `build` 与 `buildPlugin` 通过 (见 P8.1 的 2026-11-23 结果行, T212); 从磁盘安装已由维护者在 E4 确认; `docs/releasing.md` 按 1.0.0 的实际步骤更新 (T214). 签名证书在发布操作时才有: `signPlugin` 与 `verifyPluginSignature` 由 Release 工作流在发布时首次运行 (手动运行 Release, `docs/releasing.md` 第 5 节第 5 步), 在此注明后勾选.
- 验收: 本地 `buildPlugin` 与 (有证书时) `signPlugin` 通过; 文档完整.

### P8.6 发布 1.0.0 与交接 (T31, T32)

- [x] (插件) changelog 定稿, 版本号 1.0.0; 给 3-Probe P9 的接入说明 `docs/debug-integration.md` (请求通道, features, 设备选择服务, 可选依赖配置文件的位置).
- [x] 维护者操作: GitHub 建仓与推送, Marketplace 厂商注册, 首次手动上传并等待审核, 打 tag 发布 GitHub Release.
- 进度 (2026-11-20, `6689950`, jb-p8-release): 第一项: 版本号 1.0.0, changelog 十种语言 (`released_date` 先写 2026/11/20, T186), 接入说明 `docs/debug-integration.md`; 剩 P9.5 / P9.6 的 changelog 句子 (等命令行 1.2.0 的补齐卡片). 第二项是维护者操作, 未动.
- 结果 (2026-11-23, jb-release-prep): 第一项: changelog 1.0.0 十种语言定稿 (P9.5 / P9.6 的句子不再等补齐: 1.0.0 的条目只写现在能做的, 补齐的条目随 P10.4 写进新版本); `released_date` (现写 2026/11/20) 留到发布当天 (首次上传 Marketplace 的那天) 改为发布日期并重新生成 (`docs/releasing.md` 第 5 节第 4 步); 勾选. 第二项是维护者操作, 不勾; 分工与命令见交接清单 `D:/idea-projects/.claude/boards/notes/jetbrains/jb-release-prep-handoff.md`.
- 结果 (2026-11-26, jb-release-guide, `c131f4f` / `6f0a185` / `69756e2` / `7798c5d` / `5bbb177`): 第二项: 维护者建仓 (公开), 注册厂商, 生成证书与令牌并在仓库填好四个 secrets 与变量 `MARKETPLACE_PUBLISH=false`; 推送前检查后改写历史去掉一处个人路径 (`c131f4f`), 经维护者逐次同意推送 master (c131f4f, 之后到 `5bbb177` 分四次推送), CI 通过; `released_date` 改为 2026/11/26 (`6f0a185`); 只由 tag 与手动触发的 Release 工作流在新仓库里没有登记, 改一行后登记 (`69756e2`); 第一次手动运行 Release 的 `verifyPluginSignature` 找不到签名包, 改为接 `signPlugin` 的输出 (`7798c5d`); 首次上传因与第三方插件 "AutoJs6" 重名被拒, 按 Q100 改为 `AutoJs6 Official` (`5bbb177`); 手动运行 Release 45778461581 通过, 签名包在 IntelliJ IDEA 2026.3 + 小米平板 968e9f18 上 `SmokeUiTest` 11 PASS 0 FAIL; 维护者上传并提交审核, 当天审核通过并公开 (插件页 https://plugins.jetbrains.com/plugin/36490-autojs6-official), 维护者确认 IDE 插件市场里能搜到; 经维护者同意打 tag `v1.0.0` (= `5bbb177`), 工作流 45850676427 全部通过并跳过上传, GitHub Release v1.0.0 (https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/releases/tag/v1.0.0) 附签名 zip 与 `SHA256SUMS`, zip 与上传的逐字节相同 (T215); 经同意删除变量 `MARKETPLACE_PUBLISH`; 勾选. 过程记录在看板笔记 `jb-release-guide-progress.md`.
- 验收: 接入说明入库; 发布后在 IDE 的插件市场里能搜到 `AutoJs6 Official` (原写 `AutoJs6`, Q100) (维护者确认).

## P9 伴生包命令 (Q33)

状态: P9.1 - P9.4, P9.7 已完成 (2026-11-20, `56452b5`, jb-p9-companion); P9.5 / P9.6 的命令行 1.1.0 退化路径已完成, 插件列表与按设备进度条等命令行 1.2.0 (companion 主题) 后补齐, 两条暂不勾选. 2026-11-23 (jb-release-prep, Q98 = 先发布): 插件列表与按设备进度条移到 P10.1 / P10.2 (后续版本), P9.5 / P9.6 改写为命令行 1.1.0 的路径后勾选, P9 完成 (7 / 7). 来源: 维护者 2026-11-18 拍板 Q33 (伴生包三条命令进 1.0.0, 三条都做). 编号在 P8 之后, 但要在 P8 (验证与发布) 之前完成; 依赖 P2.2 (设置页) 与 P2.4 (ADB), 与 P3 - P6 互不依赖, 可与 P4 / P6 并行. 前提: 设备上的部署需要 AutoJs6 6.8.1+ (与 VSCode 扩展 1.3.0 的说明一致), 电脑上需要 Node.js 22+ 与命令行 `autojs6-companion` >= 1.1.0 (npm); 本插件其余功能仍只依赖已公开的 6.8.0. 设备: P9.6 只用自建模拟器 (用完即关), 真机一轮在 P8.2. 先读宿主 `docs/companion/ide-integration.md` 第 3, 4 节 (三张选项表与 JetBrains 对接点), 命令行仓库 `D:/idea-projects/AutoJs6-Companion-CLI` (只读) 的 `README.md`, `docs/library.md` 与 `src/cli/main.ts` 的 USAGE. 接法与约定见 T45 - T47; Q34 (制作的插件列表来源) 已决 = A, Q35 (按设备的进度条) 已决 = B (非推荐项): 两者都依赖命令行 1.2.0 的只增改动 (companion 主题, 见第 6.2 节).

### P9.1 命令行的定位, 版本核对与子进程封装 (T45)

- [x] (插件) 应用级服务 `CompanionCli` (`plugin` 模块新包 `companion`, 配置写进新的 `autojs6-companion.xml`): 定位顺序为设置里的路径 (`autojs6-companion` 可执行文件, Windows 上是 npm 生成的 `.cmd`; 或 Node.js 可执行文件 + 包目录, 运行 `<node> <包目录>/dist/cli.js`), 其次 PATH; `--version` 核对 >= 1.1.0 (1.x 只增不改), 结果缓存到设置变更为止; 找不到, 无法执行或版本过低时发通知 (英文 / 简体中文), 提示安装 Node.js 22 与 `npm install -g autojs6-companion`, 带 "打开设置". 子进程用 `GeneralCommandLine` + 进程处理器: 一律加 `--json`, stdout 收集后用 Gson 解析为报告对象 (未知字段忽略), stderr 逐行回调, 退出码按命令行的表映射为结果类别 (0 完成, 1 检查未通过, 2 用法, 3 文件不可读, 10 - 15 adb 与设备, 20 索引不可达, 21 下载失败, 30 某台设备部署失败, 31 留有未完成的项). `--adb` 取 P2.4 解析出的 adb (含 D11 下载的副本). 设置页 (P2.2) 增加 "伴生包命令行" 一组: 路径, "检测" 按钮显示找到的位置与版本.
- 验收: 单测用假的命令行可执行文件 (测试资源里的脚本, 按参数回放预置的 JSON, stderr 行与退出码) 覆盖定位顺序, 版本过低, 无法执行, JSON 解析, 全部退出码的映射, stderr 逐行回调与环境变量传递; 平台测试覆盖设置项的持久化. 不需要设备.
- 结果 (2026-11-20, `56452b5`): 包 `companion`, 配置 `autojs6-companion.xml`. `CompanionLocator` 先按设置 (可执行文件, npm 的 `.cmd`, 包目录或 `dist/cli.js`, 后两者配 Node.js 路径) 再按 PATH 定位; 应用级 `CompanionCli` 缓存启动方式与版本, 到两项设置或 PATH 变化为止, 并持有整个 IDE 唯一的伴生包任务名额 (T164). `CompanionRunner` 用 `GeneralCommandLine` 起子进程 (UTF-8, `NO_COLOR=1`, 继承来的口令变量一律去掉), stdout 收集后由 Gson 解析 (未知字段忽略), stderr 逐行回调, 退出码映射为 `CompanionExit` (另含 70 内部错误); 找不到, 无法执行, 没有版本或低于 1.1.0 时通知 (带 "打开设置"). 设置页 "伴生包命令行" 一组 (T161). 口令只加到进程构建器的环境 (T177): 第一轮 E3 在测试结果里发现了口令 (来自 `GeneralCommandLine` 的调试日志), 已修并加回归单测. 单测用假命令行 (T168, 子 JVM 运行的 Java 类) 覆盖定位顺序, 版本过低 / 无法执行 / 无版本, JSON 解析, 全部退出码, stderr 逐行回调与口令只在环境变量 (参数, 调试日志, 设置里都没有); 平台测试覆盖两项设置的持久化.

### P9.2 `.aj6pack` 文件类型与入口

- [x] (插件) 注册二进制文件类型 `.aj6pack` (不用文本编辑器打开; 图标按 P0.7 的约定新增 `companionPack.svg` 16x16 与暗色版); 项目视图与编辑器标签的右键菜单 "伴生包" 子菜单 (检查, 部署到设备), Tools > AutoJs6 > 伴生包 子菜单 (检查, 部署到设备, 制作); 从菜单执行时先用文件选择框选 `.aj6pack`, 从右键菜单执行时直接用所点的文件. 动作标题 en / zh-CN 与扩展 1.3.0 对应 ("Companion Pack: Inspect / Deploy to Devices / Make", "伴生包: 检查 / 部署到设备 / 制作"). 输出写进 `AutoJs6 Log` 工具窗口的 "伴生包" 标签 (对应扩展的输出面板 "AutoJs6 Companion Pack"). 同一时间只跑一个伴生包任务 (T47).
- 验收: 平台测试覆盖文件类型识别, 动作注册与可用性 (选中 `.aj6pack` 时可用, 其他文件不可用), 第二个任务被拒绝; `IconConventionsTest` 覆盖新图标. 不需要设备.
- 结果 (2026-11-20, `56452b5`): `.aj6pack` 注册为二进制文件类型 (不用文本编辑器打开), 图标 `companionPack.svg` 与暗色版 16x16; 三个动作 "伴生包: 检查 / 部署到设备 / 制作" 在项目视图与编辑器标签的右键 "伴生包" 子菜单 (前两个) 和 Tools > AutoJs6 > 伴生包 (三个), 子菜单里显示短标题 (T171); 从菜单执行时先用只显示 `.aj6pack` 的文件选择框. 输出在 `AutoJs6 Log` 工具窗口的 "伴生包" 标签 (T162), 同一时间只跑一个伴生包任务 (T164). 平台测试: 文件类型, 菜单注册, 可用性 (只对 `.aj6pack` 可用), 动作作用的文件, 第二个任务被拒绝; `IconConventionsTest` 覆盖新图标.

### P9.3 检查

- [x] (插件) "检查" 运行 `inspect <包> --index --json` (与扩展相同, 与官方索引比对; 索引不可达 (退出码 20) 时提示并给出不带 `--index` 的结果). "伴生包" 标签显示汇总: 包名, 创建信息, 插件 (包名, 版本, 是否内嵌), 设置分类, 权限, 文件数, 问题列表 (代码与命令行的英文说明原样显示); 通知给出问题数. 汇总的框架文字按插件的本地化写, 命令行给出的英文说明不翻译 (与扩展一致).
- 验收: 单测 (假命令行) 覆盖通过, 有问题, 索引不可达三种结果的显示与通知; 对真命令行跑命令行仓库的样本 `test/fixtures/samples/` (环境变量门控 `AUTOJS6_COMPANION_CLI=<路径>`, 需要 Node.js 22, 不需要设备): 好样本通过, `bad-*` 样本各自报出对应问题.
- 结果 (2026-11-20, `56452b5`): "伴生包" 标签依次写出命令, stderr 原样行与汇总 (包名, 创建信息, 插件, 设置分类, 权限, 文件数, 问题; 展示字段按 T160 从包里只读, 问题的英文说明原样), 通知给出问题数并带 "显示输出"; 退出码 20 按 T165 (照常显示汇总, 加一行 "官方索引不可达" 与错误原文, 通知为警告, 不另跑不带 `--index` 的检查). 单测 (假命令行) 覆盖通过, 有问题, 索引不可达, 没有报告与找不到命令行; 真命令行测试 `CompanionRealCliTest` (环境变量 `AUTOJS6_COMPANION_CLI` 门控, Node.js 22, 不需要设备): 版本核对, 命令行仓库 `test/fixtures/samples/` 的好样本通过, `bad-*` 样本各自报出对应问题.

### P9.4 部署到设备 (T46)

- [x] (插件) 流程与扩展第 3.3 节一致: 先 `inspect --json` (未通过则停在汇总) -> 勾选设备 (`adb devices` 里就绪的设备, 可多选, 与 P2.4 的 adb 封装共用) -> 对话框: 主按钮 "部署", 次按钮 "演练", "选项" 默认折叠 (维护者不喜欢平铺的长对话框): 部署哪些部分 (只列包里有的), 插件版本 (包里的 / 官方索引的最新版 / 离线), 设置分类 (导入向导的默认勾选 / 多选, 分类取自 inspect 的结果), 插件设置 (默认勾选 / 不导入 / 多选), 已有的同名文件 (按包的建议 / 跳过 / 覆盖), AutoJs6 安装包 (包里的或设备上已装的 / 选一个 `.apk`) -> 包里有加密设置且不是演练时输入口令 -> 运行 `deploy <包> -s <serial>... --json` 与对应参数 (`--dry-run`, `--no-plugins` / `--no-settings` / `--no-permissions` / `--no-files`, `--latest` / `--offline`, `--categories`, `--plugin-settings` / `--no-plugin-settings`, `--files skip|overwrite`, `--host-apk`). 口令按 T46. 结果: 每台设备的报告摘要 (完成, 失败, 未完成的项) 写进 "伴生包" 标签, 通知给出成功与失败的台数; 设备上的 AutoJs6 低于 6.8.1 (缺少伴生包支持) 时该设备失败, 提示升级 AutoJs6.
- 验收: 单测 (假命令行) 对照第 3.3 节第一张表逐行覆盖选项到参数的映射; 口令只出现在子进程环境变量里 (断言参数, 日志, 持久化状态与测试输出中都没有口令, `char[]` 已清零), 演练不传口令; 退出码 30 / 31 的显示. 设备测试见 P9.6.
- 结果 (2026-11-20, `56452b5`): 先检查 (未通过停在汇总), 再勾选设备 (P2.4 的 adb; 只有一台就绪设备时默认勾选, T163), 部署对话框 (主按钮 "部署", 次按钮 "演练", "选项" 默认折叠, 只列包里有的部分), 包里有加密设置且不是演练时问口令 (可留空, 取消则不部署, T170), 然后 `deploy ... --json` 与第 3.3 节第一张表的参数. 汇总写出每台设备的结果, 未完成的项与出错的步骤, AutoJs6 低于 6.8.1 的设备加升级提示 (T166); 通知给出成功与失败的台数. 单测 (假命令行) 逐行覆盖选项到参数的映射, 检查未通过时停止, 没有 adb 或设备, 口令 (参数, 输出, 通知, 调试日志与设置里都没有, `char[]` 已清零), 演练与空口令不设变量, 退出码 30 / 31, 没有报告. 设备测试见 P9.6.

### P9.5 制作

- [x] (插件) 制作, 1.0.0 按命令行 1.1.0 的路径 (2026-11-23 按 Q98 = 先发布改写; 原文的官方索引插件列表 (Q34 = A, 需要命令行 1.2.0 的列表子命令) 移到 P10.1): 插件名在文本框里手动输入 (官方索引中的名称或包名, 可加 `@versionCode`, 与 `--plugin name[@code]` 相同, 可以留空, T167) -> 对话框: 主按钮 "制作", "选项" 默认折叠: 内嵌安装包 / 只列插件 (`--manifest-only`), ABI 多选 (默认 arm64-v8a, `--abi`), 设置 (无 / 设备导出的设置归档或伴生包, `--settings`), 权限 (无 / 多选 / 从伴生包或 JSON 文件读取, `--permissions`), 文件 (无 / 一个文件夹与同名文件的建议, `--files-dir`, `--files`), AutoJs6 安装包 (无 / 选一个 `.apk`, `--host-apk`), 名称 (一行, 至多 256 字节, `--name`) -> 保存位置 (保存对话框, 已存在时确认替换后加 `--force`) -> `build <输出> --plugin ... --json`; 写出后自动运行 P9.3 的检查, 汇总写进 "伴生包" 标签.
- 验收: 单测 (假命令行) 对照第 3.3 节第二张表逐行覆盖选项映射, 名称超过 256 字节被拒绝, 已存在时的替换确认, 手动输入插件名; 对真命令行的冒烟 (环境变量门控): 制作一个包, 自动检查通过. 不需要设备. (列表子命令的解析, 联网制作只列 1 个插件的包与对真命令行核对插件列表移到 P10.1.)
- 进度 (2026-11-20, `56452b5`): 退化路径已完成 (`56452b5`), 等命令行 1.2.0 后补齐. 已做: 制作对话框 (主按钮 "制作", "选项" 默认折叠: 内嵌安装包 / 只列插件, ABI, 设置, 权限, 文件, AutoJs6 安装包, 名称至多 256 字节), 插件名在文本框里手动输入 (T167), 保存框已确认替换时加 `--force` (T169), 写出后自动检查并汇总进 "伴生包" 标签; 插件列表的接口 `CompanionPluginCatalog` 已留好, `CompanionCapabilities.pluginCatalog` 在 1.2.0 之前返回空. 单测 (假命令行) 覆盖第二张表的选项映射, 名称超过 256 字节被拒绝, 手动输入插件名与制作失败; 真命令行不联网制作一个包 (不列插件, 带两项权限), 自动检查通过, 已存在时不加 `--force` 被拒绝. 命令行 1.2.0 发布后要做: 按落地的子命令名与 JSON 实现 `CompanionPluginCatalog` (在 `CompanionCapabilities.pluginCatalog` 按版本启用) 与多选插件列表, 补列表解析的单测, 对真命令行跑联网冒烟 (只列 1 个插件的包, 自动检查通过) 并核对一次插件列表, 然后勾选本条.
- 结果 (2026-11-23, jb-release-prep): 按 Q98 = 先发布改写本条: 1.0.0 的范围是命令行 1.1.0 的路径, 已在 `56452b5` 完成 (见上一行; "选项" 默认折叠见 T200, E4 8.7 通过), 单测与真命令行冒烟已通过; 勾选. 插件列表的实现与验收在 P10.1.

### P9.6 进度, 取消与设备测试 (T47)

- [x] (插件) 进度, 取消与设备测试, 1.0.0 按命令行 1.1.0 的路径 (2026-11-23 按 Q98 = 先发布改写; 原文的按设备进度条 (Q35 = B, 维护者选的非推荐项, 数据来自命令行 1.2.0 的机器可读进度输出) 移到 P10.2, 做法不变; T47): stderr 的英文进度行原样逐行写进 "伴生包" 标签 (命令行已在部署的行首加 `serial:`, 不解析), 后台任务的进度条为不确定进度, 标题显示命令与包名. 取消: 进度条上的取消只停止等待, 提示 "设备上的部署会继续到结束", 不结束子进程, 子进程结束后结果照常写出. 设备测试: 自建 API 35 模拟器 (装有伴生包支持的 AutoJs6 6.8.1+ 开发版), 可复用命令行仓库 (只读) 的 `scripts/e2e.mjs` 与样本, 以环境变量门控 (`AUTOJS6_TEST_COMPANION_SERIAL=<序列号>`) 跑: 检查, 演练, 部署 (含加密设置与口令), 再部署一次 (幂等); 结束后扫描测试 IDE 的日志目录与测试输出, 确认没有口令. 自己启动的模拟器用完立即关闭.
- 验收: 单测 (假命令行模拟长任务) 覆盖取消后子进程继续并写出结果, 进行中第二个任务被拒绝, 不确定进度; 设备测试全部通过 (E3, 写明 AVD, AutoJs6 版本, 命令行版本), 报告入库 `docs/evidence/`. (进度事件到按设备进度的换算与按设备进度条的设备测试移到 P10.2.)
- 进度 (2026-11-20, `56452b5`): 退化路径已完成 (`56452b5`), 等命令行 1.2.0 后补齐. 已做: stderr 的英文进度行原样逐行写进 "伴生包" 标签, 后台任务为不确定进度, 标题 "正在部署 <包名>"; 取消只停止等待 (标签里写 "已停止等待 ...", 设备上的部署继续), 不结束子进程, 子进程结束后结果照常写出, 名额保持到命令行结束 (T164); 机器可读进度的接口 `CompanionProgressFormat` 与 `CompanionProgressEvent` 已留好, `CompanionCapabilities.progressFormat` 在 1.2.0 之前返回空. 单测 (假命令行挂起模拟长任务) 覆盖取消后子进程继续并写出结果, 进行中第二个任务被拒绝. E3 (2026-11-20, 自建 AVD `jb_p9c_e3_api35`: API 35 x86_64 google_apis, AutoJs6 6.8.1 debug 6642, 命令行 1.1.0): 检查, 演练, 部署 (含加密设置与口令), 再部署 (AutoJs6 与插件跳过), 输出 / 通知 / IDE 日志 / 进程启动的调试日志 / logcat 里都没有口令, 43 / 43 通过, 报告 `docs/evidence/companion-e3-2026-11-20.md`. 命令行 1.2.0 发布后要做: 按落地的选项名与行格式实现 `CompanionProgressFormat` (事件 `device`, `install`, `download`, `inbox`, `task`, `resolve`, `write` / `check`, 未知事件与字段忽略) 并在 `CompanionCapabilities.progressFormat` 按版本启用; 部署时进度条 = 已结束的设备数 / 设备总数, 文字 "已结束 N / M 台" 与最近有变化的设备的阶段, 制作时显示解析插件, 写包与自检; 补单测 (多台设备交错, 未知事件, 格式错误的行) 与 E3 的按设备进度条一项, 然后勾选本条.
- 结果 (2026-11-23, jb-release-prep): 按 Q98 = 先发布改写本条: 1.0.0 的范围是命令行 1.1.0 的路径, 已在 `56452b5` 完成, 单测与 E3 43 / 43 (`docs/evidence/companion-e3-2026-11-20.md`) 已通过, E4 第 8 节通过; 勾选. 按设备进度条的实现与验收在 P10.2.

### P9.7 文档与 changelog

- [x] (插件) README 十种语言: 功能列表加一行, 新增 "伴生包" 一节 (前提: Node.js 22 与 `npm install -g autojs6-companion`, 设备上 AutoJs6 6.8.1+; 三个动作与入口; 口令只在本次部署中使用, 不保存), 设置一节加 "伴生包命令行", 差异一节写明需要另装命令行 (VSCode 扩展把库打进了扩展); 隐私与网络一节补充 "命令行在你执行检查, 部署与制作时访问官方插件索引并下载插件"; changelog 十种语言 v1.0.0 增加对应条目; 附录 A 的 F13 标注实现位置.
- 验收: `.python/generate_markdown.py --check` 与 `python -m unittest discover -s .python/tests` 通过; 十种语言齐全, ASCII 标点.
- 结果 (2026-11-20, `56452b5`): README 十种语言 (功能列表一行, 新增 "伴生包" 一节, 设置一节的 "伴生包命令行", 差异一节, 隐私与网络一节) 与 changelog v1.0.0 的条目 (十种语言) 已写, 附录 A 的 F13 已标注实现位置; `generate_markdown.py --check` (MARKDOWN_OK) 与 `.python/tests` 13 项通过.

## P10 伴生包补齐 (插件 1.1.0, 命令行 1.2.0)

状态: 5 / 5 完成 (2026-12-05: 1.1.0 已发布, 是最后一个版本, 见 P10.4 的发布结果行). 2026-11-27 完成 4 / 5: P10.3 已由维护者确认, 新候选 `4e1197e` 的界面复验与校验见 P10.3 / P10.4 结果行. 只剩 P10.4 的 1.1.0 发布. 2026-11-28: 3-Probe 批次 21 (probe-jb-e4-fix) 按 XQ-DQ72 目检的结论修正调试部分后重打候选 (`6133e03`, 5150782 字节), 见 P10.4 结果行; 1.1.0 的发布改由 3-probe 主题带. 2026-11-30: 3-Probe 批次 22 (probe-jb-node-wait) 按 2026-11-29 手测的结论修正 Node.js 手动附加, 连同 `5412032` 的保存进度重打候选 (`0ea6bc8`, 5154161 字节), 见 P10.4 结果行. 同日 3-Probe 批次 24 (probe-jb-ci-requests) 修正发送大帧时的心跳 (Q239), 连同手测后的 `78a6ce6` 重打候选 (`a9f2879`, 5156847 字节), 见 P10.4 结果行. 2026-11-23 新增 (jb-release-prep, T210). 来源: Q98 = 先发布 (维护者 2026-11-23 选, 调度会话的推荐项): 1.0.0 不等命令行 `autojs6-companion` 1.2.0, 按命令行 1.1.0 的路径发布 (制作时手动输入插件名, 部署时逐行输出加不确定进度); 原属 1.0.0 的 P9.5 插件列表, P9.6 按设备进度条, P8.2 伴生包的两格, 以及附录 A 的 F13 行与 README 伴生包一节的终稿移到本阶段. Q34 = A 与 Q35 = B 的做法不变 (Q35 = B 是维护者选的非推荐项, 不要建议改回), 只是从 1.0.0 改到后续版本. 版本号已定 1.1.0 (Q102 = 并入 1.1.0, 2026-11-27 09:3x 维护者选推荐项): 与 3-Probe P9 的 JetBrains 调试一起随插件 1.1.0 发布; 1.1.0 由 3-Probe ROADMAP P9 负责 (P9.4 已完成调试部分的候选, `f032696`), 本阶段在同一版本上补伴生包部分, 重打候选并补跑校验 (P10.4). 2026-11-27 按 Q101 = 并入 P10 新增 P10.5 (安全取消), 本阶段 5 条. 前提: 命令行 1.2.0 (列出索引插件的只增子命令, 机器可读的进度输出, 安全取消) 由 companion 主题立项并发布 (已登记到 `D:/idea-projects/.claude/boards/companion.md`, 截至 2026-11-23 尚未立项; 2026-11-27 已满足: npm 上的最新版是 1.2.0). 接口已在 1.0.0 留好: `CompanionCapabilities`, `CompanionPluginCatalog`, `CompanionProgressFormat`, 版本常量 `CompanionVersion.CATALOG_AND_PROGRESS`. 依赖与批次见第 6.2 节.

### P10.1 制作: 官方索引的插件列表 (原 P9.5 的列表部分, Q34 = A)

- [x] (插件) 按命令行 1.2.0 落地的子命令名与 JSON (例如 `autojs6-companion plugins --json`: 名称, 包名, 最新版本, 能否内嵌, 所需宿主版本) 实现 `CompanionPluginCatalog`, 在 `CompanionCapabilities.pluginCatalog` 按版本启用 (`>= CompanionVersion.CATALOG_AND_PROGRESS`, 版本号以命令行落地为准); 制作对话框在有列表时多选插件 (可不选, 选中项经 `--plugin` 交给命令行), 命令行低于 1.2.0 或取列表失败时退回 1.0.0 的手动输入; 插件一栏的说明文字 (`companion.make.plugins.comment`, 中英) 按两种情况各写.
- 验收: 单测 (假命令行) 覆盖列表子命令的解析 (未知字段忽略, 空列表, 格式错误的输出), 多选到 `--plugin` 的映射, 命令行低于 1.2.0 与取列表失败时退回手动输入; 对真命令行的冒烟 (环境变量门控, 联网): 制作一个只列 1 个插件的包, 自动检查通过, 并核对一次插件列表 (条目数与官方索引一致). 不需要设备.
- 结果 (2026-11-27, `cfbd567`, jb-p10-companion): 命令行 1.2.0 的子命令是 `plugins --json` (75 个插件与 10 个退役的旧短名). `CompanionCapabilities.kt` 的 `CompanionPluginCatalog` 解析它 (短名, 包名, 标题, 说明, 版本, 所需 AutoJs6 版本, ABI 与资产, `retired`; 未知字段忽略), 版本 >= `CompanionVersion.CATALOG_AND_PROGRESS` 时启用. 制作对话框 (`CompanionDialogs.kt`) 有列表时是按标题排序的多选列表: 筛选框, "已勾选 x 个插件 (共 n 个)", 选中项下方的说明, 包名, ABI 与所需 AutoJs6 版本; 勾选项按列表顺序与 "其他插件" 一栏 (列表外的插件或 `名称@versionCode`, 与勾选项重复时提示) 各经 `--plugin` 交给命令行; 低于 1.2.0 时手动输入并提示升级命令, 取列表失败时 "伴生包" 标签写明原因并退回手动输入 (T218). 说明文字三种 (`companion.make.plugins.comment` / `.comment.failed` 与列表一行), 中英. 单测 (假命令行) `CompanionCoreTest` / `CompanionServiceTest` 覆盖解析 (未知字段, 空列表, 格式错误), 多选到 `--plugin`, 重复提示, 低于 1.2.0 与退出码 20 的退回; 真命令行冒烟 `CompanionRealCliTest` 4 / 4 (本机, 命令行仓库 `ace9760` 的 1.2.0: 列表条目数与官方索引一致, 只列 1 个插件的包自动检查通过). companion 包的单测 `CompanionCoreTest` 20, `CompanionProgressTest` 14, `CompanionServiceTest` 35, `CompanionActionsTest` 4 项全部通过 (全量见 P10.4). 另在两台模拟器上从列表勾选制作 (P10.3).

### P10.2 部署与制作: 按设备进度条 (原 P9.6 的进度部分, Q35 = B, T47)

- [x] (插件) 按命令行 1.2.0 落地的选项名与行格式实现 `CompanionProgressFormat` (事件种类见宿主 `docs/companion/ide-integration.md` 第 2.2 节: `device`, `install`, `download`, `inbox`, `task`, `resolve`, `write` / `check`; 未知事件与字段忽略), 在 `CompanionCapabilities.progressFormat` 按版本启用. 部署时与 VSCode 扩展 1.3.0 的进度通知一致: 进度条 = 已结束的设备数 / 设备总数, 标题显示命令与设备数, 文字为 "已结束 N / M 台" 与最近有变化的设备的 `<serial>: <阶段>` (准备, 安装 <插件>, 下载 <插件> (百分比), 写入 inbox (大小), AutoJs6 应用中 (阶段), 完成 / 未完成 / 失败 / 已计划); 制作时显示解析插件, 写包 (条目数), 自检. stderr 照常写进 "伴生包" 标签; 命令行低于 1.2.0 时保持 1.0.0 的不确定进度. 取消: 命令行 >= 1.2.0 时改为安全取消 (P10.5, Q101), 低于 1.2.0 时仍只停止等待.
- 验收: 单测 (假命令行) 覆盖进度事件到按设备进度的换算 (多台设备交错, 未知事件, 格式错误的行), 制作的三个阶段, 命令行低于 1.2.0 时的不确定进度; 设备测试 (E3, 自建 API 35 模拟器, AutoJs6 6.8.1+, 命令行 1.2.0, 用完即关): `CompanionDeviceE3Test` 加按设备进度一项 (两台设备时交错), 报告入库 `docs/evidence/`.
- 结果 (2026-11-27, `cfbd567`, jb-p10-companion): 选项是 `--events` (首行 start, 事件行, 末行 result / error). 新文件 `CompanionProgress.kt`: `CompanionProgressFormat` 逐行解析事件 (未知事件与格式错误的行只计数), 按 start 行的设备记录每台的阶段; 部署是确定进度 (先设 `isIndeterminate = false` 再设分数, T206), 分数 = 已结束台数 / 总台数, 文字 "已结束 N / M 台" 与最近有变化的设备 "<序列号>: <阶段>" (准备, 安装, 下载 (百分比), 交给 AutoJs6 (大小), AutoJs6 应用中 (阶段), 完成 / 未完成 / 失败 / 已计划 / 已取消); 制作是不确定进度加阶段文字 (下载, 已找到, 写入 (条目数), 检查). 事件行不写进 "伴生包" 标签, 末行的 report 交给原有解析 (T218). 低于 1.2.0 保持 1.0.0 的 `--json` 与不确定进度. 单测 `CompanionProgressTest` (两台交错, 下载只记在第一台, 选定设备前失败, 未知事件, 格式错误的行) 与 `CompanionServiceTest` (假命令行逐行输出事件, 低于 1.2.0 的不确定进度); E3 在两台 API 33 模拟器上通过: 已结束 0 / 1 / 2 台, 分数 0 / 0.5 / 1, 每台的阶段 准备 -> 安装 pinyin4j -> 交给 AutoJs6 -> 应用中 -> 完成, 两台的阶段行交错 (`docs/evidence/companion-e3-2026-11-27.md`, 20 / 20). 与验收写的自建 API 35 模拟器不同, 用的是构建工作机上的预置 AVD_API_33 (只读, 冷启动), 理由见报告.

### P10.3 真机矩阵: 伴生包的两格 (原 P8.2)

- [x] (插件) 在装有 AutoJs6 6.8.1+ 的设备上 (两台, 其中一台可以是模拟器) 补 P8.2 伴生包一轮里等命令行 1.2.0 的两格: 制作时从插件列表勾选 (只列插件与内嵌安装包各一次, 制作后自动检查通过); 部署到两台设备时的按设备进度条 (阶段文字与已结束台数). E4 界面自动化 (`CompanionUiTest` 的 8.6 / 8.7) 补对应核对; 进度条的观感交维护者 (手测约 5 分钟).
- 验收: 两格通过, 报告入库 `docs/evidence/`; `CompanionUiTest` 通过; 手测项由维护者确认.
- 进度 (2026-11-27, `cfbd567` / 测试改动随本条提交, jb-p10-companion): 两格通过, 两轮 (`docs/evidence/companion-e3-2026-11-27.md`, AutoJs6 6.8.1 debug 6642, 命令行 1.2.0): 两台 API 33 模拟器 20 / 20; 维护者同意后补的 "其中一台可以是模拟器" 一轮, 模拟器加真机 Sony XQ-AT72 (`QV710AF65F`, Android 12) 20 / 20. 内容: 从列表勾选制作只列插件与内嵌安装包各一次, 自动检查都通过; 两台部署的已结束台数 0 / 1 / 2 与每台的阶段文字 (真机与模拟器相同, 交错出现); 另含 P10.5 的两项取消. 为真机一轮改了测试: 取消只在第一台上做, 只有第一台先卸掉 AutoJs6, 第二台是真机时保留它的 AutoJs6 与数据并在结束时还原测试加上的东西 (Pinyin4j, 包里的文件, 两项权限), 两台 ABI 不同时伴生包按两种 ABI 制作; 真机上没有卸载 AutoJs6. `CompanionUiTest` 在 IntelliJ IDEA 2026.3 里装 1.1.0 候选 zip 运行, 13 / 13 通过 (XQ-AT72 做演练, 一台装公开 6.8.0 的模拟器做 8.8): 8.6 核对命令行 1.2.0 时进度变为确定 (已结束 0 / 1 台, "QV710AF65F: preparing"), 第二个操作被拒, 取消后显示 "正在停止部署"; 8.7 核对列表 (75 个插件, 筛选 "pinyin" 剩 2 个, 勾选 Pinyin4j 后 "1 of 75 plugins checked" 与说明). 第一次运行的 8.1 (写死了命令行版本 1.1.0) 与 8.6 (按第一次取样判断走哪条核对, 而 1.2.0 在读到第一行之前进度本来就是不确定的) 是测试自己的假设, 已改. 当时余下的手测见下一行.
- 结果 (2026-11-27, `4e1197e`): 维护者已确认 M1 - M5 的界面观感. 清空筛选后保留选中且仍可见的插件及其说明. IDEA 的后台任务弹窗在 0 / 2 台时已是确定进度, 到 1 / 2 台时绘出半条. 从弹窗点取消后, 进行中的安装完成, 未执行的插件, 权限和文件步骤列入伴生包输出. 实录, 截图及复验范围见 [设备与界面报告第 4 节](docs/evidence/companion-e3-2026-11-27.md#p10-visual).

### P10.4 文档, 对齐表与发布

- [x] 候选完成: (插件) 附录 A 的 F13 行改为终稿 (实现位置与 P10.1 - P10.3, P10.5 的验证, 去掉 "1.0.0 是命令行 1.1.0 的路径" 的注明); README 十种语言的伴生包一节 (制作, 进度, 安全取消, 差异一节里 "1.0.0 手动输入插件名, 不按设备显示进度" 一句) 与 `.changelog` 十种语言 1.1.0 的伴生包条目 (与 3-Probe 的调试条目并列, 不改它们的文字); 文档站 `companionPack` "在 JetBrains IDE 中使用" 一节的限制说明, changelog 与 progress (按文档站已有的语言集合); 版本号 1.1.0 (Q102); 对最终代码重打 1.1.0 候选 zip, 按大版本分段重跑 Plugin Verifier 全矩阵两种环境 (T187, `-PverifyOptional=with|without`, 沿用 3-Probe P9.4 的做法), 报告入库 `docs/evidence/`; 候选 zip 的路径, 字节数与 SHA-256 写进结果行.
- [x] 维护者发布后: (维护者) 发布 1.1.0 (`docs/releasing.md` 第 6 节: 推送与 tag 由维护者逐次指示, 推送 `v1.1.0` 即上传 Marketplace 并建 GitHub Release), 发布后改 `released_date` 并在结果行记下发布记录.
- 验收: `generate_markdown.py --check` 与 `.python/tests` 通过; 文档站的生成检查通过; 附录 A, README 与文档站不再有 "以后的版本" 指插件列表与按设备进度的说法; 新候选的全矩阵校验报告 (两种环境) 入库 `docs/evidence/`.
- 结果 (候选完成, 2026-11-27, jb-p10-companion; 代码 `cfbd567`, 文档与报告随本条提交): F13 行改为终稿 (实现位置, P10.1 - P10.3 与 P10.5 的验证, 去掉 "1.0.0 是命令行 1.1.0 的路径" 的注明); README 十种语言的伴生包一节 (准备一项补命令行 1.2.0 与升级命令, 制作的列表, 部署的按设备进度与安全取消, 制作被取消不留文件) 与差异一节, `.changelog` 十种语言 1.1.0 加伴生包的提示 1 条, 新增 2 条 (插件列表, 按设备进度), 改进 1 条 (安全取消), 与 3-Probe 的调试条目并列, 没有改它们的文字; `generate_markdown.py --check` (10 种语言, 21 个文件) 与 `.python/tests` 13 项通过. 文档站 `2ef5a556` (未推送): `companionPack` "在 JetBrains IDE 中使用" 一节 (列表, 进度, 安全取消, 准备里的 1.2.0 与升级命令, 删去 "以后的版本" 一句), `api/changelog.md`, `api/progress.md` 与 `.changelog` 十种语言, 生成检查通过 (HTML 未重新生成, 同 `cacf5e0d` 的做法). 版本号 1.1.0 不变. 候选 zip `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5136366 字节, SHA-256 `eb9d64fc09cfa5b1618ce6769a3b41f5743a40a260a56987e2e3d7cb5f2912e3` (工作机构建, 本机校验时重打一次逐字节相同); 同一份代码 `:plugin:test` 309 (跳过 4 = 真命令行冒烟没有环境), `testWithoutJavaScript` 5, `testWithoutLsp4ij` 295 (跳过 4), 失败 0. Plugin Verifier 全矩阵两种环境 (8 个版本 x `with` / `without`, 每两个大版本一段, `with` 的 262 与 263 分开) 16 次都是 Compatible, 弃用与实验性用法数与 3-Probe 的候选 (`f032696`) 相同, 伴生包没有新增平台 API 用法; 报告 `docs/evidence/verify-2026-11-27-companion.md`. 第二项 (发布) 等维护者.
- 最终候选 (2026-11-27, `4e1197e`): `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5137035 字节, SHA-256 `b60a513b1e90e53571d09535db4e9242091c4ccb01410ac23a1e0e9e532f1715`. 同一 ZIP 重新校验 8 个 IDE 版本的两种可选依赖环境, 16 / 16 Compatible. 完整构建与平台测试通过. [最终校验报告](docs/evidence/verify-2026-11-27-companion.md#final-candidate)
- 新候选 (2026-11-28, `6133e03`, 3-Probe 批次 21 probe-jb-e4-fix): 维护者 2026-11-27 在 XQ-DQ72 上目检后, 调试部分按结论修了 7 处 (3-Probe ROADMAP T310 - T316: 配对被拒与超时的说明, Community 的暂停, 项目保存进度, preparing 只打印一次, 配置表单隐藏不适用的字段, Node.js 改走 chrome://inspect, 清单与 README 的事实; 代码 `53129ab`, 真机 E3 `6133e03`, 协议单测 `e92d0bd`), 重打候选: `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5150782 字节, SHA-256 `f8ee5b30d6a8e8894909282e45beafa285cd765a85f3f03c1468d8cd9e0cea20`. 上一条 (`4e1197e`) 作废. 本机 `:plugin:test` 315 (跳过 4), `testWithoutJavaScript` 6, `testWithoutLsp4ij` 295 (跳过 4), `:protocol:test` 144 / 146 (`e92d0bd` 后), 失败 0; G8441 真机 E3 64 / 64 与 26 / 26; Linux `:protocol:test` 144 (跳过 1), 失败 0. Plugin Verifier 全矩阵两种环境 16 / 16 Compatible, 弃用与实验性用法数与上一条逐格相同. [校验报告](docs/evidence/verify-2026-11-28-e4-fix.md). 1.1.0 的发布改由 3-probe 主题带 (3-Probe ROADMAP P10.3 与 JetBrains 插件 1.1.0 一并发布, 推送与 tag 仍由维护者逐次指示); 下面 "维护者发布后" 一项不变, 发布后由 3-probe 主题回填.
- 新候选 (2026-11-30, `0ea6bc8`, 3-Probe 批次 22 probe-jb-node-wait): 维护者 2026-11-29 手测上一条之后修了两处. 项目保存进度在折叠的状态栏也看得到 (Codex, `5412032`, 3-Probe T318; 本卡片自查未发现缺陷, `docs/debug-integration.md` 第 8 节补了说明). 没有 JavaScript 调试器的 IDE 调试 Node.js 脚本时, 通知与调试控制台写明 chrome://inspect 里条目的样子 (`Node.js[<进程号>]` 与 `file:///`, 不是脚本名) 并按端口找, 脚本等待由 30 秒放宽到 120 秒 (3-Probe Q235 / Q236, T317, `0ea6bc8`; 需要 3-Probe 1.1.0 与认识该参数的 AutoJs6 6.8.1, 否则照常工作, 仍是 30 秒; 自动附加的 IDE 不变). 重打候选: `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5154161 字节, SHA-256 `6b26f939699da2e5931916ff94fda6935ebe691a343a6d1450173aefa4d356f7`. 上一条 (`6133e03`) 与手测包 `plugin/build/manual-candidates/1.1.0-715bb1e4/` 被取代. 构建工作机 `:protocol:test` 146, `:plugin:test` 316 (跳过 4), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 295 (跳过 4), 失败 0; G8441 真机 E3 57 / 57 (自动附加, 30 秒) 与 34 / 34 (手动附加, 120 秒, 第 45 秒附加), 旧宿主上 33 / 33 (30 秒). Plugin Verifier 全矩阵两种环境 16 / 16 Compatible, 弃用与实验性用法数与上一条逐格相同. [校验报告](docs/evidence/verify-2026-11-30-node-wait.md). 手测 2 项见 3-Probe 看板笔记 `notes/3-probe/jb-node-rel-manual-checklist.md` 末尾一节. 下面 "维护者发布后" 一项不变.
- 新候选 (2026-11-30, `a9f2879`, 3-Probe 批次 24 probe-jb-ci-requests): 上一条之后有两处产品改动. 折叠的通知第一句就是 chrome://inspect 的操作, 脚本名再长也不会把它挤出去 (Codex, `78a6ce6`, 维护者在 G8441 上复测通过; 本卡片自查: 参数, 中英文 bundle 与转义无误, 未发现缺陷). 发送大帧时设备还在收就不按失联断开 (3-Probe Q239, T325, `a9f2879`, 见 P1.4 的补充; changelog 1.1.0 加一条修复, 10 种语言). `1a7c3ca` 只改测试. 重打候选: `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5156847 字节, SHA-256 `6f2c41d79a2726c5e15e8dc6bb39e7d2501bf92e7acb4a0f6fc410550a0ef0c2`. 上一条 (`6b26f939...`) 与手测包 `plugin/build/manual-candidates/1.1.0-d6fc2069/` 被取代. 与 CI 相同的完整构建 (本机, 不用构建缓存): `:protocol:test` 150 (跳过 1), `:plugin:test` 317 (跳过 4), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 296 (跳过 4), 失败 0; Linux 上 `:protocol:test` 3 轮各 150 (跳过 1), 失败 0. G8441 真机 E3: `SlowLinkRealDeviceE3Test` 13 / 13, `ProjectRealDeviceE3Test` 36 / 36, `RealDeviceE3Test` 28 / 28 (补上插件版本, T188, 否则 6.8.1 的宿主在客户端模式拒绝). Plugin Verifier 全矩阵两种环境 16 / 16 Compatible, 弃用与实验性用法数与上一条逐格相同. [校验报告](docs/evidence/verify-2026-11-30-slow-link.md). 下面 "维护者发布后" 一项不变.
- 发布包 (2026-12-05, `6ea3abe`, 3-Probe 批次 26 probe-rel-jetbrains): 上一条之后为最后一版做了收尾. 文档地址从 docs.autojs6.com 改为 supermonster003.github.io/AutoJs6-Documentation (`a54947a`, finale ROADMAP P3; 两处运行时链接与两个 bundle 的动作说明, schema 的 `$id` 保留); 插件描述 (中英) 与 README 十种语言的状态行写明 AutoJs6 已停止维护, 1.1.0 是最后一个版本 (`d0985f7`, finale 告别文字 8c / 8d); 随附的声明文件 `@sm003/autojs6-dts` 4.87.0 -> 4.88.0 (`be809c9`); changelog 1.1.0 的发布日期改为 2026/12/05, 加改进一条 (链接改为 GitHub 上的地址) 与依赖一条 (声明文件 4.88.0), README 去掉 "3-Probe Debugger 低于 1.1.0 时为 30 秒" (3-Probe 首发就是 1.1.0, finale F-Q20) (`1c26ee1`, 10 种语言); 真机 E3 测试兼容 release 版宿主 (`6ea3abe` 与本条的提交, 只改测试: 公开的 6.8.1 不能 `run-as`, 助手脚本改从共享的 Download 目录运行). 发布候选: `plugin/build/distributions/autojs6-jetbrains-plugin-1.1.0.zip`, 5426536 字节, SHA-256 `30fbefd98ff1b52367649323744365c7884a2333fb47cefdd41f995c033213d6`. 上一条 (`a9f2879`) 作废. 本机 `check`: `:protocol:test` 150 (跳过 1), `:plugin:test` 317 (跳过 4), `testWithoutJavaScript` 7, `testWithoutLsp4ij` 296 (跳过 4), 失败 0; Linux (WSL, Zulu 21) 上 `:protocol:test` 3 轮各 150, 失败 0. Plugin Verifier 全矩阵两种环境 16 / 16 Compatible (8 个版本, 262 / 263 换成 2026.2.6 与 2026.3.1; 弃用与实验性用法数与上一条逐格相同; `with` 解析到 LSP4IJ 0.30.2). 真机 E3 (G8441, 公开的 AutoJs6 6.8.1 / 7732, Node.js 运行时插件 2.2.0, 3-Probe Debugger 1.1.0 发布包 `c2ff9ab`): `RealDeviceE3Test` 28, `ProjectRealDeviceE3Test` 36, `RemoteFsRealDeviceE3Test` 60, `HttpBridgeRealDeviceE3Test` 16, `SlowLinkRealDeviceE3Test` 13, `DebugStoppedProbeRealDeviceE3Test` 21, `DebugRealDeviceE3WithoutJavaScriptTest` 36 项全部 PASS; `DebugRealDeviceE3Test` 用 release 包 53 PASS (配对超时一项要 debug 包的 E2E 接收器), 用同一提交的 debug 包 59 PASS, 都只跳过 TypeScript 单步. [校验与真机报告](docs/evidence/verify-2026-12-05-release.md)
- 发布 (2026-12-05, 3-Probe 批次 26 probe-rel-jetbrains): 1.1.0 已发布, 是最后一个版本. 维护者授权后推送 master (`83327cf..b4c2c80`, 7 笔), CI 的 `Build` (47474726937; 第 1 次 windows 上 `DebugSessionTest` 拆除时编辑器未释放, 偶发, 维护者同意后重跑失败的作业, 第 2 次全绿) 与 `Markdown integrity` (47474727107) 通过; 推送 tag `v1.1.0` (= `b4c2c80`) 触发 Release 工作流 47476627350: 第 1 次 "2026.2 and later, without" 的校验作业从 Maven Central 取 `verifier-cli/maven-metadata.xml` 失败 (网络), 签名发布作业被跳过, 没有上传也没有建 Release; 重跑失败的作业后第 2 次全绿, 8 个校验作业通过, `signPlugin` 与 `verifyPluginSignature` 通过, `publishPlugin` 于 12:19 上传 Marketplace, GitHub Release https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/releases/tag/v1.1.0 (附件 `autojs6-jetbrains-plugin-1.1.0-signed.zip` 5428954 字节, SHA-256 `481537db3f390c47be1e3b4a453d85df1929c32fc0edc1e850489990a1ac1006`, 与 `SHA256SUMS` 一致; 说明取自 `.changelog/lang_en.json`). Marketplace 的公开接口在 12:21 仍只列出 1.0.0, 1.1.0 在审核中. `released_date` 已是 2026/12/05 (`1c26ee1`), 不再改. P10 完成 (5 / 5), 本路线图 72 / 72 全部完成.

### P10.5 部署与制作: 安全取消 (Q101 = 并入 P10, T216, T217)

- [x] (插件) 命令行 >= 1.2.0 时部署与制作都带 `--events`; 进度的取消 = 往子进程的标准输入写一行 `cancel`, 然后继续读到末行 result / error 与进程结束再收尾 (进行中的步骤做完, 没开始的不再做), 名额到结束才释放; 进度文字显示正在停止, 被拦下的设备与没做的步骤在 "伴生包" 标签逐台列出, 汇总带已取消台数; 制作被取消时不写出伴生包, 不做自动检查. 再次取消与 IDE 退出按 T217 (不提供强行结束). 口令只经子进程环境变量. 命令行低于 1.2.0 (以及检查, 项目正在关闭) 时保持 1.0.0 的行为 (只停止等待, 命令行在后台跑完).
- 验收: 单测 (假命令行): 写出 `cancel` 后要读到 result 才结束 (命令行挂起时任务不结束, 名额仍被占); `cancelled` 的呈现与通知级别; 退出码 30 / 31 / 32; 命令行低于 1.2.0 时退回只停止等待; 口令只进环境变量 (不在参数, 标准输入, 输出与通知里). 设备测试 (E3, 自建 API 35 模拟器, AutoJs6 6.8.1+, 命令行 1.2.0, 用完即关): 部署中取消后设备不留半套状态 (插件要么装上要么没装, 设置要么应用要么没动), 再部署能补齐; 制作中取消不留文件. 报告入库 `docs/evidence/`; P10.3 的矩阵, 附录 A 的 F13 行, README 与 changelog 都把安全取消算进去.
- 结果 (2026-11-27, `cfbd567`, jb-p10-companion): 按 T216 / T217 实现 (`CompanionCli.kt`: 逐行读标准输出, 带 `--events` 时标准输入保持打开, `requestCancel()` 只写一次 `cancel`; `CompanionService.kt`: 取消后不停止等待, 读到末行与进程结束才收尾, 名额到那时才释放; `CompanionReports.kt` / `CompanionMessages.kt`: 已取消台数与 `undone` 逐台列出, 退出码 32 / 130 的说明). 单测 (假命令行) `CompanionServiceTest` 覆盖写出 `cancel` 后挂起的命令行要等末行才结束 (名额仍被占), 部署与制作的已取消呈现与通知级别, 退出码 30 / 31 / 32, 取消来得太晚 (剩下的都已开始, 或已开始写包), 低于 1.2.0 时退回只停止等待, 口令只进环境变量 (不在参数, 标准输入, 输出与通知里). E3 (`docs/evidence/companion-e3-2026-11-27.md`): 制作中取消, 退出码 32, 不写出伴生包, 安装包缓存里没有半截下载; 部署中 (正在安装 AutoJs6 时) 取消, AutoJs6 装完, 插件, 权限与应用设置都是 CANCELLED, 设备不留半套状态, 另一台不受影响, 再部署补齐. P10.3, F13 行, README 与 changelog 都已算进去.

## 附录 A 功能对齐表 (基线: VSCode 扩展 1.1.0 的非调试功能 + 1.3.0 的伴生包命令)

实现位置的包名省略前缀: "协议" 指 `protocol` 模块 (`io.github.supermonster003.autojs6.devprotocol`), 其余是 `plugin` 模块 (`io.github.supermonster003.autojs6.jetbrains`). 验证一栏: 单测与平台测试随 `./gradlew build` 运行; E3 是真机或模拟器上的自动测试 (报告位置见各阶段状态行, P8.2 的矩阵在 `docs/evidence/device-matrix-2026-11-20.md`); E4 是维护者的手工清单 (`notes/jetbrains/jb-p8-release-e4-checklist.md`), 只列界面与需要在手机上操作的部分.

| 编号 | VSCode 扩展的功能 | 本插件的对应 | 条目 | 实现位置 | 验证 |
|---|---|---|---|---|---|
| F1 | 设备连接: 服务端模式局域网 / 二维码, 客户端模式局域网 / ADB, 历史记录 | 相同的四种方式与历史 | P2.3 - P2.6 | 协议 `connection/` (`DeviceManager`, `DeviceConnection`), `discovery/`, `pairing/QrConnect`; `connection/` (`AutoJs6DeviceService`, `AutoJs6ConnectionStore`, `LanDiscovery`, `ui/LanConnectDialog`, `ui/QrCodeDialog`, `ui/IdeAddressDialog`) | 单测 `ConnectionDirectionsTest`, `QrConnectTest`, `DeviceServiceTest`, `ConnectionUiModelTest`; E3 P2 `RealDeviceE3Test` 28 / 28 (G8441, 6.8.1 debug 6641); P8.2 矩阵四种方式 x 6.8.0 / 6.8.1 (`DeviceMatrixE3Test`); E4 第 3 节 (真实扫码, 局域网发现对话框, 手机上的确认) |
| F2 | 握手, 心跳, bye, 自动重连, 启动恢复, 超时 | 相同 (只支持协议 v2, T7) | P1.3 - P1.6, P2.3 | 协议 `frame/`, `message/`, `connection/` (`DeviceConnection` 心跳与 bye, `DeviceManager` 重连); `connection/AutoJs6ConnectionStore` (启动恢复) | 单测 `HandshakeTest`, `HeartbeatAndByeTest`, `ReconnectTest`, `FrameCodecTest`, `MessageCodecTest`; E3 P2; P8.2 矩阵的心跳断线重连与显式断开不重连 |
| F3 | 配对: 未知设备确认, 二维码令牌, 已信任设备管理 | 相同 | P2.6, P2.7 | 协议 `pairing/`; `connection/AutoJs6PairingService`, `ui/TrustedDevicesDialog` | 单测 `HandshakeTest`, `DeviceServiceTest`, `ConnectionUiModelTest`; E3 P2 (二维码令牌连接); E4 第 3 节 (未知设备确认框, 已信任设备对话框) |
| F4 | 活动栏视图 (设备), 状态栏指示器, 选择设备, 断开 | 侧边工具窗口, 状态栏部件, 目标设备下拉框 (D15, 新增) | P2.8, P2.9 | `connection/toolwindow/` (`AutoJs6ToolWindowFactory`, `DevicesPanel`, `AutoJs6StatusBarWidget`), `connection/AutoJs6TargetDeviceService`, `connection/actions/` (`TargetDeviceComboAction`, `ConnectionActions`) | 单测 `ConnectionUiModelTest`, `DeviceServiceTest`; E3 P2; P8.2 矩阵两台设备的下拉框语义; E4 第 3 节 (外观, 状态栏, 下拉框) |
| F5 | 运行, 指定设备运行, 重新运行, 停止, 停止所有 | 相同的动作 + 运行配置 (D7, 新增) | P3.1 - P3.3 | `run/` (`RunActions`, `RunConfigurations`, `RunProducers`, `AutoJs6RunSession`, `AutoJs6RunService`, `DevicePickerDialog`); 协议 `command/`, `message/ScriptEvents` | 单测 `RunActionsTest`, `RunConfigurationTest`, `RunSessionTest`, `CommandsTest`, `ScriptEventTest`; E3 P3 `RunE3Test` 26 / 26 (6641) 与 28 / 28 (6642), XQ-AT72; P8.2 矩阵 "运行与日志"; E4 第 4 节 |
| F6 | 每设备一个输出面板, 显示与清理策略, 调试日志 | 底部工具窗口每设备一个标签 + 着色, 过滤, 跳转 (D9, 新增) | P3.4, P3.5 | `log/` (`AutoJs6LogService`, `DeviceLogPanel`, `LogLines`) | 单测 `LogLinesTest`, `LogServiceTest`; E3 P3; P8.2 矩阵 "运行与日志", 屏幕旋转与语言切换不断日志; E4 第 4 节 (着色, 过滤, 跳转) |
| F7 | 保存到所有设备 / 指定设备, 保留相对路径 | 相同 (目标随下拉框) | P3.1 | `run/RunActions` (保存动作), 协议 `command/` | 单测 `RunActionsTest`; E3 P3; P8.2 矩阵 "保存" |
| F8 | 新建项目, 运行项目, 保存项目 (增量), 重新完整同步, 拉取变更 | 相同 + 保存时自动同步 (D9, 新增) | P4.1 - P4.6 | 协议 `sync/` (`ProjectFiles`, `ProjectSync`, `ProjectPull`); `project/` (`AutoJs6ProjectGenerator`, `NewProjectAction`, `AutoJs6ProjectSync`, `AutoJs6ProjectPull`, `AutoJs6AutoSync`, `PullChangesDialog`, `ResyncExtraFilesDialog`) | 单测 `ProjectSyncTest` / `ProjectPullTest` (两个模块), `AutoJs6ProjectsTest`, `NewProjectTest`, `AutoSyncTest`; E3 P4 `ProjectRealDeviceE3Test` 36 / 36 与 `ResyncExtraFilesE3Test` 22 / 22 (XQ-AT72); P8.2 矩阵 "项目同步与拉取"; E4 第 5 节 |
| F9 | 设备文件: 浏览, 打开编辑保存, 运行, 新建, 重命名, 删除, 上传 (文件 / 多文件 / 文件夹), 下载, 复制路径, 分块与进度 | 相同 + 拖放上传 (新增) | P5.1 - P5.6 | 协议 `request/DeviceRequests`; `remotefs/` (`DeviceFilesPanel`, `DeviceFilesTree`, `DeviceFilesDropTarget`, `actions/`, `ops/RemoteFileOps`, `RemoteTransfers`, `copies/`) | 单测 `DeviceRequestsTest`, `DeviceFilesTreeTest`, `RemoteFileOpsTest`, `RemoteTransfersTest`, `RemoteCopiesTest`; E3 P5 `RemoteFsRealDeviceE3Test` 60 / 60 (G8441); P8.2 矩阵 "远程文件"; E4 第 6 节 (拖放, 冲突横幅, 进度) |
| F9 | 浏览设备文件: 把设备目录加为工作区文件夹 | 项目视图的设备节点 (P5.7, P5.8) + 下载目录到本地并打开为项目 | P5.5, P5.7, P5.8 | `remotefs/projectview/` (`DevicesTreeStructureProvider`, `DeviceProjectView` 等), `remotefs/actions/` | 单测 `DeviceProjectViewTest`; E3 P5; E4 第 6 节 (项目视图的设备节点) |
| F10 | HTTP 命令桥 (10347, 16 个 cmd) | 相同的 URL 与 cmd | P6.1 | `extras/http/` (`AutoJs6HttpBridge`, `HttpCommand`) | 单测 `HttpCommandTest`, `HttpBridgeTest`; E3 P6 `HttpBridgeRealDeviceE3Test` 16 / 16 (第 15, 16 轮) |
| F11 | 查看在线文档, 新建文件, 标题栏按钮, 右键菜单, 快捷键 (F6 系列与 Ctrl+Alt+6 和弦) | 相同的动作; 默认只有和弦键, F6 系列在可切换的键位方案里 (D7) | P6.2, P6.3, P6.6 | `extras/ExtrasActions`, `extras/XWinShortcutTakeover`, `plugin.xml` 的动作组与键位方案 | 单测 `ExtrasActionsTest`, `ShortcutsTest`, `PluginLoadingTest`; E4 第 7 节 (菜单, 工具栏, 键位方案) |
| F12 | 界面语言 en / zh-cn 与语言设置, 22 个配置项, README 十语言 | 相同 (附录 D) | P2.2, P6.7, P8.4 | `settings/` (`AutoJs6Settings`, `AutoJs6SettingsConfigurable`), `AutoJs6Bundle.properties` 与 `_zh_CN`, `.readme/` | 单测 `SettingsTest`, `SettingsAppendixTest`, `BundleConventionsTest`, `I18nConventionsTest`; `generate_markdown.py --check`; E4 第 9 节 (英文与中文界面) |
| F13 | (扩展 1.3.0) 伴生包: 检查, 部署到设备 (多设备, 演练, 选项, 加密设置的口令), 制作; `.aj6pack` 的右键菜单; 输出面板 "AutoJs6 Companion Pack" | 相同的三个动作与选项, 经子进程运行命令行 `autojs6-companion` (T45, 扩展是进程内用库); 输出在 `AutoJs6 Log` 的 "伴生包" 标签; 部署需要 AutoJs6 6.8.1+ (Q33). 命令行 1.2.0 起与扩展 1.3.0 一致: 制作从官方索引的插件列表勾选 (筛选, 说明, 列表外的插件另行输入), 部署按设备显示进度 (已结束台数与每台的阶段), 取消为安全取消 (等当前步骤完成, 没做的项逐台列出, 不提供强行结束; T216 - T218); 命令行 1.1.0 时手动输入插件名, 不确定进度, 取消只停止等待 | P9.1 - P9.7, P10.1 - P10.5 (包 `companion`, 配置 `autojs6-companion.xml`) | `companion/` (`CompanionCli`, `CompanionService`, `CompanionActions`, `CompanionDialogs`, `CompanionOptions`, `CompanionOutput`, `CompanionReports`, `CompanionPackFileType`, `CompanionCapabilities` (插件列表与事件的解析), `CompanionProgress` (按设备进度)), `autojs6-companion.xml` | 单测 `CompanionCoreTest`, `CompanionProgressTest`, `CompanionServiceTest`, `CompanionActionsTest`, `CompanionRealCliTest` (真命令行 1.1.0 与 1.2.0); E3 P9.6 `CompanionDeviceE3Test` 43 / 43 (命令行 1.1.0, 模拟器, 6.8.1 debug 6642, `docs/evidence/companion-e3-2026-11-20.md`) 与 P10.2 / P10.3 / P10.5 20 / 20 (命令行 1.2.0, 两台 API 33 模拟器, 以及模拟器加 XQ-AT72: 从列表制作, 两台的按设备进度, 制作与部署中的安全取消, `docs/evidence/companion-e3-2026-11-27.md`); P8.2 伴生包一轮 (6.8.1 与 6.8.0 的升级提示); E4 第 8 节 (命令行 1.1.0 的路径, 2026-11-23). `CompanionUiTest` 13 / 13 (IntelliJ IDEA 2026.3, 命令行 1.2.0, 1.1.0 候选 zip); 真机一轮 (XQ-AT72) 20 / 20. P10.3 的进度弹窗与制作列表已复验, 维护者已确认观感 (报告第 4 节) |
| - | (扩展没有) 声明文件靠项目模板的 npm 脚本 | 声明文件自动挂载 (D9, D17) | P6.4 | `extras/dts/` | 单测 `DeclarationsJsTest`, `DeclarationsPackageTest`, `DeclarationsStoreTest`, `DeclarationsWithoutJavaScriptTest`, `ProjectDeclarationsTest`; E4 第 7 节 (补全) |
| - | (扩展没有) | project.json 补全与校验 (D9) | P6.5 | `extras/schema/ProjectConfigSchema`, `autojs6-json.xml` | 单测 `ProjectConfigSchemaTest`; E4 第 7 节 |
| - | Windows 内置 adb 回退 | 不内置, 按需下载 (D11) | P2.4 | 协议 `adb/` (`Adb`, `PlatformTools`, `AdbForwardHooks`); `connection/AutoJs6AdbService`, `ui/AdbDownloadDialog` | 单测 `AdbTest`, `DeviceServiceTest`; E3 P2 下载 3 / 3; E4 第 3 节 (下载对话框, Q61 = A) |
| - | 对 AutoJs6 6.7.0 的 v1 兼容 | 不移植 (T7) | - | 不实现; 握手只认协议 v2 (协议 `connection/`) | 单测 `HandshakeTest` (`devicesBelowTheReleasedHostAreRejected`: 低于已公开宿主的设备被拒) |
| - | `breakpoints` 贡献点与调试 | 属 3-Probe 的 P9 (插件 1.1.0) | - | 不在 1.0.0; 接入说明 `docs/debug-integration.md` (P8.6) | 不适用 (由 3-Probe P9 验证) |

## 附录 B 握手身份字段 (已定稿: 以 AutoJs6-VSCode-Extension/protocol.md 3.2 为准)

定稿 (2026-11-18, 宿主 1b693bb17, 扩展 1037732): 字段名, 取值与校验规则与下方草案一致; 补充的细节见 T50 (只在客户端模式校验), T53 (扩展不发 ide), T55 (宽容解析). 下方保留立项时的草案.

```jsonc
// JetBrains 插件 -> AutoJs6
{ "id": 1, "type": "hello", "data": {
    "extensionVersion": "1.1.0",    // 兼容值: 本插件实现的协议所对应的 VSCode 扩展版本; 已发布的宿主只认这个字段
    "protocolVersion": 2,
    "features": [ "heartbeat", "request", "fs", "bye", "fs.chunked", "pairing" ],
    "name": "DESKTOP-PC",
    "platform": "win32",            // 沿用扩展的取值: win32 / darwin / linux
    "client": "jetbrains",          // 新字段; 缺省视为 "vscode"
    "clientVersion": "1.0.0",       // 新字段; 客户端自身的版本
    "ide": "WebStorm 2026.2"        // 新字段, 可选, 仅用于显示
} }
```

- 宿主的校验: `client` 为 `vscode` 或缺省时, 沿用现有规则 (`extensionVersion >= VSCODE_EXT_REQUIRED_VERSION`); 为 `jetbrains` 时比较 `clientVersion >= JETBRAINS_PLUGIN_REQUIRED_VERSION`; 其他取值只要求 `protocolVersion >= 2`, 界面显示 `client` 原文.
- 宿主的显示: 客户端名称取 `ide` (有时) 或类型名 (`VSCode`, `JetBrains IDE`); 版本显示 `clientVersion` (没有时显示 `extensionVersion`).
- 已发布的宿主 (6.8.0) 忽略新字段, 按 `extensionVersion` 放行, 界面仍显示 VSCode 字样; 这是已知的过渡期表现, 写进 README.

## 附录 C 快捷键 (P6.2 定稿 2026-11-19, Linux 第一键按 Q88 = B 改于 2026-11-20)

两段式快捷键先按第一键, 再按下表的第二键. 第一键按系统的默认键位方案区分 (T145, Q88 = B):

| 系统 | 默认键位方案 | 第一键 |
|---|---|---|
| Windows | `$default` | Ctrl+Alt+6 |
| macOS | `Mac OS X 10.5+`, `Mac OS X` | Ctrl+Cmd+6 (与扩展相同) |
| Linux | `Default for XWin` (`Default for GNOME`, `Default for KDE` 继承它) | Ctrl+Alt+6 (接管内置的 "显示覆盖率数据", T154) |

| 动作 | 动作 id | 第二键 | VSCode 键位方案 (Windows / Linux) | VSCode 键位方案 (macOS) |
|---|---|---|---|---|
| 运行脚本 | `AutoJs6.RunScript` | E | F6 | F6 |
| 停止当前脚本 | `AutoJs6.StopScript` | X | Ctrl+F6 | Ctrl+F6 |
| 停止所有脚本 | `AutoJs6.StopAllScripts` | Shift+X | Ctrl+Shift+F6 | Ctrl+Shift+F6 |
| 运行项目 | `AutoJs6.RunProject` | R (与扩展相同) | Alt+F6 | Cmd+F6 |
| 保存项目到设备 | `AutoJs6.SaveProject` | S (与扩展相同) | - | - |
| 新建项目 | `AutoJs6.NewProject` | N (与扩展相同) | - | - |
| 显示连接二维码 | `AutoJs6.ShowQrCode` | Q (与扩展相同) | - | - |
| 建立设备连接 | `AutoJs6.ConnectDevice` | C | Ctrl+Alt+F6 | Ctrl+Cmd+F6 |
| 断开所有连接 | `AutoJs6.DisconnectAll` | Shift+C | Ctrl+Alt+Shift+F6 | Ctrl+Cmd+Shift+F6 |
| 查看在线文档 | `AutoJs6.ViewDocument` | H | Alt+Shift+F6 | Cmd+Shift+F6 |

- "-" 表示该方案不加单键, 只有两段式快捷键. VSCode 键位方案里的动作同时保留两段式快捷键. 运行当前运行配置与停止用 IDE 自带的 Shift+F10 / Ctrl+F2.
- 其余动作 (保存到设备, 重新运行, 拉取变更, 选择设备, 新建 AutoJs6 脚本文件等) 默认不绑定, 可在 Keymap 设置里自行绑定; 全部动作都能在 "查找动作" 里搜到.
- VSCode 键位方案 "AutoJs6 (VSCode)" 的父方案是 `$default`, "AutoJs6 (VSCode, macOS)" 的父方案是 `Mac OS X 10.5+`; 两份在三个系统的键位方案列表里都可见 (平台只隐藏已知的其他系统方案). 被接管的内置快捷键 (IntelliJ IDEA 2024.2 与 2026.3 相同): Windows / Linux 方案是 F6 移动 (`Move`), Ctrl+F6 更改签名 (`ChangeSignature`), Ctrl+Shift+F6 类型迁移 (`ChangeTypeSignature`), Alt+F6 编辑属性值 (`EditPropertyValue`, Java 国际化插件), Ctrl+Alt+F6 显示覆盖率数据 (`SwitchCoverage`); macOS 方案是 F6 移动, Cmd+F6 更改签名, Cmd+Shift+F6 类型迁移. 其他 IDE 的插件可能还有别的占用, 切换后在 Keymap 设置里会显示冲突.
- 核对: `ShortcutsTest` 读本附录, 断言运行时各键位方案里的快捷键与本表一致, 第一键在各默认方案里只属于本插件, 两份 VSCode 方案的 7 个单键只绑定本插件的动作. 冲突核对见 P6.2 的结果.

## 附录 D 设置项对照

| VSCode 扩展的配置 | 默认值 | 本插件 (Settings > Tools > AutoJs6) |
|---|---|---|
| `autojs6.language` | auto | 界面语言: 跟随 IDE / English / 简体中文 |
| `autojs6.server.port` | 6347 | 监听端口 |
| `autojs6.server.confirmUnknownDevices` | true | 未知设备接入前询问 |
| `autojs6.client.port` | 7347 | 连接设备的默认端口 |
| `autojs6.http.enabled` / `host` / `port` | true / 127.0.0.1 / 10347 | HTTP 命令桥: 开关, 地址, 端口 |
| `autojs6.adb.path` | 空 | adb 路径 (留空自动探测); 另有 "下载 platform-tools" 按钮 (D11) |
| `autojs6.discovery.enabled` | true | 局域网发现 |
| `autojs6.connection.connectTimeout` / `handshakeTimeout` | 8000 / 6000 | 连接超时, 握手超时 (毫秒) |
| `autojs6.connection.heartbeatInterval` / `heartbeatTimeout` | 15000 / 10000 | 心跳间隔, 心跳超时 (毫秒) |
| `autojs6.connection.autoReconnect` / `maxReconnectAttempts` | true / 0 | 自动重连, 最大次数 |
| `autojs6.connection.reconnectTimeout` / `reconnectMaxDelay` | 300 / 10000 | 重连时间窗 (秒), 最大间隔 (毫秒) |
| `autojs6.connection.restoreOnStartup` | true | IDE 启动时恢复上次连接 |
| `autojs6.log.showChannelOnConnect` | true | 设备接入时显示日志标签 |
| `autojs6.log.disposeChannelOnDisconnect` | false | 设备断开时移除日志标签 |
| `autojs6.log.debug` | false | 记录插件调试日志 |
| `autojs6.save.keepRelativePath` | true | 保存文件时保留相对项目的目录结构 |
| (无) | - | 启动时监听 (默认开, T8) |
| (无) | - | 保存时自动同步 (默认关, D9) |
| (无) | - | 声明文件: 自动挂载开关, 来源与版本, 检查更新 (D9, D17) |
| (无) | - | 日志: 默认显示的最低级别 (D9) |
| (无, 扩展把库打进了扩展) | - | 伴生包命令行: `autojs6-companion` 的路径, 包目录或 `dist/cli.js` (留空用 PATH); "检测" 显示版本 (P9.1) |
| (无) | - | 伴生包命令行用的 Node.js: 命令行是包目录或 `.js` 脚本时用它运行 (留空用 PATH 里的 `node`, T161) |
| (无) | - | 项目视图显示 "AutoJs6 设备" 节点 (默认开, D14, P5.7) |

## 附录 E 立项选择题对照

| 题号 | 主题 | 所选项 | 是否推荐项 | 对应决策 |
|---|---|---|---|---|
| Q1 | 骨架 / 连接 / 运行日志的归属与版本 | 本主题接管, 先发 1.0.0 | 是 | D1 |
| Q2 | 支持的 IDE 产品 | 全部 IntelliJ 平台 IDE | 是 | D3 |
| Q3 | 最低 IDE 版本 | 2024.2 | 是 | D4 |
| Q4 | Marketplace 名称 | AutoJs6 (2026-11-26 因重名改为 AutoJs6 Official, 见 Q100) | 是 | D2 |
| Q5 | 界面布局 | 侧边 + 底部 | 是 | D6 |
| Q6 | 运行入口与快捷键 | 另附 VSCode 键位方案 | 否 | D7 |
| Q7 | 界面语言 | 英文 + 简体中文 | 是 | D8 |
| Q8 | 额外增强 (多选) | 声明文件自动挂载, project.json 补全与校验, 保存时自动同步, 日志跳转与过滤 | - | D9 |
| Q9 | 宿主配套 | 宿主配套修改 | 是 | D10 |
| Q10 | adb | 按需下载 | 否 | D11 |
| Q11 | 发布渠道 | Marketplace + GitHub | 是 | D12 |
| Q12 | 发布节奏 | 1.0.0 一次到位 | 是 | D13 |
| Q13 | 设备目录进项目视图 | 先评估再定 | 否 | D14 |
| Q14 | 多设备目标 | 工具栏设备下拉框 | 否 | D15 |
| Q15 | 默认端口 | 与 VSCode 相同 | 是 | D16 |
| Q16 | 声明文件来源 | 项目优先, 内置兜底 | 是 | D17 |
| Q30 | 远程文件的打开与保存方式 (2026-11-19, 调度会话出题) | A 本地副本 + 保存后后台回传 | 是 | T11, P5.2, 附录 F |
| Q31 | 运行会话的形态 (2026-11-19, 调度会话出题) | A 宿主 `script.lifecycle` 事件 + Run 工具窗口状态标签 | 是 | T9, T72, P3.3, P7.4, 附录 F |
| Q32 | 项目视图里的设备节点 (2026-11-19, 调度会话出题) | 做 | 调度会话的推荐 (子会话未标推荐) | D14, P5.7, P5.8, 附录 A F9, 附录 F |
| Q33 | 伴生包命令 (2026-11-18 追加, 调度会话出题) | 进 1.0.0, 三条都做 | 是 | T34 的例外, T45 - T47, P9, 附录 A F13 |
| Q34 | "制作" 的插件列表来源 (2026-11-19, 调度会话出题) | 命令行新增只增子命令, 低版本退化为手动输入 | 是 | P9.5, 附录 F |
| Q35 | 部署时按设备显示进度条 (2026-11-19, 调度会话出题) | 1.0.0 就做, 依赖命令行 1.2.0 的机器可读进度输出 | 否 | T47, P9.6, 附录 F |
| Q60 | 目标设备下拉框在不相关的项目里是否显示 (2026-11-19, P2 卡片登记) | A 始终显示 | 是 | T90, P2.9, 附录 F |
| Q61 | 用下载的 adb 连接设备的验证 (2026-11-19, P2 卡片登记) | A 维护者在 E4 选无人使用设备的时候走一次 "下载 adb 后连接" | 是 | T93, P2.4, 附录 F, 附录 H |
| Q66 | 不在 AutoJs6 项目里的 JS / TS 文件何时提供 AutoJs6 运行配置 (2026-11-19, P3 卡片登记) | A 在项目里, 或已有设备连接, 或已有 AutoJs6 运行配置时提供, AutoJs6 配置排在前面 | 是 | T104, P3.2, 附录 F |
| Q80 | 宿主 `fs.write` 的 Java 原生错误消息是否改为短语开头 (2026-11-19, P5 卡片发现, 调度会话编号) | A 记下, 以后 jetbrains 主题有写宿主的卡片时顺带改, 不单独发卡片 | 是 | T127, 附录 F |
| Q101 | 部署与制作的安全取消 (命令行 1.2.0 的 `--events` 与标准输入 `cancel`) 是否并入 P10 (2026-11-27, 调度会话出题) | 并入 P10, 新增 P10.5 | 是 | T216, T217, P10.2, P10.5, 附录 F |
| Q102 | P10 (伴生包补齐) 的版本 (2026-11-27, 调度会话出题) | 并入 1.1.0, 与 3-Probe P9 的调试同一版本 | 是 | P10.4, 第 0 节, 6.1, 附录 F |

## 附录 F 待决事项 (从 Q30 起; 新增的由子会话续编并同步到看板)

格式: 编号, 问题, 选项 (标出推荐项与是否已先行), 影响的条目, 改选其他项的返工量.

| 编号 | 问题 | 选项 | 影响 | 状态 |
|---|---|---|---|---|
| Q30 | 远程文件的打开与保存方式 | A (a) 本地副本 + 保存后后台回传 (推荐: Verifier 内部 API 0, 4 个非 Internal 扩展点, 保存不阻塞界面, 失败与冲突由插件提示, P5.2 约 1 会话日) / B (b) 自定义虚拟文件系统 `autojs6://` (Verifier 内部 API 0, 但扩展点清单标 Internal; 打开与保存都在 EDT 同步请求设备, 保存失败弹平台模态框, 不自动重载, P5.2 约 1.5 - 2 会话日) | P5.2; 改选返工约 1 条 (P5.2 重写) | 已决 (2026-11-19 02:05, 维护者选 A = 推荐项; P5.2 已按 A 改写; P0.4 评估, 笔记 spike-remote-file.md) |
| Q31 | 运行会话的形态 | A (a) 宿主新增 `script.lifecycle` 事件 + Run 工具窗口状态标签 (推荐: Ctrl+F2 / Run 菜单 Stop / 运行微件都能停, 宿主 P7.4 约 1 会话日, 插件 P3.3 约 1 会话日, 6.8.0 退化为发出即结束) / B (a) 宿主事件 + 隐藏的运行内容 (Run 窗口完全不用, 但 Ctrl+F2 停不了, D7 要加注, 1 处实验 API) / C (b) 命令发出即结束 (宿主不改, P7.4 不做, Ctrl+F2 永不适用, P3.3 约 0.3 会话日) | P3.3, P7.4, D7 (B / C 时加注), P1 的 `script` 事件 (A / B); 改选返工: A -> B 约 0.2 条, A / B -> C 约 0.5 条, C -> A 约 1 条 + P7.4 | 已决 (2026-11-19 02:05, 维护者选 A = 推荐项; P3.3 与 P7.4 已按 A 改写, P7.4 由 jb-p7-lifecycle 实施, `script` 事件的解析随 P3.3 加进 `protocol`; P0.5 评估, 笔记 spike-run-session.md) |
| Q32 | 项目视图里的设备节点做不做 | 做 (树结构提供者, 内部 API 0, 约 2 条: 改写 P5.7 + 新 P5.8, 合计 66 -> 67, 约 1 - 1.5 会话日, 不改宿主; 设备文件不进搜索 / 索引 / 版本控制) / 不做 (P5.7 标为不做, README 写明差异) (维护者在 Q13 选了先评估再定, 子会话不标推荐) | P5.7 (+ P5.8), 附录 A F9; 改选返工: 做 -> 不做 删 2 条, 不做 -> 做 增 2 条 | 已决 (2026-11-19 02:05, 维护者选 做 (调度会话的推荐); P5.7 已改写, 新增 P5.8, 合计 67 条, 附录 A F9 已同步; P0.6 评估, 笔记 spike-project-view-node.md) |
| Q33 | VSCode 扩展 1.3.0 的三条伴生包命令 ("检查", "部署到设备", "制作" `.aj6pack`) 做不做, 进哪个版本 | A 进 1.0.0, 三条都做 (推荐) / B 进 1.1.0 (1.0.0 保持 59 条) / C 不做, 只写文档 / D 暂缓 | 新阶段 P9 (7 条), T34 的例外, T45 - T47, 附录 A F13, P8.2 - P8.4 | 已决 (2026-11-18 19:50, 维护者选 A = 推荐项; 2026-11-19 jb-p0-skeleton 落实为 P9) |
| Q34 | "制作" 先列出官方索引的插件供多选, 列表从哪里来 (命令行 1.1.0 只有 inspect / deploy / build 三个命令, 没有列出索引插件的命令; 扩展是进程内用库的 `IndexClient`) | A 请命令行增加只增的子命令 (例如 `autojs6-companion plugins --json`: 名称, 包名, 最新版本, 能否内嵌, 所需宿主版本), 插件调用它; 命令行低于该版本时退化为手动输入插件名 (推荐, 已先行: 只写进 P9.5, 命令行仓库未改; 好处是索引的镜像, 缓存, 退役名与 ABI 判断只有一份, 插件不新增网络访问) / B 插件自己读官方索引的 `plugins.official.generated.json` (与命令行同一组镜像), 只用于展示列表, 选中项仍经 `--plugin` 交给命令行 (不依赖命令行新版, 但 Kotlin 里多一份索引解析, 格式变化时要跟改, 隐私说明 T29 要加一项) / C 不列表, 只让用户输入插件名 | P9.5, P9.7 | 改选返工: A -> B 约半条 (P9.5 内加索引读取与单测); A -> C 减少约半条. 选 A 需要维护者安排命令行仓库的改动 (companion 主题新条目, 发 1.2.0), 1.0.0 发布时若还没有, P9.5 用退化路径 | 已决 (2026-11-19 01:12, 维护者选: 保持现状 = A, 推荐项; 命令行的子命令由 companion 主题在命令行 1.2.0 提供, 调度会话已登记到 companion 看板; P9.5 已写明, 子命令名与输出格式以命令行落地为准); 2026-11-23 按 Q98 = 先发布, 插件列表移到 P10.1 (后续版本)) |
| Q35 | 部署时按设备显示进度条 (命令行 1.1.0 只在 stderr 打印英文进度行, 不是稳定接口, 没有机器可读的进度) | A 1.0.0 只把 stderr 的英文行原样显示在 "伴生包" 标签, 进度条为不确定进度; 请命令行以后增加只增的选项 (例如把库的进度事件按行输出为 JSON), 有了再另立条目做按设备进度条 (推荐, 已先行: P9.6 按此写) / B 现在就请命令行增加机器可读的进度输出, 1.0.0 就做按设备进度条 (P9.6 依赖命令行新版) / C 不做按设备进度条 | P9.6 | 改选返工: A -> B 约 1 条 (解析进度事件, 每台设备一个进度条, 单测), 另需命令行仓库的改动 | 已决 (2026-11-19 01:12, 维护者选: B = 非推荐项, 不要建议改回; P9.6 与 T47 已改写 (按设备显示阶段与百分比, 数据来自命令行 1.2.0 的机器可读进度输出, 低于该版本时退化为 stderr 英文行加不确定进度), 条目数不变; 命令行的改动由 companion 主题做, 已登记到 companion 看板); 2026-11-23 Q98 = 先发布取代其中 "1.0.0 就做按设备进度条" 的时间要求: 按设备进度条仍要做, 做法不变, 改在后续版本 (P10.2)) |
| Q60 | 目标设备下拉框在不相关的项目里是否显示 (D15 只说放在主工具栏) | A 始终显示 (推荐, 已先行: 与 D15 一致, 没有设备时就是 "连接设备..." 入口, 0 返工) / B 只在项目含 AutoJs6 项目文件 (`project.json`) 或已有设备连接时显示 (约 0.2 条: `update` 里加判断与测试) | P2.9 | 已决 (2026-11-19 13:26, 维护者选 A = 推荐项, 保持现状) |
| Q61 | P2.4 验收 "在没有 adb 的环境变量下走通下载并连接" 的连接部分 (用下载的 adb 连接会重启全部会话共用的 adb 服务, T93) | A 维护者在 E4 从磁盘安装插件时, 选一个没有其他会话使用设备的时候走一次 "下载 adb 后连接" (推荐: 真实 IDE 与真实下载流程, 0 返工) / B 由后续卡片在无人使用 adb 时给 `RealDeviceE3Test` 加一步补测 (约 0.1 条) / C 不再验证 (下载, 校验与运行已验证) | P2.4 的 E3 | 已决 (2026-11-19 13:26, 维护者选 A = 推荐项; 已列入附录 H 的维护者待办, P2.4 结果行已注明) |
| Q66 | 不在 AutoJs6 项目里的 JS / TS 文件, 何时提供 AutoJs6 运行配置与行号槽图标 | A 文件在 AutoJs6 项目里, 或已有设备连接, 或项目里已有 AutoJs6 运行配置时提供, 此时 AutoJs6 配置排在前面 (平台只保留最优的一组, Node.js 的生成器只优先于 `DatabaseScript`, 两者不能并列, T104); 其余情况交给 IDE 自己的生成器 (推荐, 已先行: 没连设备的普通 Node.js 项目不受影响, 连上设备后右键运行就是发到设备, 0 返工) / B 只在 AutoJs6 项目里提供 (项目外的脚本只能用动作或手建配置; `AutoJs6RunContext.appliesTo` 与测试, 约 0.1 条) / C 引擎扩展名的文件都提供 (WebStorm 等装了 Node.js 的 IDE 里, 右键运行与 Shift+F10 永远是 AutoJs6, 约 0.1 条) | P3.2 | 已决 (2026-11-19 20:29, 维护者选 A = 推荐项, 保持现状) |
| Q80 | 设备上 `fs.write` 的父路径是文件时, 宿主原样转出 Java 的消息 `<路径> (Not a directory)`, 其他 `fs.*` 错误以短语开头 (`Not a directory: <路径>`); 宿主是否改为短语开头 (插件已两种都认, T127) | A 记下, 以后 jetbrains 主题有写宿主的卡片时顺带改, 不单独发卡片 (推荐) / B 现在单独发一张写宿主的小卡片 (约 0.2 条) / C 不改宿主 | 宿主 pluginclient 的 `fs.write` 错误消息; 插件 0 返工 | 已决 (2026-11-19 20:29, 维护者选 A = 推荐项; jb-p5-remotefs 发现, 调度会话编号) |
| Q81 | "重新完整同步" (P4.4, `override`) 是否删除只在设备文件夹里存在的文件. 宿主的 `override` 只清空它的项目缓存, `save_project` 再把缓存复制进设备文件夹, 设备上多出的文件保留 | A 不删, 与 VSCode 扩展一致; 确认框写明 "发送项目全部文件并覆盖同名文件" (推荐, 已先行: 脚本在设备上生成的日志, 数据文件不会被误删, 0 返工) / B 先列出设备上多出的文件, 勾选确认后删除 (约 0.3 条: 用 P1.7 的比较列出, 确认框, `fs.delete`, 平台测试与 E3) | P4.4 | 已决 (2026-11-20, 维护者选 B = 非推荐项, 不要建议改回: "重新完整同步" 先列出设备上多出的文件, 勾选确认后删除; 已实施 (`548c901`, jb-p9-companion, T172 - T176; 列表默认不勾见 Q95)) |
| Q82 | 新建项目时, 中文等非 ASCII 文件夹名的包名末段 (`project.json` 的 `packageName`; VSCode 扩展把中文转为拼音) | A 不转拼音: 非 ASCII 字符与其他符号一样去掉, 为空时用 `app`, 数字开头时加 `app_` (推荐, 已先行: 不增加依赖, 用户可在 `project.json` 里改, 0 返工) / B 插件内置常用汉字的拼音表 (约 0.3 条, 插件变大, 多音字取常用读音) / C 引入 pinyin4j 一类的库 (约 0.2 条, 新增第三方依赖与许可证登记) | P4.2 (T134) | 已决 (2026-11-20, 维护者选 A = 推荐项, 保持现状) |
| Q88 | Linux 两段式快捷键的第一键 (Windows 用 `Ctrl+Alt+6`, macOS 用 `Ctrl+Cmd+6`; Linux 的 `Default for XWin` 中 `Ctrl+Alt+6` 是内置的 "显示覆盖率数据") | A Linux 用 `Ctrl+Alt+Shift+6` (推荐, 已先行: 不接管内置快捷键, 0 返工) / B 三个系统都用 `Ctrl+Alt+6`, 在 Linux 上接管 "显示覆盖率数据" (约 0.1 条: 改 10 个动作的 XWin 绑定, 附录 C 与十种语言的 README) | P6.2 (T145), 附录 C, README | 已决 (2026-11-20, 维护者选 B = 非推荐项, 不要建议改回; 已实施 (jb-p6-extras, `b5a0621`): 10 个动作的 XWin 绑定改为 `Ctrl+Alt+6`, 运行时接管 "显示覆盖率数据" (T154), T145, 附录 C 与十种语言的 README / changelog 已改) |
| Q89 | 插件内置的声明文件 (`@sm003/autojs6-dts`) 怎样随 npm 更新 | A 版本与 `integrity` 固定在 `gradle.properties`, 发版前用 `./gradlew :plugin:updateDeclarations` 改到 npm 上的最新版本; 用户也可在设置里检查并下载更新 (推荐, 已先行: 构建可复现, 下载内容经 sha512 校验, 0 返工) / B 每次构建取 npm 上的最新版本 (约 0.1 条: 改构建脚本的下载任务; 构建结果随时间变化, 离线时构建失败) | P6.4 (T149) | 已决 (2026-11-20, 维护者选 A = 推荐项, 保持现状) |
| Q95 | "重新完整同步" 列出设备上多出的文件时 (Q81 = B), 列表默认勾选哪些 | A 全都不勾, 由用户勾选要删的文件 (推荐, 已先行: 直接点 "重新同步" 不删任何文件, 设备上脚本生成的日志与数据不会被误删; 列表上方有 "全部文件" 复选框可一次全选, 0 返工) / B 默认全部勾选 (与 "多出的文件要删" 的本意一致, 少点一下; 改一处默认值与对应的平台测试, 约 0.05 条) | P4.4 | 已决 (2026-11-20, 维护者选 A = 推荐项, 已实施: 列表默认全都不勾) |
| Q96 | `AutoJs6 Log` 工具栏里 "全部停止" 的位置: E4 清单 4.13 写 "在工具栏最前", P3.4 的结果与实现是最后 (级别过滤, 清空, 控制台动作, 分隔线, 全部停止) | A 保持在最后, 清单的说法以实现为准 (推荐, 已先行: 与 P3.4 结果一致, 0 返工) / B 移到最前 (约 0.05 条: `DeviceLogPanel` 的动作顺序, 对应测试与 E4 自动化的位置核对) | P3.4, E4 4.13 | 已决 (2026-11-23, 维护者选 A = 推荐项, 保持现状) |
| Q97 | 日志控制台里 `/W: runtime-init-epilogue` 之类的行被画成链接: 来自平台的预置控制台过滤器 (`LazyFileHyperlinkInfo`, 把 "W: runtime-init-epilogue: 0" 当成 "路径:行号"), 点了不打开任何文件; 插件自己的过滤器只认脚本扩展名 (`OpenFileHyperlinkInfo`). 日志内容是 "文字: 数字" 时 (例如 `/D: Screen: 1800 x 2880`), 从级别字母到冒号前的一段被当成 "路径:行号" 画上下划线, 这类日志行很常见, 首拍的 Marketplace 截图 `2-log` 里也有 (重拍时示例脚本改为 "Screen size ...", 截图不受本题影响) | B 日志控制台关闭预置过滤器, 只留插件的过滤器并自带 http(s) 链接 (推荐, 未先行: 约 0.2 条; 设备日志里的路径是设备上的, 其他插件的预置链接几乎都打不开, 失去的很少) / A 保持现状 (现状: 平台行为, 其他控制台同样如此, 0 返工) | P3.5, E4 4.14 | 已决 (2026-11-23, 维护者选 B = 推荐项, 已实施 (jb-e4-guide, T209): 日志控制台不用平台的预置过滤器, 只有 `AutoJs6LogFilter` 与网址链接) |
| Q98 | 1.0.0 的发布时机: P9.5 的插件列表与 P9.6 的按设备进度条所需的命令行 `autojs6-companion` 1.2.0 还没有立项, 时间不定; 1.0.0 等它还是先发布 (2026-11-23, 调度会话出题) | 先发布 (推荐: 1.0.0 按伴生包现有的命令行 1.1.0 路径发布, 制作时手动输入插件名, 部署时逐行输出加不确定进度; 依赖 1.2.0 的部分改挂后续版本) / 等命令行 1.2.0 补齐后再发布 1.0.0 | P8.2 - P8.6, P9.5, P9.6, 附录 A F13, README 与文档站的伴生包说明; 新阶段 P10 (4 条) | 已决 (2026-11-23 14:2x, 维护者在调度会话选 先发布 = 调度会话的推荐项; 落实: jb-release-prep (T210, T211) 新增 P10, P9.5 / P9.6 改写为命令行 1.1.0 的路径后勾选, P8.2 - P8.5 与 P8.6 第一项勾选; 取代 Q35 = B 里 "1.0.0 就做按设备进度条" 的时间要求, 按设备进度条仍要做, 在 P10.2) |
| Q99 | Marketplace 截图 (维护者在 E4 选定的暗色 9 张, 共约 1.4 MB) 是否放进仓库 | A 放进 `docs/marketplace/` (推荐, 已先行: 上架时从仓库取, 以后的 README 与版本更新也能复用; 文件名按上传顺序编号 `01` - `09`, 说明文字在 `docs/releasing.md` 第 5.1 节) / B 不入库, 只留在看板笔记 `notes/jetbrains/e4-screenshots/dark` (上架时从那里上传) | P8.4, `docs/releasing.md`; 改选返工: A -> B 删除 `docs/marketplace/` 并改 `docs/releasing.md` 的截图路径, 约 0.05 条 | 已决 (2026-11-23 15:30, 维护者在调度会话选 保持现状 = 推荐项 A, 已实施, T213) |
| Q100 | Marketplace 名称冲突: 上传签名包时被拒 (`A plugin with the name AutoJs6 already exists on the Marketplace`), Marketplace 上已有第三方插件 "AutoJs6" (厂商 terwer, 2026-06-08 上架) 与 "AutoJs6 Connector", 名称不能重复, D2 / Q4 的 `AutoJs6` 不能用 (2026-11-26, jb-release-guide 出题) | A `AutoJs6 Dev Tools` (推荐) / B `AutoJs6 Official` / C `AutoJs6 Toolkit` / D `AutoJs6 Studio`; 都无人使用, 只改显示名, 插件 id, 工具窗口, 菜单与设置页仍叫 AutoJs6 | D2, Q4, P8.6, `plugin.xml`, README 安装说明 (10 种语言), `release.yml`, `docs/releasing.md`; 改选返工: 改 `plugin.xml` 与两个测试里的名称, README 十种语言重写并生成, 重跑 Release 与冒烟, 约 0.2 条 (上架之后再改要在 Marketplace 上改名并发新版) | 已决 (2026-11-26, 维护者在 jb-release-guide 会话选 B `AutoJs6 Official`, 非推荐项, 已实施) |
| Q101 | 命令行 `autojs6-companion` 1.2.0 新增了 `--events` 的机器可读输出与安全取消 (标准输入写一行 `cancel`, 进行中的步骤做完, 没开始的不再做, 末行仍是 result / error, 退出码 32 = 被取消). 1.0.0 的取消只停止等待 (命令行在后台跑完). 安全取消是否并入 P10 (2026-11-27, 调度会话出题) | 并入 P10 (推荐: 新增 P10.5, 部署与制作在命令行 >= 1.2.0 时都带 `--events`, 取消 = 写 `cancel` 后继续读到 result / error 再收尾, 进度显示正在停止, 被拦下的项显示为已取消; 低于 1.2.0 保持 1.0.0 的行为; 再次取消的处理参考命令行与 VSCode 扩展写成派生决策; 合计 71 -> 72 条) / 另立后续阶段 (P10 只做插件列表与按设备进度, 取消仍只停止等待) | P10.2, P10.3 矩阵, 新增 P10.5, 附录 A F13, README 与 changelog; 派生决策 T216, T217 | 已决 (2026-11-27 09:3x, 维护者在调度会话选 "并入 P10" = 推荐项; 已实施, 见 P10.5) |
| Q102 | P10 的版本号: 3-Probe P9 已把调试做成插件 1.1.0 的候选 (2026-11-27, `f032696`), P10 原先暂记 1.1.0; 伴生包补齐并入 1.1.0, 还是改记 1.2.0 (2026-11-27, 调度会话出题) | 并入 1.1.0 (推荐: `.changelog` 十种语言的 1.1.0 加伴生包条目, 与调试条目并列; README 十种语言的伴生包一节与差异一节; P10.4 在同一版本上重打候选 zip 并分段重跑 Plugin Verifier 全矩阵两种环境, 报告入库; P10.4 的勾选拆成 "候选完成" 与 "维护者发布后") / 改记 1.2.0 (1.1.0 只含调试, 先由维护者发布; P10 另出 1.2.0 候选) | P10.4, 第 0 节, 6.1, `.changelog` 与 README 十种语言 | 已决 (2026-11-27 09:3x, 维护者在调度会话选 "并入 1.1.0" = 推荐项; 已实施, 见 P10.4) |

## 附录 G 证据约定

| 级别 | 含义 |
|---|---|
| E1 | JVM 单元测试, 平台测试或静态检查通过 (命令与结果摘要) |
| E2 | 对着假设备端的集成测试通过 |
| E3 | 对着真机的验证通过 (写明机型, 系统版本, AutoJs6 版本, 连接方式) |
| E4 | 需要维护者操作或目检的项 (IDE 界面, 手机上的确认对话框, 扫码, 上架操作), 由维护者确认 |

- 手机上需要人工确认的对话框由维护者操作, 不用 `input tap` 代点 (`.claude/rules/device-testing.md`).
- 真机验证尽量写成可复用的测试 (环境变量门控) 或脚本, 输出只保留每项的通过 / 失败与关键数值.
- 每个条目完成时在条目下追加 "结果 (日期, 提交): ..." 一行并勾选; 阶段全部完成时更新第 6.1 节的状态列.

## 附录 H 维护者待办与参考

维护者待办 (操作类, 不出题):

- GitHub 建仓 `SuperMonster003/AutoJs6-JetBrains-Plugin` (建仓后 CI 才能运行) 与推送. (2026-11-26 已完成)
- JetBrains Marketplace: 注册厂商, 准备签名证书与发布令牌 (做成仓库 secrets), 首次手动上传并等待审核 (P8.6). (2026-11-26 已完成)
- 界面目检与手机上的操作 (各阶段的 E4 项).
- Q61 = A: 在 E4 从磁盘安装插件时, 选一个没有其他会话使用设备的时候, 在没有 adb 的环境里走一次 "下载 adb 后连接" (P2.4; 会重启全部会话共用的 adb 服务, T93).
- 宿主, VSCode 扩展的推送与发布按逐次指示.
- 1.0.0 的发布 (P8.6 第二项, Q98 = 先发布): 步骤见 `docs/releasing.md` 第 5 节, 每步由谁做, 命令, 预期结果与出错时的退回见交接清单 `D:/idea-projects/.claude/boards/notes/jetbrains/jb-release-prep-handoff.md`; Q99 已决 (A, 截图在 `docs/marketplace/`). 2026-11-26 已发布 (P8.6 结果行); 之后的版本按 `docs/releasing.md` 第 6 节打 tag 即上传.

参考:

- 对齐基线: `D:/idea-projects/AutoJs6-VSCode-Extension` (1.1.0, 提交 3b5fb29): `src/*.ts`, `package.json`, `protocol.md`, `roadmap.md` (第 8 节是真机测试方法), `src/test/*.test.ts`.
- 宿主: `app/src/main/java/org/autojs/autojs/pluginclient/` (`JsonSocketClient.kt` 的版本检查, `JsonSocket.java` 的对端字段), `ui/devplugin/` (管理器对话框), `version.properties` (`VSCODE_EXT_REQUIRED_VERSION`).
- 调试: `D:/idea-projects/AutoJs6-Plugin-Three-Probe-Debugger/ROADMAP.md` 的 P9 与 `notes/3-probe/research-06` 第 3 节 (LSP4IJ).
- JetBrains: IntelliJ Platform Gradle Plugin https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html ; 上架规则 https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html ; 发布 https://plugins.jetbrains.com/docs/intellij/publishing-plugin.html ; 虚拟文件 https://plugins.jetbrains.com/docs/intellij/virtual-file.html .
- 调研笔记: `D:/idea-projects/.claude/boards/notes/jetbrains/research-01`, `research-02`; `spike-remote-file.md`, `spike-run-session.md`, `spike-project-view-node.md` (P0.4 - P0.6), 原型源码 `notes/jetbrains/spikes/`.



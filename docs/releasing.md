# 发布流程

本文件是 ROADMAP P8.5 (D12, T32) 的交付: 签名证书与 Marketplace 令牌的准备, 仓库 secrets, `.github/workflows/release.yml` 的用法, 首次发布的顺序与 Marketplace 表单 (T214). 推送, 建仓, 打 tag 与上架都由维护者逐次操作; 首次上架必须在 Marketplace 网站手动上传 (T32).

## 1. 工作流做什么

| 触发 | 做的事 |
|---|---|
| 推送 tag `v<版本>` | 核对 tag 等于 `gradle.properties` 的 `pluginVersion`; `generate_markdown.py --check` 与 `.python/tests`; Plugin Verifier 全矩阵 (242 起每个大版本的最新正式版, `-PverifyMatrix=full`, 按大版本分 4 组, 每组再分有无可选依赖两种环境, 共 8 台 runner 并行, 见下); `./gradlew build` (全部单测与平台测试), `verifyPluginProjectConfiguration`, `signPlugin`, `verifyPluginSignature`; `publishPlugin` 上传到 Marketplace (仓库变量 `MARKETPLACE_PUBLISH` 为 `false` 时跳过); 建 GitHub Release, 附签名后的 `autojs6-jetbrains-plugin-<版本>-signed.zip` 与 `SHA256SUMS`, 说明取自英文 changelog 的该版本条目 |
| 手动运行 (Actions 页面的 Run workflow, 选 master) | 同样的核对, 校验, 测试与签名, 签名 zip 作为工作流产物 (artifact) 保存; 不上传 Marketplace, 不建 Release. 用于首次手动上传与发布前的演练 |

全矩阵分组的原因: 每个被校验的 IDE 在 runner 上要占 5 - 6 GB (下载与解压), 再加 Plugin Verifier 自己的缓存 (8 个版本约 15 GB), 一台 runner 放不下. 所以 `release.yml` (以及 `build.yml` 手动选 `full` 时) 用 `-PverifySince` / `-PverifyUntil` 把大版本分成 4 组, 每组最多两个版本 (T187): 242 - 243, 251 - 252, 253 - 261, 262 及以后. 最后一组不设上限, 新的大版本会自动落进去; 它有三个版本时, 在两份工作流里把它拆成两组.

两种环境 (1.1.0 起, 3-Probe P9.4): 调试经可选依赖 LSP4IJ 实现, Node.js 自动附加要 JavaScript Debugger, 所以每组都在两种环境下校验 (工作流矩阵的 `optional` 维度). `with` (默认): Plugin Verifier 从 Marketplace 解析 LSP4IJ, 被校验的 IDE 自带 JavaScript 与 JavaScript Debugger. `without` (`-PverifyOptional=without`): Plugin Verifier 离线运行, 不解析 LSP4IJ; 2025.2 及以前改用 IntelliJ IDEA Community (没有 JavaScript 与 JavaScript Debugger), 2025.3 起 IntelliJ IDEA 合为一个发行版, 都自带 JavaScript, 只少 LSP4IJ. 统一版的类型也匹配 2025.3 以前的 Ultimate, `without` 只从 253 起选它 (`plugin/build.gradle.kts` 的 `verifyRangesWithoutOptional`), 所以每组校验的 IDE 数与 `with` 相同, 不会多占 runner 的磁盘. JavaScript Debugger 只经反射使用, 本插件不声明对它的依赖. 日常校验 (`build.yml` 的 daily) 同样两种环境各一台 runner.

任何一步失败都不会上传, 也不会建 Release. Marketplace 不接受重复的版本号: 某个版本已经上传过 (例如首次手动上传的 1.0.0) 时, 打这个版本的 tag 之前先把仓库变量 `MARKETPLACE_PUBLISH` 设为 `false`, 之后删掉它, 让后续版本的 tag 照常上传.

## 2. 签名证书

Marketplace 要求插件 zip 带签名 (见 JetBrains 文档 Plugin Signing: https://plugins.jetbrains.com/docs/intellij/plugin-signing.html). 证书只需要生成一次, 有效期内所有版本共用; 丢失后可以换新证书, 但要在 Marketplace 上同样有效 (自签证书即可, Marketplace 会再用 JetBrains 的证书签一次).

```shell
openssl genpkey -aes-256-cbc -algorithm RSA -out private_encrypted.pem -pkeyopt rsa_keygen_bits:4096
openssl rsa -in private_encrypted.pem -out private.pem
openssl req -key private.pem -new -x509 -days 3650 -out chain.crt
```

- 第一条命令会要求设一个口令 (下面的 `PRIVATE_KEY_PASSWORD`), 第三条会问证书信息 (国家, 组织等, 可填 SuperMonster003).
- `private.pem` 与 `private_encrypted.pem` 是私钥, 不要提交到任何仓库, 不要发给别人; 建议保存在密码管理器或离线位置. `chain.crt` 是公开的证书.

## 3. Marketplace 令牌与厂商

1. 用 JetBrains Account 登录 https://plugins.jetbrains.com, 在个人资料里创建厂商 (vendor) `SuperMonster003` (与 `plugin.xml` 的 `<vendor>` 一致).
2. 在 My Tokens (https://plugins.jetbrains.com/author/me/tokens) 生成一个令牌 (Permanent Token, 作用范围 Plugin Repository), 名称例如 `AutoJs6-JetBrains-Plugin release`. 令牌只显示一次, 立即填进下面的 secret.
3. 令牌只能更新已经存在的插件, 所以第一版必须手动上传 (第 5 节).

## 4. 仓库 secrets 与变量

在 GitHub 仓库的 Settings > Secrets and variables > Actions 里添加:

| 名称 | 类型 | 值 |
|---|---|---|
| `CERTIFICATE_CHAIN` | secret | `chain.crt` 的全部内容 (含 `-----BEGIN CERTIFICATE-----` 与 `-----END CERTIFICATE-----` 两行) |
| `PRIVATE_KEY` | secret | `private.pem` 的全部内容 (含首尾两行) |
| `PRIVATE_KEY_PASSWORD` | secret | 生成私钥时设的口令 |
| `PUBLISH_TOKEN` | secret | 第 3 节的 Marketplace 令牌 |
| `MARKETPLACE_PUBLISH` | variable (不是 secret) | 只在要跳过上传时设为 `false`; 平时不设 |

构建脚本只从这四个环境变量读签名与令牌 (`plugin/build.gradle.kts` 的 `signing` / `publishing`), 不读任何文件; 没有它们时 `build` 与 `buildPlugin` 照常工作, 只有 `signPlugin`, `verifyPluginSignature` 与 `publishPlugin` 需要.

## 5. 首次发布 1.0.0 的顺序

与看板笔记 `jb-p8-release-e4-checklist.md` 第 11 节一致 (那里是摘要). 1.0.0 按伴生包的命令行 1.1.0 路径发布 (Q98 = 先发布, 2026-11-23): 制作时手动输入插件名, 部署时逐行输出加不确定进度; 插件列表与按设备进度条在后续版本 (ROADMAP P10). "谁做" 一栏: "维护者" 是只能由维护者做的 (账号, 证书, 令牌, 上架); "维护者或会话" 是会话在维护者逐次指示后可以代做的. 每一步的命令, 预期结果与出错时的退回, 另见交接清单 (看板笔记 `jb-release-prep-handoff.md`). 1.0.0 已于 2026-11-26 按本节发布 (插件页 https://plugins.jetbrains.com/plugin/36490-autojs6-official, GitHub Release https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/releases/tag/v1.0.0), 下表保留实际经过.

发布前:

| 步 | 做什么 | 谁做 |
|---|---|---|
| 1 | GitHub 建仓 `SuperMonster003/AutoJs6-JetBrains-Plugin` (公开; 不让 GitHub 生成 README, LICENSE 或 .gitignore, 仓库里都已有) | 维护者 |
| 2 | 本地仓库加 remote 并推送 master; 确认 Build 与 Markdown integrity 两个工作流通过 | 维护者或会话 |
| 3 | Marketplace 注册厂商 `SuperMonster003` (第 3 节); 按第 2, 3 节生成签名证书与令牌, 在仓库添加四个 secrets, 并把变量 `MARKETPLACE_PUBLISH` 设为 `false` (第 4 节) | 维护者 |
| 4 | 发布当天 (做第 5, 6 步的那天): 把 `.changelog/lang_*.json` 十个文件里 `v1.0.0` 的 `released_date` (原为 2026/11/20, 2026-11-26 已改为 2026/11/26, 提交 `6f0a185`) 改为当天, 运行 `python .python/generate_markdown.py` 与 `python .python/generate_markdown.py --check`, 提交并推送. `plugin.xml` 的 change notes 取自英文 changelog 并带着日期打进 zip, GitHub Release 的说明也取自这里, 所以这一步在第 5 步之前做; 第 6 步上传之后不再改日期, 否则第 8 步 tag 构建的 zip 与上传的不一致 | 维护者或会话 |

演练与首次上传:

| 步 | 做什么 | 谁做 |
|---|---|---|
| 5 | 在 Actions 页面手动运行 Release (选 master). 这是 `signPlugin` 与 `verifyPluginSignature` 第一次用正式证书运行. 1.0.0 的第一次手动运行 (45770149421) 在这里失败: IntelliJ Platform Gradle Plugin 2.20.1 的 `verifyPluginSignature` 按项目名与版本拼出输入路径, 没有接在 `signPlugin` 的输出上, Gradle 9 报缺少任务依赖; `plugin/build.gradle.kts` 已显式接上, 本地可以用临时证书演练这一步 (第 7 节). 下载产物里的 `autojs6-jetbrains-plugin-1.0.0-signed.zip`, 在一个 IDE 里用 Settings > Plugins > 齿轮 > Install Plugin from Disk 安装并冒烟 (连接一台设备, 运行一个脚本, 看日志; 也可以用 E4 自动化的 `SmokeUiTest`, 见 `docs/e4-automation.md`, 用 `-Pe4.pluginZip=<签名 zip>` 安装这个签名包). 命令行: `gh workflow run release.yml --ref master`, 下载用 `gh run download <运行 id> -n autojs6-jetbrains-plugin-1.0.0-signed -D <仓库之外的目录>`. 新仓库里只由 tag 与手动触发的工作流, 要等推送一笔改动 `release.yml` 的提交后才出现在 Actions 里 (1.0.0: 前两次推送后 `gh workflow run` 返回 404, 推送 `69756e2` 后才能运行) | 维护者或会话 (手动运行与下载可由会话用 `gh` 代做) |
| 6 | 在 Marketplace 网站上传这个 zip, 按第 5.1 节填写并补上截图, 提交审核. 描述, change notes 与兼容版本来自 zip 里的 `plugin.xml`, 不必另写. 上传时 Marketplace 检查名称是否与已有插件重复: 1.0.0 第一次上传时原名 `AutoJs6` 与第三方插件重名被拒 (`A plugin with the name AutoJs6 already exists on the Marketplace`), 按 ROADMAP Q100 改为 `AutoJs6 Official` 后重新推送, 运行 Release 并冒烟. 审核通常需要几个工作日 (1.0.0 上传当天就审核通过并公开, Marketplace 插件 id 36490) | 维护者 |

审核通过之后:

| 步 | 做什么 | 谁做 |
|---|---|---|
| 7 | 在 IDE 的插件市场里搜索 `AutoJs6 Official` (厂商 SuperMonster003; 市场里另有第三方的 `AutoJs6` 与 `AutoJs6 Connector`), 能搜到并能安装 (P8.6 的验收) | 维护者 |
| 8 | 打 tag 并推送: `git tag v1.0.0 && git push origin v1.0.0`. 工作流跑全矩阵校验与签名, 跳过上传 (变量为 `false`), 建 GitHub Release (附签名 zip 与 `SHA256SUMS`). 1.0.0: tag 指向 `5bbb177`, 工作流 45850676427 全部通过; 签名构建可复现, Release 里的 zip 与第 5 步下载并上传的逐字节相同 (Marketplace 上的文件略大, 是它另加了自己的签名) | 维护者或会话 |
| 9 | 删除变量 `MARKETPLACE_PUBLISH` (或设为 `true`), 让之后的 tag 照常上传 (1.0.0: 2026-11-26 已删) | 维护者或会话 |
| 10 | 发布后: 文档站 (提交 `af535c7f` 与 `9fd3290a`, 都未推送) 的 "在 JetBrains IDE 中使用" 一节随文档站的下一次推送公开; 3-Probe P9 (JetBrains 调试) 可按 `docs/debug-integration.md` 开始 | 维护者 (逐次指示) |

### 5.1 Marketplace 表单

上传页 (Upload plugin) 与审核通过后插件页的编辑页 (Edit) 要填的内容. 网页上的字段名与位置以实际页面为准; 没有的字段跳过.

| 字段 | 填写 |
|---|---|
| 厂商 (Vendor) | `SuperMonster003` (与 `plugin.xml` 的 `<vendor>` 一致) |
| 文件 | 第 5 步下载的 `autojs6-jetbrains-plugin-1.0.0-signed.zip` |
| 许可证 (License) | GNU GPL v3 (与仓库的 `LICENSE` 一致); 要填链接时用 https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/blob/master/LICENSE |
| 标签 (Tags) | 从 Marketplace 的固定列表里选最接近的: Tools Integration (首选), Android, JavaScript; 列表里有 Deployment 或 Remote 时也可以加上 |
| 名称, 描述, change notes, 兼容版本 | 不填: 取自 zip 里的 `plugin.xml` (名称 `AutoJs6 Official`, since-build 242, 不设 until-build) |
| 源码 (Source code) | https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin |
| 问题追踪 (Issue tracker) | https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin/issues |
| 文档 (Documentation) | https://github.com/SuperMonster003/AutoJs6-JetBrains-Plugin#readme |
| 截图 | 按下表的顺序上传 `docs/marketplace/` 的 9 张 (1500 x 950, 暗色主题, 英文界面; 设备序列号与二维码文本已遮盖), 每张的说明照抄 |

| 顺序 | 文件 | 说明 (填进 Marketplace) | 画面 |
|---|---|---|---|
| 1 | `01-connect.png` | Connect AutoJs6 devices from the main toolbar: pick the target device or one of the ways to connect | 主工具栏的目标设备下拉框展开: 两台设备, 四种连接方式, 断开全部, 已信任设备 |
| 2 | `02-log.png` | Device logs in the AutoJs6 Log tool window: one tab per device, colored by level, with clickable file:line links | 运行 main.js 后的日志: 各级别着色, 报错行的 `$remote/main.js:7` 链接, 级别过滤按钮 |
| 3 | `03-run.png` | Run a script on a device and follow it in the Run tool window | hello.js 在一台设备上运行完成, Run 工具窗口显示 "Finished in 1.2 s" 与 Open Log |
| 4 | `04-device-files.png` | The AutoJs6 tool window: connected devices and their files | 设备列表 (两台, 局域网) 与设备文件树 (工作目录展开, 文件大小) |
| 5 | `05-project-node.png` | Browse device folders in the Project view and edit device files in the IDE | 项目视图的 "AutoJs6 Devices" 节点展开, 编辑器里打开设备文件的副本 "main.js [Redmi 22120RN86C]" |
| 6 | `06-pull.png` | Pull changes made on the device back into the project | "Pull Changes of Project demo" 对话框: 设备上修改与新增的文件 |
| 7 | `07-diff.png` | Compare a local file with its version on the device before pulling | 差异查看器: 本地与设备上的 hello.js |
| 8 | `08-qr.png` | Let a device connect to the IDE by scanning a QR code | 连接二维码对话框: 网卡, 地址, 一次性令牌的说明 (令牌文本已遮盖) |
| 9 | `09-deploy.png` | Inspect companion packs (.aj6pack) and deploy them to devices over ADB | 伴生包部署对话框 ("Options" 展开) 与 "Companion Pack" 输出标签里的检查汇总 |

截图来自 E4 界面自动化 `ScreenshotsUiTest` (`docs/e4-automation.md`), 原件与亮色一套在看板笔记 `e4-screenshots/`. 界面有明显变化时用它重拍 (`-Pe4.theme=dark`), 替换 `docs/marketplace/` 里同名的文件.

## 6. 之后的版本

1. 改 `gradle.properties` 的 `pluginVersion`, changelog 十种语言加新版本 (`released_date` 写发布日期), 运行 `python .python/generate_markdown.py`, 提交并推送.
2. 打 tag `v<版本>` 并推送. 工作流上传到 Marketplace (更新同样要经审核) 并建 GitHub Release. 变量 `MARKETPLACE_PUBLISH` 已在 1.0.0 发布后删除, 所以 tag 一推送就会上传; 想先核对签名包时, 先在 Actions 手动运行 Release (同一提交的签名构建与 tag 构建逐字节相同), 下载产物核对后再打 tag.
3. 上传失败而 Release 未建时, 修正后删掉远端 tag 再打一次; 上传成功而 Release 失败时, 设 `MARKETPLACE_PUBLISH=false` 后重跑该 tag 的工作流 (Re-run all jobs), 再删变量.

## 7. 本地构建与签名

- 构建: `./gradlew :plugin:buildPlugin` (经构建闸门), 产物 `plugin/build/distributions/autojs6-jetbrains-plugin-<版本>.zip`, 可直接从磁盘安装 (未签名的 zip 也能安装, IDE 只在 Marketplace 渠道检查签名).
- 本地校验: 日常的 `verifyPlugin` 只跑 242 与最新版; 全矩阵 `-PverifyMatrix=full` 可以加 `-PverifySince=<大版本>` 与 `-PverifyUntil=<大版本>.*` 只跑其中一段 (例如 `-PverifySince=262 -PverifyUntil=263.*`); `:plugin:printProductsReleases` 带同样的参数可以先列出会校验哪些版本 (不下载). Plugin Verifier 的缓存放在 `plugin/build/pluginVerifier` (随 `clean` 删除), 不再是默认的用户目录 `~/.pluginVerifier`; 要放到别处时加 `-PpluginVerifierHome=<目录>` (T187). 本机跑全矩阵约需 15 GB 缓存, 另加 Gradle 缓存里每个 IDE 4 - 5 GB 的解压目录.
- 没有可选依赖的环境: 上一条的命令加 `-PverifyOptional=without` (离线, 不解析 LSP4IJ; 2025.2 及以前用 IntelliJ IDEA Community; 缓存目录是 Plugin Verifier 缓存目录加 `-without` 后缀, 因为离线时校验器仍会用缓存里 `with` 下载过的 LSP4IJ), 日常与全矩阵都适用, `printProductsReleases` 加它会列出 Community 的版本. 发布前两种环境都要通过, 第 1 节的工作流会自动跑.
- 本地签名 (可选, 需要第 2 节的文件): 在当前 shell 设 `CERTIFICATE_CHAIN="$(cat chain.crt)"`, `PRIVATE_KEY="$(cat private.pem)"`, `PRIVATE_KEY_PASSWORD=<口令>` 后运行 `./gradlew :plugin:signPlugin :plugin:verifyPluginSignature`, 产物是同目录的 `-signed.zip`. 不要把这些值写进 `gradle.properties` 或任何受版本控制的文件.
- 用临时证书演练签名 (不需要正式证书): 在仓库之外的目录运行 `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out key.pem` 与 `openssl req -key key.pem -new -x509 -days 2 -subj "/CN=local signing test" -out chain.crt` (私钥不加密, 不设 `PRIVATE_KEY_PASSWORD`; Git Bash 里第二条前加 `MSYS_NO_PATHCONV=1`), 再像上一条那样设两个环境变量, 运行 release.yml 的同一条命令 `./gradlew build :plugin:verifyPluginProjectConfiguration :plugin:signPlugin :plugin:verifyPluginSignature`. 2026-11-26 用它确认了 `verifyPluginSignature` 的依赖修正 (本机约 4 分钟). 这样签出的 zip 不能上传, 用完连同临时证书一起删除.

# 发布流程

本文件是 ROADMAP P8.5 (D12, T32) 的交付: 签名证书与 Marketplace 令牌的准备, 仓库 secrets, `.github/workflows/release.yml` 的用法与首次发布的顺序. 推送, 建仓, 打 tag 与上架都由维护者逐次操作; 首次上架必须在 Marketplace 网站手动上传 (T32).

## 1. 工作流做什么

| 触发 | 做的事 |
|---|---|
| 推送 tag `v<版本>` | 核对 tag 等于 `gradle.properties` 的 `pluginVersion`; `generate_markdown.py --check` 与 `.python/tests`; Plugin Verifier 全矩阵 (242 起每个大版本的最新正式版, `-PverifyMatrix=full`, 按大版本分 4 组在 4 台 runner 上并行, 见下); `./gradlew build` (全部单测与平台测试), `verifyPluginProjectConfiguration`, `signPlugin`, `verifyPluginSignature`; `publishPlugin` 上传到 Marketplace (仓库变量 `MARKETPLACE_PUBLISH` 为 `false` 时跳过); 建 GitHub Release, 附签名后的 `autojs6-jetbrains-plugin-<版本>-signed.zip` 与 `SHA256SUMS`, 说明取自英文 changelog 的该版本条目 |
| 手动运行 (Actions 页面的 Run workflow, 选 master) | 同样的核对, 校验, 测试与签名, 签名 zip 作为工作流产物 (artifact) 保存; 不上传 Marketplace, 不建 Release. 用于首次手动上传与发布前的演练 |

全矩阵分组的原因: 每个被校验的 IDE 在 runner 上要占 5 - 6 GB (下载与解压), 再加 Plugin Verifier 自己的缓存 (8 个版本约 15 GB), 一台 runner 放不下. 所以 `release.yml` (以及 `build.yml` 手动选 `full` 时) 用 `-PverifySince` / `-PverifyUntil` 把大版本分成 4 组, 每组最多两个版本 (T187): 242 - 243, 251 - 252, 253 - 261, 262 及以后. 最后一组不设上限, 新的大版本会自动落进去; 它有三个版本时, 在两份工作流里把它拆成两组.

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

0. 核对 changelog 1.0.0 的 `released_date`: 现在写的是定稿日 2026/11/20. 发布日不同时, 改 `.changelog/lang_*.json` 十个文件里 `v1.0.0` 的日期, 运行 `python .python/generate_markdown.py` 后提交 (GitHub Release 的说明与 `plugin.xml` 的 change notes 都取自这里).
1. GitHub 建仓 `SuperMonster003/AutoJs6-JetBrains-Plugin` (公开), 本地仓库加 remote 并推送 master; 确认 Build 与 Markdown integrity 两个工作流通过.
2. 按第 2 - 4 节生成证书与令牌, 添加四个 secrets, 并把变量 `MARKETPLACE_PUBLISH` 设为 `false`.
3. 在 Actions 页面手动运行 Release (master), 下载产物里的 `autojs6-jetbrains-plugin-1.0.0-signed.zip`, 先在一个 IDE 里用 Settings > Plugins > 齿轮 > Install Plugin from Disk 安装并冒烟 (E4 清单).
4. 在 Marketplace 网站上传这个 zip (Upload plugin: 许可证选 GPL-3.0, 与仓库的 LICENSE 一致; 分类 Tools Integration 或 Code tools, 标签例如 AutoJs6, Android, automation), 补上截图 (E4 清单里的截图列表) 与源码链接, 提交审核. 描述与 change notes 来自插件 zip 里的 `plugin.xml`, 不必另写. 审核通常需要几个工作日.
5. 审核通过并在 IDE 的插件市场里能搜到 `AutoJs6` 之后, 打 tag 并推送: `git tag v1.0.0 && git push origin v1.0.0`. 工作流会跑全矩阵校验, 签名, 跳过上传 (变量为 `false`), 建 GitHub Release.
6. 删除变量 `MARKETPLACE_PUBLISH` (或设为 `true`).

## 6. 之后的版本

1. 改 `gradle.properties` 的 `pluginVersion`, changelog 十种语言加新版本 (`released_date` 写发布日期), 运行 `python .python/generate_markdown.py`, 提交并推送.
2. 打 tag `v<版本>` 并推送. 工作流上传到 Marketplace (更新同样要经审核) 并建 GitHub Release.
3. 上传失败而 Release 未建时, 修正后删掉远端 tag 再打一次; 上传成功而 Release 失败时, 设 `MARKETPLACE_PUBLISH=false` 后重跑该 tag 的工作流 (Re-run all jobs), 再删变量.

## 7. 本地构建与签名

- 构建: `./gradlew :plugin:buildPlugin` (经构建闸门), 产物 `plugin/build/distributions/autojs6-jetbrains-plugin-<版本>.zip`, 可直接从磁盘安装 (未签名的 zip 也能安装, IDE 只在 Marketplace 渠道检查签名).
- 本地校验: 日常的 `verifyPlugin` 只跑 242 与最新版; 全矩阵 `-PverifyMatrix=full` 可以加 `-PverifySince=<大版本>` 与 `-PverifyUntil=<大版本>.*` 只跑其中一段 (例如 `-PverifySince=262 -PverifyUntil=263.*`); `:plugin:printProductsReleases` 带同样的参数可以先列出会校验哪些版本 (不下载). Plugin Verifier 的缓存放在 `plugin/build/pluginVerifier` (随 `clean` 删除), 不再是默认的用户目录 `~/.pluginVerifier`; 要放到别处时加 `-PpluginVerifierHome=<目录>` (T187). 本机跑全矩阵约需 15 GB 缓存, 另加 Gradle 缓存里每个 IDE 4 - 5 GB 的解压目录.
- 本地签名 (可选, 需要第 2 节的文件): 在当前 shell 设 `CERTIFICATE_CHAIN="$(cat chain.crt)"`, `PRIVATE_KEY="$(cat private.pem)"`, `PRIVATE_KEY_PASSWORD=<口令>` 后运行 `./gradlew :plugin:signPlugin :plugin:verifyPluginSignature`, 产物是同目录的 `-signed.zip`. 不要把这些值写进 `gradle.properties` 或任何受版本控制的文件.

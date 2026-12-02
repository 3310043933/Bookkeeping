# 简记账（原生 Android）

一个使用 Kotlin + Jetpack Compose 编写的本地记账应用，最低支持 Android 6.0（API 23）。

## GitHub 自动编译和下载

推送到 `master` 或 `main` 后，`.github/workflows/android-release.yml` 自动执行单元测试、构建 release APK、固定证书签名、签名校验，创建草稿并上传 APK 与 SHA-256 文件后正式发布 GitHub Release。也可以在 Actions 页面手动运行。首次发布成功后，固定下载链接：

[下载最新 APK](https://github.com/3310043933/Bookkeeping/releases/latest/download/SimpleLedger.apk)

### 双击自动提交、推送和发布

双击项目根目录的 `自动推送.cmd` 即可。它会检查当前分支（仅允许 master/main）、合并冲突、待提交文件、远程连接及推送权限，然后自动提交当前源码修改并推送；如果代码已经提交过，则直接推送已有提交。提交说明默认使用更新时间，也可通过 `自动推送.cmd -Message "修复备份导出"` 指定。

推送会触发本项目现有 GitHub Actions 自动测试、编译、固定签名并发布最新版 Release，不需要本地再手工创建 Release 或标签。成功后自动打开 Actions 页面。四项 `ANDROID_*` 签名 Secrets 仍需提前配置；推送成功与云端打包成功是两个阶段，最终以 Actions 绿色成功状态为准。

没有新修改且远程已是同一提交时不会创建重复版本。存在敏感文件、合并冲突或远程分支领先时脚本停止，不会强制覆盖；提交失败不会继续推送，推送失败保留本地提交，再次双击可以重试。脚本自动提交项目中未被忽略的修改和新增源码，不会处理其他项目。入口保留执行结果供查看，不会自动关闭窗口。

集成测试：`powershell -NoProfile -ExecutionPolicy Bypass -File .\tests\push-and-release.tests.ps1`。测试仅操作自动创建的本地临时仓库，不访问真实 GitHub。CI 和发布工作流都会执行这些测试。

在仓库 Settings → Secrets and variables → Actions 中创建以下四个 Repository secrets：

| Secret 名称 | 应填写内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 签名证书文件（`.jks` 或 `.keystore`）的 Base64 编码，不是文件路径 |
| `ANDROID_KEYSTORE_PASSWORD` | 证书的 Store password |
| `ANDROID_KEY_ALIAS` | 证书中的 Key alias（密钥别名） |
| `ANDROID_KEY_PASSWORD` | 该别名对应的 Key password；与证书密码相同时也需要填写 |

仅创建一个任意名称的 Secret（例如 `MYSELF`）不足以配置此工作流。Secret 值不要提交到源码或发到聊天里；证书原文件也需要自行备份。GitHub 的 `GITHUB_TOKEN` 自动提供，不需要另建个人访问令牌。

Windows 可将证书编码后直接复制到剪贴板，再粘贴到 `ANDROID_KEYSTORE_BASE64` 的 Secret 值中（将下面路径替换成真实证书路径）：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('D:\path\signing.jks')) | Set-Clipboard
```

也可以在项目目录运行 `powershell -ExecutionPolicy Bypass -File .\scripts\Prepare-GitHubSigning.ps1 -KeystorePath 'D:\path\signing.jks'`。脚本只把编码复制到剪贴板，不显示证书内容，也不生成含密码的文件。

设置入口：[仓库 Actions Secrets](https://github.com/3310043933/Bookkeeping/settings/secrets/actions)。工作流已经声明 `contents: write` 用来创建 Release，无需额外创建 Token。若仓库或组织策略禁用 Actions，需要先由仓库管理员启用。

首次发布：补齐四项 Secrets → `git push origin master` → 打开 [Actions](https://github.com/3310043933/Bookkeeping/actions) → 等待绿色成功状态 → 在 [Releases](https://github.com/3310043933/Bookkeeping/releases/latest) 下载 `SimpleLedger.apk`。如果缺少 Secrets，检查步骤会直接提示缺少的名称，不会发布未签名安装包。

发布标题从 APK 版本自动生成，例如“简记账 v3.12 · 构建 #编号”，标签为 `build-编号-重试次数`，说明来自 `.github/release-notes.md` 并附带版本、构建编号及源码提交。需要手动发版时，也可把相同说明作为 Release 描述，选择包含本次代码的分支，并上传**已签名且验证通过**的 `SimpleLedger.apk`；不要把未签名 APK 当作安装包发布。

参考“简验证”的配置，所有分支更新和 Pull Request 都会执行独立 `Source checks`，不需要发布 Secrets；推送主分支会额外执行签名发布。两个流程使用相同的固定版本工具和 Android SDK。发布前再次运行发布脚本测试，校验安装包、SHA-256、证书指纹和发布数据，创建草稿、上传四项附件后才标记为最新版。旧版 Release 不会被覆盖或删除；每次成功推送更新后，最新下载链接会自动指向新版本。

Release 附件包括 `SimpleLedger.apk`、`SimpleLedger.apk.sha256`、`SIGNING_CERTIFICATE.txt`（公开证书指纹，不是私钥）和 `RELEASE_DATA.json`。发布失败时后续步骤停止；上传失败会保留草稿供检查，上一公开版本继续可用。工作流只读取本仓库的 `ANDROID_*` 签名 Secrets，不使用“简验证”的证书。

发布脚本可用 `py -3 -m unittest discover -s tests -p test_release_publish.py -v` 在本地验证；测试使用合成 APK 和模拟 GitHub CLI，不访问真实仓库。

### 本机固定签名与填写向导

本机正式签名资料保存在源码目录之外的 `D:\p\signing\SimpleLedger`。`simpleledger-release.keystore` 是正式证书，`signing-credentials.clixml` 是使用当前 Windows 用户 DPAPI 加密的密码，`simpleledger-public.cer` 是可公开的证书。不要删除或重新生成正式签名，否则旧版本无法直接覆盖更新。加密密码文件只能由当前 Windows 用户在当前系统解密；换电脑或重装系统前，请从向导中把密码另外保存到自己的安全位置，并备份证书原文件。

在本项目目录打开 PowerShell，运行：

也可以直接双击 `scripts/Configure-GitHubSigning.cmd` 启动相同向导。

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\Setup-GitHubSigning.ps1
```

打开仓库 Secrets 页面，按向导每次提示的 NAME 新建一项，并把剪贴板内容粘贴到 Secret 输入框。四项值会依次自动复制，密码不会显示在终端或聊天中。原有 `MYSELF` 可以保留，但本工作流不使用它。

如已安装并登录 GitHub CLI，可运行 `powershell -ExecutionPolicy Bypass -File .\scripts\Setup-GitHubSigning.ps1 -Mode Upload`，将四项数据直接上传到 `3310043933/Bookkeeping`，无需手工逐个粘贴。

`scripts/New-ReleaseSigning.ps1` 用于首次生成证书，默认拒绝覆盖已有签名；本机已生成，不要再次生成。`scripts/Sign-ReleaseApk.ps1` 可对本地 unsigned release APK 做 16KB 对齐、固定签名和验证，用于手动上传 Release；签名文件与产物均放在源码目录之外。

自动构建的 Android versionCode 使用 `100000 + GitHub run number`，用于后续覆盖升级。每次成功构建创建独立 Release 并标记为最新，附件始终命名 `SimpleLedger.apk`。如果旧手机安装的是此前的 debug 签名版本，新证书与旧签名不同就无法直接覆盖：先用应用内备份保存账目，再迁移安装并恢复，切勿未备份就卸载。

## 功能列表

- 记录每天消费了什么、金额、分类和备注，也支持收入记录
- 今日消费合计、今日记录与全部记录
- 一次选择多张图片（最多 12 张），缩略图预览与移除
- 图片 URI 持久权限，重启应用后仍可显示已选图片
- 支持 OpenAI、DeepSeek、Google Gemini、Anthropic Claude、阿里云通义千问的真实多图识别
- 左侧抽屉管理模型 Key、切换当前模型，并直达各厂商官方 Key 页面
- API Key 使用 Android Keystore 加密后保存在本机
- 识别结果使用固定 JSON 数组：店家、商品、主要描述、金额、日期、一级分类、二级分类；多条结果以表格展示，可勾选需要的记录后批量保存
- 自动按“店家-商品”生成标题，并将主要描述写入备注
- 保存最近 50 次模型请求的状态、耗时、指令和原始响应
- 可在应用内编辑识别指令，并查看实际发送给模型的完整指令
- 已选择的图片支持点击全屏放大预览
- 删除的账目先进入侧栏回收站，可右滑恢复；永久删除需要二次确认
- 现代化 Material 3 视觉：统一圆角、渐变总览卡、层次化账目卡与轻量页面/数字过渡动画
- 图片识别支持“识别后确认”和“后台识别、自动保存”两种方式
- 后台识别使用持久化顺序任务队列，重启后重新连接系统任务并恢复等待、运行、成功或失败状态；失败任务可重试或删除，单次请求失败不会取消后续任务
- 侧栏“自动记账”支持每天、工作日及每月指定日期的固定收入/支出，后台执行并在启动时自动补记
- 后台识别队列使用紧凑入口并可打开全屏管理；全部记录支持添加时间/事件日期排序；统计分类支出包含环形饼图
- 记账分类支持多行展示，金额使用数字键盘；全部记录支持分类过滤；统计支持收入/支出多选并联动全部图表，饼图图例可查看具体金额
- 日期使用日期选择器录入，支持一键设为今天；统计均按账目日期计算
- 月视图日历跟随顶部月份，点击日期可查看当天明细；年视图每月一组，左侧显示所属周收支合计，右侧列出各周金额并可展开明细
- 周按星期一所属月份归组，每月第一个星期一开始算第 1 周，之前的日期归上个月最后一周；年度仍按自然年计算，年初有账目的上年 12 月跨年周单独展示本年部分，避免年度总额漏算或重复
- 账目图片会复制到应用私有目录保存，删除相册源图后仍可预览和用于 AI 识别
- 本地持久化，无需登录、无需网络

## 备份与恢复（v3.11）

左侧菜单 → 备份与恢复 → 导出备份，在系统文件选择器中保存 ZIP。备份包含全部账目（含回收站）、可读取的关联原图、分类、自动记账规则和识别指令。不包含 API Key、请求日志和本机后台任务，换机后需要重新配置 Key。原图字节直接归档，不重新压缩。v3.13 起，历史图片因原图删除或相册权限失效而无法读取时，会保留全部账目并导出其余图片，明确提示缺失图片和受影响账目数量；清单中的 `missingImages` 及账目中的 `missingImageUris` 保存缺失信息。导出不会修改本机账目或删除原有图片关联；已丢失的图片本身无法从链接恢复。读取失败的图片先在临时缓存中处理，不会向 ZIP 写入半张图片；缓存或目标文件写入失败仍会报错，不会假报成功。

从文件恢复时，需要确认替换现有数据，不会合并账目。恢复先检查版本、数据字段与图片完整性，再复制图片到当前设备的应用私有目录并重建关联。异常文件校验失败不覆盖原账本；写入期间有回滚保护，若进程中断，下次打开时恢复写入前的数据。原有 API Key 保留，当前设备任务历史也保留。

有待处理或正在运行的识别任务时，请等它们完成再备份/恢复。备份文件包含个人账目和图片，请自行妥善保管。当前单份备份支持最多 1GB 解压数据，清单最大 32MB，关联图片少于 20000 张。

v3.11 开始，新建后台任务在提交前保存元信息，启动时与 WorkManager 状态核对；系统任务已经清理时会尝试从已保存账目判断是否完成，否则显示可重试的失败状态。系统重跑同一任务时，已保存的结果不会重复写入。此项不恢复旧版本从未落盘的任务卡片。成功/失败任务可删除历史；等待和运行中的任务保留在队列中。系统“强行停止”应用后，后台执行仍受 Android 限制，重新打开后再继续调度。

验证命令：`gradlew.bat testDebugUnitTest assembleDebug`。单元测试覆盖带图片及回收站记录的备份往返、Key 排除、自动记账与指令恢复、空账本、异常归档、缺图拒绝、恢复中断回滚、任务元信息重读及已保存任务标识。设备文件选择器及真实系统进程重启仍需真机验证。

## 图片识别说明

点击首页左上角菜单，填写并选择一个模型厂商。选择多张图片后，应用会先在本地压缩图片，再调用所选厂商的视觉接口，识别餐食名称和分类。

个人测试场景下 Key 会由 Android Keystore 加密并仅存放在本机。正式公开分发应用时，仍建议通过自己的后端转发请求，避免终端设备中的 Key 被提取或滥用。

## 运行

1. 使用 Android Studio 打开项目根目录。
2. 等待 Gradle Sync 完成。
3. 选择 Android 6.0 以上模拟器或真机运行 `app`。

项目使用 JDK 17、Gradle 8.13 和 Android Gradle Plugin 8.13。

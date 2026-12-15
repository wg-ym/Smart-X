# Smart X · 上课与作业提醒

一款 Android App：登录学习通账号 → 自动获取课表、课程进度、作业与考试 → 按你设置的提前量提醒你。

> 本 App 通过内嵌 WebView 让你自己登录学习通，只保存登录后的 Cookie 用于调取接口，**不保存账号密码明文**。请仅用于个人学习管理。

当前版本：**v1.0（Smart X）**

## 功能

- **登录**：内置 WebView 打开学习通登录页，登录成功后自动抓取 Cookie；登录失效会提示重新登录。
- **课表同步**：带 Cookie 调用学习通课表接口，逐周抓取后合并，解析成「星期 + 节次 + 周次 + 校区」的课程时段。
- **课表周视图**：7 天 × 节次网格，按周次过滤，今天所在列高亮；色块里印这门课的真实起止时间与校区。
- **待办页**：正在上的课 / 下一节课倒计时 / 今天的全部课程（带校区）；下面是可以自己新建的提醒任务 —— 标题、备注、到期时间、提前多久提醒（不提醒 / 到点 / 提前 5·10·15·30·60·120 分钟）、关联课程，勾选完成后折叠进「已完成」。
- **待办写进课表**：勾上「显示在课表」的待办会在周视图对应时间画一条半透明待办条。
- **进度页**：每门课的任务点进度条与百分比、作业清单（已完成 / 待批阅 / 未交）与状态徽章、考试安排与剩余时间；未交作业可点「去交」在 App 内打开作业页；有的课作业挂在「任务」页上，也会抓取并单列为「课程任务」。
- **课程详情**：查看一门课的所有上课时间、校区、用的哪套作息，并单独设置这门课的提前提醒时间。
- **提醒**：AlarmManager 精确闹钟 + 高优先级通知，支持响铃与震动，通知正文带校区与教室；上课提醒、待办提醒、截止提醒走三套彼此独立的通知渠道与开关；未交作业与未结束考试在截止前 24 小时与 2 小时各提醒一次；开关机、时区变化后自动重排。
- **设置**：默认提前量、响铃 / 震动、开学日期、总周数、多套作息时间（每门课可单独指定）、批量粘贴作息、导出同步原始数据。
- **外观**：6 套主题色预设 + 自定义色相 / 饱和度、液态玻璃卡片开关与不透明度、自定义背景图（静态图或 GIF 动图）与不透明度、明暗模式（跟随系统 / 浅色 / 深色），全部即时生效。
- **检查更新**：每次启动 App 自动静默检查一次，有新版本时设置页「关于」卡里显示版本号、更新说明与「下载更新」按钮；也可手动点「检查更新」。数据来自 GitHub 仓库 `wg-ym/Smart-X` 的 latest release（`https://api.github.com/repos/wg-ym/Smart-X/releases/latest`），下载 APK 后交给系统安装器安装；仓库没有 release 时视为「已是最新版本」，不报错。

## 安装

1. 到本仓库的 [Releases](https://github.com/wg-ym/Smart-X/releases) 页面下载最新的 `Smart X v1.0` APK（`SmartX-v1.0.apk`）。
2. 安装时若系统提示「未知来源应用」，按提示允许一次即可。
3. 打开 App → 设置页点「登录学习通」，在内置页面里完成登录。
4. 首次进入会自动同步一次课表；之后可在课表页右上角点「同步」手动刷新。

提醒依赖系统的「闹钟和提醒」权限，Android 12+ 建议授予；未授予时提醒会退化为非精确提醒，通知文案会写明「系统可能稍晚送达」。

## 使用要点

- **作息时间**：学习通接口返回的作息时间不一定等于你学校的真实作息（常见是早自习 + 每天 11 节那套）。同步后在设置页核对每节课的起止时间；与真实课表不一致时，可以逐节改，也可以用「批量粘贴作息」一次粘贴整份作息（一行一节，如 `08:45-09:30`，支持 `8:45-9:30`、`8:45~9:30`、`8:45至9:30`、`0845-0930`，空行和 `#` 注释会被忽略）。
- **多校区 / 多套作息**：解析到多个校区作息时会自动分组，也可以在设置页「按课程指定作息」里为某门课手动指定；网格高度按最多的那套作息铺。
- **课表同步失败**：设置页可以「导出同步原始数据」，把文件发出来就能定位问题。
- **进度抓取**：进度、作业、考试由隐藏的 WebView 逐页打开学习通真实页面抓取，第一次抓取需要 1~3 分钟；抓取超时时会保留已拿到的课程名单并提示。
- **提醒开关**：「上课提醒」总开关只管课程；待办提醒与截止提醒走各自的通知渠道，不受它影响，可在系统通知设置里单独控制。
- **检查更新**：新版安装包下载到 `Android/data/com.example.smartlife/files/updates/`，下完点「安装」由系统安装器接手；下载完成后不会自动安装。

## 隐私与数据

- 账号密码只在学习通官方登录页里输入，App 不读取、不保存。
- 本地只保存登录后的 Cookie（SharedPreferences `smart_life_session`）与课表、待办、进度等数据（SharedPreferences `smart_life_data`，单份 JSON），不联网上传到任何第三方。
- 检查更新只访问 GitHub 的公开 API 与 Release 下载地址，只在你确认检查 / 启动时自动检查一次时联网，不发送任何账号信息。
- 权限：通知（`POST_NOTIFICATIONS`）、精确闹钟（`SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`）、开机自启（`RECEIVE_BOOT_COMPLETED`）、网络、安装更新（`REQUEST_INSTALL_PACKAGES`）。

## 已知限制

- 学习通接口不是公开 API，可能随官方改版失效；解析器做了多路兜底，但**无法保证长期可用**。失效时仍可在设置页手动维护作息与待办。
- 进度 / 作业 / 考试抓取依赖学习通网页结构（侧边栏 → iframe → DOM）：官方改版时页面导航这一步可能失效，失败时界面会明确报错并留档页面，不会静默显示空列表。
- 作业列表页不显示截止时间，需要逐条打开详情页；为了把请求数压在上限 60 次以内，目前只对「未交」作业查截止时间（待批阅 / 已完成的不显示截止时间，也不会排截止提醒）。
- 「任务」页的课程任务不给截止时间，因此只展示、不参与截止提醒。
- 学习通的教务域不能带 Cookie 直连，抓取走真实 WebView 页面，需要保持登录态有效。
- 液态玻璃不是真实模糊：Compose 没有系统毛玻璃 API，卡片是「半透明 surface + 斜向高光 + 1dp 白边」，通透感来自底下的背景层。玻璃不透明度调到 0% 时卡片完全透明，文字可读性会变差。
- 背景图会压到长边 2160px、JPEG 90 后存进 App 私有目录；GIF 不压缩（按文件头 `GIF87a` / `GIF89a` 判断，不看扩展名），进入后台时暂停播放。
- 7 天课表在较窄屏幕上需要横向滚动。
- 没有引入 `material-icons`，图标位均为文字按钮。
- 本地开发环境模拟器没有外网，学习通抓取成功路径需要在有网真机上验证。

## 技术选型

| 方面 | 选择 | 原因 |
| --- | --- | --- |
| 语言 / UI | Kotlin + Jetpack Compose + Material3 | 声明式、状态驱动，周视图网格易于自绘 |
| 持久化 | SharedPreferences + 单份 JSON | 数据量只有几十条课程，省掉 Room 的依赖与迁移成本 |
| 序列化 | kotlinx.serialization | 编译期生成，无需反射 |
| 闹钟 | `AlarmManager.setAlarmClock` 优先，逐级降级到 `setExactAndAllowWhileIdle` / `setAndAllowWhileIdle` | 上课提醒必须准点，且后台不被省电策略压掉 |
| 网络 | `HttpURLConnection` + `org.json` | 请求量极小，不引入 okhttp / retrofit |
| 导航 | 手写状态切换 + 玻璃底栏 | 只有 4 个主页面 |
| 玻璃效果 | 自绘半透明卡片 + 背景层 | Compose 无系统毛玻璃 API |
| HTML 解析 | 自带轻量扫描器（无 jsoup） | 只需按 class / 属性取部分节点 |
| 最低版本 | minSdk 29 / targetSdk 37 | Android 10 及以上 |

## 目录结构

```
app/src/main/java/com/example/smartlife/
├── MainActivity.kt                 唯一 Activity，初始化服务并挂载 主题 + 背景 + AppRoot
├── model/                          课程、时段、校区作息组、待办、进度、外观等纯数据模型
├── schedule/ScheduleCalculator.kt  纯函数课表计算（周次、下次课、倒计时、按课取作息）
├── data/                           JSON 编解码 + SharedPreferences 仓库
├── session/                        学习通登录 Cookie 保管
├── chaoxing/                       WebView 登录 + 课表接口调用与解析 + 进度/作业/考试/任务抓取
├── reminder/                       AlarmManager 闹钟 + 通知 + 开机重排（上课 / 待办 / 截止三套）
├── updater/                        检查更新（GitHub Release）+ 下载与安装
├── di/ServiceLocator.kt            极简服务定位器
└── ui/                             全部 Compose 界面（课表、待办、进度、设置、外观、内置浏览器）
```

## 构建与测试

需要 Android SDK（compileSdk 37）与 JDK。

```powershell
$env:JAVA_HOME="D:\Android Studio\jbr"
gradlew.bat --offline assembleDebug        # 构建 APK
gradlew.bat --offline testDebugUnitTest    # 单元测试
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

单元测试为纯 JVM，当前共 134 个用例：课表计算、多校区作息、真实响应解析、课表/进度/作业/考试/任务/移动版课程列表解析、截止提醒、JSON 编解码、提醒时刻计算、周次文案、更新检查。

## 更新日志

### v1.0（Smart X）

- 应用名 Smart X，新图标，版本号 `versionCode = 13` / `versionName = "1.0"`。
- 新增检查更新：启动时静默检查一次 + 设置页「关于」卡手动检查；从 GitHub Release 读取版本号与 APK，支持下载进度显示、下载完成后交给系统安装器。
- 课表、待办、课程进度 / 作业 / 考试 / 课程任务、多校区作息、批量粘贴作息、三套独立提醒、液态玻璃外观与 GIF 背景图。

## 调试技巧（开发用）

- 单测里 `org.json` 需要真实实现：android.jar 里的是桩，已加 `testImplementation(libs.org.json)` 与 `testOptions { unitTests { isReturnDefaultValues = true } }`。
- 验证闹钟：`adb shell dumpsys alarm | grep 'com.example.smartlife'` 看 `origWhen` 是否等于「开始 / 到期时间 − 提前量」；验证时用 `am kill`，不要用 `am force-stop`（会清掉已排闹钟）。
- 验证通知渠道：`adb shell dumpsys notification --noredact | grep smart_life_`，静音渠道 `mImportance` 应为 3 且 `sound=null`；通知渠道的 importance 创建后不可改，升级只能换新渠道 id。
- 验证截止提醒：同一条作业应看到两条 `action.DEADLINE_REMINDER`（`origWhen` 相差约 22 小时）。
- 抓取课程列表时看日志：`移动版课程列表 mooc1.chaoxing.com?type=2：N 门`（权威名单）、`课程列表 <host>：N 门`（桌面版补任务点进度）。
- 核对设备上装的是不是新构建：`python docs/fixtures/apk_has_strings.py <apk> "<界面文案>"`。

# Smart X · 上课与作业提醒

一款 Android App：登录学习通账号 → 自动获取课表与课程 → 上课前按你设置的提前量提醒你。

> 本 App 通过内嵌 WebView 让你自己登录学习通，只保存登录后的 Cookie 用于调取课表接口，**不保存账号密码明文**。请仅用于个人学习管理。

## 版本规划

| 版本 | 内容 | 状态 |
| --- | --- | --- |
| v1.0 | 学习通登录 + 课表展示 + 课前提醒 | 已完成 |
| v1.1 | 修复真机反馈的 5 个 bug：账号名抓错、只抓到本周、节数固定 12 不可改、改作息课表不刷新、多校区不同作息；新增「导出同步原始数据」 | 已完成 |
| v1.2 | 用真实账号响应修掉「时间整体错位一节」「校区读不到」；作息时间改为自动抓取；液态玻璃外观（主题色 / 背景图 / 不透明度 / 明暗模式） | 已完成 |
| v1.3 | 修复详情页排版崩坏、状态栏遮挡标题、底部导航改液态玻璃胶囊；新增「批量粘贴作息」（接口不返回真实作息时的正解） | 已完成 |
| v1.4 | 「今日」改为「待办」：今天要上的课 + 自建提醒任务 + 待办可显示在课表；背景图支持 GIF 动图 | 已完成 |
| v1.5 | 新增「进度」tab：课程任务点进度 + 作业清单与状态 + 考试安排与剩余时间；未交作业/未结束考试按截止时间自动提醒 | 已完成 |
| v1.5.1 | 修「立即抓取」报「没解析出任何课程」：课程列表改为三个候选地址轮试 + 等卡片渲染 + 不依赖隐藏 input 的兜底解析 + 失败自动留档页面 | 已完成 |
| v1.5.2 | 真机定位到「立即抓取」失败的两个真因：Cookie 整串写入只生效第一段、迟到的 `onPageFinished` 抢先唤醒下一次加载（读到 `about:blank`）；补全诊断日志 | 已完成 |
| v1.5.3 | 修「Python程序设计这类课显示成没有作业」：它的作业挂在「任务」页而不是「作业」页，新增 `tasks` 独立通道 | 已完成 |
| v1.5.4 | 修 4 个真机问题：课程只识别出 5 门（懒加载 + 只试第一个地址）、点「打开课程」没反应、App 不在后台就不发通知、关于卡「功能范围」折行 | 已完成 |
| v1.5.5 | 修 3 个真机问题：课程越抓越少（改成边滚边收）、静音待办后台不发通知（静音渠道换新 id、importance 2→3）、进度页点课程打开了别的课的课表（改为一律打开学习通网页） | 已完成 |
| v1.5.6 | 修「抓不到任何课程 / 课程数量一直不变」：课程名单改用移动版 `courselistdata` 接口（一次返回全部 10 门，静态 HTML），并修掉「同步永远只重抓上次那 5 门」的 bug | 已完成 |
| v1.5.7 | 修「还是显示没抓到任何课程进度」：整轮抓取被总超时掐断时，已拿到的课程名单不再被丢弃（并且桌面版页面在名单已到手时只滚 4 屏、不试完四个候选地址） | 已完成 |
| v1.0（Smart X） | 改名 Smart X、换新图标、版本重新从 1.0 起算；新增「检查更新」（从 GitHub Release 读取最新版本与 APK，可下载并交给系统安装器） | 已完成 |

### v1.5.1 改了什么

1. **修「立即抓取」报「没解析出任何课程」**。排查过程把外部原因逐条证伪：页面没有改版（线上 HTML 与本地夹具 md5 完全一致）、`s=` 换成无效值页面依旧完整、视口 1x1 到 1211 宽都渲染出 10 张课程卡、移动 UA 无影响、关掉图片加载无影响、卡片在 `domcontentloaded` 后 1 秒内就已存在。真正的问题是 App 侧只有一次机会：只试一个 URL、`onPageFinished` 一到立刻读 DOM、结构稍有不同就全盘失败。
2. **课程列表改成三个候选地址轮试**：带 `s=` 的、不带 `s=` 的、`/mooc2-ans/visit/interaction`。KDoc 里改正了早前「`s=` 过期后没有课程卡片」这个**没有证据的说法**（实测换成无效值页面依然完整）。**不要加 `i.chaoxing.com/base`**：那是个人空间外壳页，课程卡片在它的 iframe 里，取外壳 HTML 永远解析不出课程。
3. **等课程卡片渲染再解析**：`waitForCourseCards` 轮询 `document.querySelectorAll('input.courseId').length` 直到大于 0，上限 `CARD_WAIT_MS = 6000`（列表页是 JS 填充的，实测 1~3 秒）。等到之后再重读一次 `outerHTML`，避免 `onPageFinished` 时 DOM 还是空壳。
4. **兜底解析 `parseCourseListLoose`**：不再依赖 `input.courseId` 锚点，改为从「进入课程」链接 `stucoursemiddle?courseid=..&clazzid=..&cpi=..` 里提 `courseid/clazzid/cpi`，课程名与教师从 `course-name` / `color3` 的 `title` 或标签内文字取。**名称和教师只在数量与课程数完全相等时才按顺序贴，否则留空**；**刻意不解析任务点进度** —— 没有块边界，按顺序配对会把隔壁课的进度安到这门课上（这个坑踩过）。
5. **抓取失败自动留档**：把当时拿到的页面写进 `progressdump/course-list-<时间戳>.html`，文件头注释写明 URL、时间、`onPageFinished` 时的长度、等待卡片后的长度、`courseId` 锚点数量，并声明「只含页面 HTML，不含 Cookie」。只保留最近 3 份。失败提示也改成「已把页面留档到 progressdump 目录，发回来就能定位。」
6. 单测从 110 条增到 **114 条**，新增 4 条钉住兜底解析（删掉 hidden input 后严格解析为空、兜底能得 10 门；能读出 clazzId/cpi/名称；绝不凭空造任务点进度；垃圾 HTML 返回空）。

### v1.5.2 改了什么

真机上点「立即抓取」拿到完整日志之后，找到了 v1.5.1 仍然失败的**两个真因**，都在 `chaoxing/ProgressSync.kt`：

1. **Cookie 是整串写进去的，实际只生效第一段**。`CookieManager.setCookie(host, cookie)` 的第二个参数按 `Set-Cookie` 的值解析，遇到 `;` 就把它后面的内容当属性丢掉 —— 也就是说传整串 `source=""; fid=1733; _uid=...; xxtenc=...; ...` 进去，**只有 `source=""` 被设上**，`_uid` / `xxtenc` 这些真正决定登录态的键全丢了。改为按 `;` 拆开、逐条 `setCookie(host, "k=v")`，现在日志会打 `已写入登录 Cookie：16 条 × 4 个域名`。
2. **迟到的 `onPageFinished` 会抢先唤醒下一次加载**。`WebViewClient` 的回调是全局的：第一个候选地址超时之后，那次导航仍然会完成并回调，于是**下一个候选地址的等待被立刻唤醒**，读到的却是 `about:blank`（留档里只有 39 个字符的 `<html><head></head><body></body></html>`）。三个候选地址因此全部「秒回空页」。修法有两层：
   - `onPageFinished` 里比对地址（`looksLikeArrival`，同源 + 路径前缀一致才认），对不上的只打一条 `忽略无关的 onPageFinished：<地址>（在等 <地址>)`；
   - 超时后主动 `stopLoading()` 掐断那次导航，并在拿到 HTML 之前用 `location.href` 复核一次（新增 `readHref`），不是 `http` 开头就判「页面没有真正打开」。
3. **失败原因不再是「原因未知」**。`loadHtml` 现在会把三种故障分开记账：`地址无效`、`等了 15 秒没加载完`、`页面已打开但读不出内容`，`onReceivedError` 里补上 `网络错误 <code> <desc>` 并打日志。真机上实测已经能看到 `错误 -2 net::ERR_NAME_NOT_RESOLVED`（模拟器没有外网，见下）。
4. **抓取撞登录墙时不再把整个 App 切成未登录**。`AppViewModel.syncProgress` 的 `NotLoggedIn` 分支原先硬写 `_isLoggedIn.value = false`，会让课表页也变成「先去登录」。改为按本地会话的真实状态刷新，只提示「学习通登录已失效，请点下面的「登录学习通」重新登录后再抓。」
5. 版本号 `versionCode = 7` / `versionName = "1.5.2"`，单测仍为 **114 条全绿**。

### v1.5.3 改了什么

起因：您提到「Python程序设计这门课的作业结构跟其他课程不一样」。用真实账号逐页核对后确认属实 —— 这门课的「作业」页是 `0/0 暂无作业`（整页 HTML 只有 7665 字节），它的作业以「任务」的形式挂在**任务页**（`mobilelearn.chaoxing.com/page/active/stuActiveList`）上，有 8 条进行中。原实现会把这类课显示成「这门课没有作业和考试」，看起来像抓漏了。

1. **新增 `CourseProgress.tasks` 通道**，与 `works` 分开存。不混进 `works` 的理由：任务页不给截止时间，混进去会让「未交 N 条」把没有截止时间的任务也算成欠交，还会污染截止提醒。
2. **`ProgressParser.parseTaskList`**：只认带 `taskuserid` 属性的 `li`，标题取 `p.overHidden2`。**「已结束」区的条目刻意不抓** —— 那些只有 `activeid`，且全是过期签到 / 选人，抓来只会变噪音。
3. **`ProgressSync` 多开一次「任务」iframe**：与「作业」「考试」一起在课程首页上一次性点出来（`loadUrl` 之后侧边栏就没了，所以必须先在首页点齐）；只在 `works.isEmpty()` 时才去加载任务页，避免每门课都多花一次请求。`MAX_LOADS` 从 40 提到 **60**（每门课基础 4 次 + 任务页 1 次，40 次连 10 门课都撑不住）。
4. **界面**：折叠态多一行「课程任务 N 条」；展开后在考试下面多一个「课程任务（N）」小节，并写明「这门课的作业挂在「任务」页上，学习通不给截止时间，要按自己的节奏完成。」空态判断也把 `tasks` 算进去，不再误报「没有作业和考试」。
5. `AppDataCodec` 升到 **version 6**（`StoredProgress.tasks`，复用 `StoredWork`），旧数据读进来 `tasks` 为空，不影响。
6. 版本号 `versionCode = 8` / `versionName = "1.5.3"`，单测 **119 条全绿**（新增 4 条任务页解析 + 1 条编解码往返）。

### v1.5.4 改了什么

1. **课程只识别出 5 门**。根因有两个：①课程列表页的卡片是进入视口才渲染的，`onPageFinished` 那一刻只拿到首屏；②`loadCourseCatalog` 在**第一个**能解析出课程的候选地址上就 `return`，后面两个地址根本没试。改法：遍历全部候选地址、**取条数最多的那一份**（每个地址都打一行 `课程列表 <host>：N 门（M 字符，K 张卡）`），并在每次读取前调用新增的 `triggerLazyLoad`，分 6 段 `scrollTo` 滚到底再滚回顶部，把懒加载的卡片逼出来。
2. **点「打开课程」没有任何反应**。根因：`AppRoot` 里写的是「本地课表里有这门课才跳详情」，而纯线上课（人工智能应用基础、信创产业导论、大学英语进阶…）全都没有排课，于是点了等于什么都没发生。改法：`ProgressActions.onOpenCourse` 的签名从 `(String) -> Unit` 改成 `(CourseProgress) -> Unit`；有排课仍然跳 App 内的课程详情，没有排课就打开学习通的课程首页（`stucoursemiddle?courseid=&clazzid=&cpi=&ismooc2=1&v=2`）。按钮文案也从「查看课程详情」改成「打开课程」，因为两种去向都可能发生。
3. **不在后台就不发通知**。根因：`setExactAndAllowWhileIdle` 在国产 ROM 和省电策略下会被压到进程启动时才投递。改法：新增统一入口 `armStrong`，三级降级 —— 先 `setAlarmClock`（系统级闹钟，会显示在状态栏，最不容易被压），失败退 `setExactAndAllowWhileIdle`，再失败退 `setAndAllowWhileIdle`，每级都留日志并返回**实际**排上的模式。三条链路（上课 / 待办 / 截止）全部走这个入口。
4. **关于卡「功能范围」折行、只剩「进度」孤零零占一行**。根因：`LabeledRow` 是「标签在左、数值右对齐」，长串会折成两行、右对齐后又只剩最后一个词挂在右边。改法：这一项改成上下两行（标签一行、内容一行），`版本` 仍然用 `LabeledRow`。
5. 单测仍是 **119 条全绿**（本次改动集中在 IO 与排版，没有新增纯逻辑）。

### v1.5.5 改了什么

1. **课程越抓越少（5 门 → 4 门）**。v1.5.4 引入的回归：当时是「先滚到底、再滚回顶部、然后只读一次 DOM」，而课程列表是虚拟列表，滚回顶部后底部已渲染的卡片会被回收，读到的比不滚还少；同时兜底解析只在严格解析为空时才跑，所以「严格 4 门、兜底 10 门」这种部分成功反而被丢掉了。改法：删掉 `triggerLazyLoad`，换成 `collectCoursesByScrolling` —— 边滚边读，每滚一屏就读一次 DOM 并把结果按 `courseId` 合并进同一张表（`mergeFrom` 只补空字段）；严格解析与兜底解析**每次都跑、全部并入**，不再二选一。滚动用可视高度增量（`vh * 0.8`）而不是整页高度分份，因为懒加载会让 `scrollHeight` 越滚越长。
2. **只留通知、关掉声音与震动的待办，后台到点了没有通知**。根因是「静音」这个通知渠道的 importance 是 `IMPORTANCE_LOW`，LOW 渠道的通知会被系统折叠、后台时还可能被推迟投递。改法：静音渠道的 importance 从 `LOW`（2）提到 `DEFAULT`（3）——声音与震动由渠道自己的 `setSound(null, null)` / `enableVibration(false)` 关掉，与 importance 无关，所以「安静但状态栏必须有」就是这个组合。**注意**：渠道的 importance 创建后不可修改，同 id 删掉重建也没用（Android 会把旧设置还回来，实测日志连着三轮都是「旧 importance=2 … 重建为 3」，读回来仍是 2），所以静音渠道换了新 id（`smart_life_class_reminder_silent_v2` / `smart_life_todo_reminder_silent_v2`），并顺手删掉旧 id 的渠道免得系统设置里出现两个同名渠道。
3. **点进度页里的课程，打开了另一门课的课表**。根因：`AppRoot` 里是「本地课表里有这门课才跳本地详情页，否则打开学习通网页」，而进度页抓到的 `courseId` 会撞上本地课表里另一门课的 id —— 于是点「大学生健康教育」跳进了完全另一门课的详情页。这种「打开错课」比「没反应」更误导，所以改成**一律打开学习通的课程网页**（进度页的数据本来就来自学习通）；本地课表的详情页仍然从「课表」页进。**顺带修了一个相关的错位隐患**：兜底解析 `parseCourseListLoose` 原来是「id 与名字数量相等才按顺序贴」，实测每门课在页面上有 2~3 条 `stucoursemiddle` 链接、只有最后一条带课程名，按顺序贴只要多/少一条链接就会整体串位；现在改成**按 `<a>` 块内配对**（块内同时取 id 与名字），单测钉住了「删掉第一门课的名字，其余 9 门名字仍然正确」。
4. 单测 **121 条全绿**（新增 2 条：`looseParsePairsNameInsideOwnBlock`、`looseParseReadsAllCourseNames`）。

### v1.5.6 改了什么

1. **「这次直接显示未抓取到任何课程，课程数量还是没变」**。查下来是两个问题叠在一起：
   - **名单来源不对**。桌面版课程列表页（`/visit/interaction`）是虚拟列表、卡片懒渲染，怎么滚都拿不稳（真机 5 门 → 4 门 → 0 门）。你给的 `https://mooc1.chaoxing.com/course/phone/courselisthead?passed=1` 是个外壳页，真正的名单由它里面 `courseList.js` 去请求 `https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata?type=2` 拿回来 —— **这个接口返回纯静态 HTML，一次列出全部 10 门课**（7605 字节，每门课一行 `<li courseid=… clazzid=… personid=…>`，里面直接带 `dt.courseName` 和 `dd` 教师名）。现在以它作为权威名单。
   - **同步范围被旧的课程清单锁死了**。`runScrape` 里原来是「只要上次存下来的 `courseIds` 非空，就只抓这些」—— 所以第一次只抓到 5 门之后，以后再怎么同步都只重抓那 5 门，**数量永远不会涨**。改成以本次抓到的清单为准，只有清单完全抓不到时才退回旧列表。

   两者合并后的流程：移动版名单（10 门）打底，再用桌面版页面补上「任务点进度」（这个接口不给进度，所以进度条仍来自桌面版那块有 `任务点进度: N/N` 的卡片），合并按 `courseId` 走 `mergeFrom`（只补空字段）。移动版接口拿不到课程时，才完全退回到桌面版那套。

2. **接口与解析**：`ProgressParser.parsePhoneCourseList(html)` 解析 `li[courseid]` + `li[clazzid]`（缺任一个就跳过 —— 页面上还有文件夹、草稿这类列表项），`personid` 作 `cpi`，名字取 `dt.courseName`，教师取第一个 `dd`。它**不解析任务点进度**（没有就是没有，不编）。

3. 单测 **125 条全绿**（新增 4 条：`phoneListReturnsAllCourses`、`phoneListSkipsItemsWithoutCourseAndClass`、`phoneListHasNoTaskPoints`、`blankPhoneListIsEmpty`）。

### v1.5.7 改了什么

1. **「还是显示没抓到任何课程进度」**。v1.5.6 换用移动版接口后，名单其实已经能拿到，但整轮抓取有 90 秒总超时（`TOTAL_TIMEOUT_MS`），而补「任务点进度」那一步要加载**四个候选地址**、每个还逐屏滚动 20 次 —— 光这一步就能耗掉 40 秒以上，真机上很容易把整轮拖到超时被掐断。被掐断时 `state.courses` 还是空的，于是界面只剩一句「没有抓到任何课程进度」，明明已经拿到的 10 门课名单跟着一起蒸发了。
2. 改法三条：
   - 移动版名单一拿到就**先填进 `state.catalog`**，不再等到最后才合并；`Scrape.toResult()` 里 `courses` 为空但 `catalog` 非空时，返回 Success（课程名、教师、任务点进度都在），不再报失败。
   - 桌面版页面只用来补进度数字，所以**拿到第一份有内容的就停**（不再把四个候选地址全试一遍），滚动上限也从 20 屏降到 `PROGRESS_SCROLL_STEPS = 4`。
   - 整轮超时现在是**可见的**：`withTimeoutOrNull` 返回 null 时会加一条提醒「抓取超时（180 秒），只拿到了前一部分课程」并打 `W ProgressSync: 总超时：已拿到 N 门课程`。以前超时完全静默，这是这次最难查的地方。
   - 总超时本身也从 **90 秒提到 180 秒**（`TOTAL_TIMEOUT_MS`）：10 门课每门至少 4 次页面加载，加作业详情与课程列表，真机上跑满要两分钟上下，90 秒太紧，会稳定在中途被掐断。
3. 另外：抓取中途超时只交「抓完的那几门」会让课程数凭空变少，所以 `toResult()` 会把还没抓完的用课程清单里的条目补齐（有课程名/教师/进度，没有作业考试明细）。
4. 单测仍是 **125 条全绿**（本次改动在抓取时序与超时兜底，没有新增纯逻辑）。

### Smart X v1.0 改了什么

1. **改名与图标**：应用名从「Smart Life」改为 **Smart X**（`app_name`），Gradle 根项目名改为 `SmartX`；图标换成新的 X 鲸鱼图标（`docs/app-icon.webp` 生成 5 个密度的 `mipmap-*/ic_launcher.webp` 与 `ic_launcher_round.webp`，自适应图标的前景/背景改为 `drawable-xxxhdpi` 位图，去掉单色层）。版本号重新起算：`versionCode = 13` / `versionName = "1.0"`。
2. **检查更新**：设置页「关于」卡里新增「检查更新」按钮。`updater/UpdateChecker.kt` 用 `HttpURLConnection` + `org.json` 读 `https://api.github.com/repos/wg-ym/Smart-X/releases/latest`（仓库地址来自 `BuildConfig` 的 `UPDATE_OWNER` / `UPDATE_REPO`，换仓库只改 `app/build.gradle.kts` 两行）：
   - 版本号取 `tag_name`，和 `BuildConfig.VERSION_NAME` 逐段数字比较（`versionParts` 先去掉 `-beta` / `+build` 这类后缀，避免 `1.2.3-beta.1` 被切成 `[1,2,3,1]` 误判成更新）；
   - 404（仓库还没发过 release）视为「已经是最新版本」，不报错；
   - 发现新版本后显示版本号、更新说明与安装包大小，点「下载更新」把 APK 下载到应用私有外部目录 `Android/data/com.example.smartlife/files/updates/`（先写 `.part` 再重命名，并校验字节数），下完点「安装」交给系统安装器（`FileProvider` + `REQUEST_INSTALL_PACKAGES`，没有「安装未知应用」权限时会先跳到系统授权页）；
   - 每次启动 App 会静默检查一次更新（`autoCheckUpdateIfNeeded()`，一个进程只查一次）：有新版本才在「关于」卡里出现版本号与「下载更新」按钮；已是最新或网络失败都保持安静，不弹提示、不重试。手动「检查更新」按钮仍然保留。下载完成后**不会自动安装**。
3. **隐私清理**：`chaoxing/ProgressSync.kt` 的课程列表候选地址去掉了写死的账号 `s=` 会话参数（不带参数的地址同样返回完整列表）；4 个测试夹具里的真实姓名 / uid / `vc3` 已替换为占位值。`.gitignore` 补上 `/app/build`、`/.kotlin`、`/docs`、`/shot_*.png`、`/ui_shot_*.png`、`*.log`。
4. 单测 **134 条全绿**（新增 `updater/UpdateCheckerTest.kt` 9 条：版本号比较、后缀处理、非法输入）。

### v1.5.2 已知问题（尚未修）

1. **模拟器没有外网，抓取成功路径始终未验证过**：`emulator-5554` 的 `dumpsys connectivity` 是 `PARTIAL_CONNECTIVITY`，`ping 8.8.8.8` 与 `ping passport2.chaoxing.com` 都是 100% 丢包，宿主机却能连通。装上 v1.5.2 之后在模拟器里点「立即抓取」，日志已经能明确报 `net::ERR_NAME_NOT_RESOLVED` —— 说明诊断链路是通的，但「真拿到课程」这一步只能在有网的真机上验。
2. **登录态需要您在本机重新登录一次**：`CookieManager` 里的会话和 SharedPreferences 里存的可能已经过期（v1.5.2 修好了写入方式，但写进去的仍是那份旧 Cookie）。请在 App 里点「登录学习通」重新走一次登录，让 `LoginActivity` 拿到新会话，再点「立即抓取」。

### v1.5 改了什么

1. **课程学习进度**：新增「进度」tab（底部四格：课表 / 待办 / 进度 / 设置）。同步后每门课显示任务点进度条与百分比（如「信息设计 任务点 34/34 · 100%」），数据取自学习通课程列表卡片里的 `任务点进度: N/N`。**没有任务点的课不会画成满进度** —— 真实数据里「人工智能应用基础」这类纯课上没有进度条，早期版本把 `totalPoints = 0` 算成 100%，界面画出满格进度条加「任务点 0/0 · 100%」，纯属误导；现在 `CourseProgress.hasTaskPoints` 为 false 时只显示一行「这门课没有任务点进度」。
2. **作业清单与状态**：每门课可展开看全部作业，带状态徽章（已完成 / 待批阅 / 未交）。同名作业按 `workId` 区分 —— 真实数据里同一门课有两条都叫「AIGC生成思维导图」的作业（一条未交、一条待批阅），早前用标题当唯一键会把它们合并成一条。未交的作业带「去交」按钮，点了在 App 内 WebView 打开作业页（地址里带 `enc`/`openc`，依赖 `.chaoxing.com` 域的登录 Cookie，丢到外部浏览器会得到「无权限的操作」）。
3. **考试安排与剩余时间**：考试列表页只给「剩余 114 小时 25 分钟」这种相对时间，解析时按同步时刻换算成绝对时间再显示，到期后不再当作待办考试。
4. **按截止时间自动提醒**：未交作业与未结束考试各排两条闹钟 —— 提前 24 小时（`DEADLINE_LEADS` 里的 `24 * 60`）与提前 2 小时各一次，理由只提前一天容易被忽略、只提前两小时来不及做。走独立的第三条通知链路（`DeadlineReminderReceiver`），与上课提醒、待办提醒互不影响，**同样不受「上课提醒」总开关影响**。
   - 修掉的一个真 bug：同一条作业的两条闹钟如果 requestCode 只按 `work:<id>` 算，会共用一个 PendingIntent，后一条覆盖前一条、只剩一条能响。现在 `DeadlineReminder.requestKey = "$key@$leadMinutes"`，`ReminderIds.ofDeadline(requestKey)` 保证两条拿到不同 requestCode，`dumpsys alarm` 能同时看到 23:59 与次日 21:59 两条。
5. **抓取链路（这一版的实现要点）**：学习通的教务/课程域名**不能带 Cookie 直连** —— 实测 `mooc2-ans.chaoxing.com/visit/interaction`、`mooc1.chaoxing.com/mooc2/work/list` 全部 302 回登录页。所以用隐藏 WebView 走真实页面：先加载课程列表页拿「课程名 / courseId / clazzId / cpi / 任务点」，再对每门课加载 `mooc1.chaoxing.com/visit/stucoursemiddle?...`（**不带 `enc` 只会得到 633 字节空页**），在页面里点侧边栏的「作业」「考试」，读出 iframe 的 `src` 再加载，最后从 DOM 取 HTML 交给纯函数解析器。请求预算：课程列表 1 次 + 每门课最多 3 次 + 未交作业详情各 1 次，硬上限 40 次。

### v1.4 改了什么

1. **「今日」改「待办」**：底部第二个 tab 从「今日」改名为「待办」，页面结构是「今天的课」+「待办」两块。今天的课沿用原来的卡片与列表（带校区、倒计时）；下面是可以自己新建的提醒任务，每条可设标题、备注、到期时间、提前多久提醒（不提醒 / 到点 / 提前 5·10·15·30·60·120 分钟）、关联哪门课，以及**是否显示在课表周视图里**。
2. **待办可选显示在课表**：勾上「显示在课表」并且设了时间，课表周视图会在对应时间点画一条半透明待办块（`primary` 22% 填充 + 1dp 边框 + 首行「待办 HH:mm」），按时间落在第几节、画在课程块之上，不遮挡课程本身。
3. **待办提醒走独立通道**：新增 `TodoReminderReceiver` 与 4 个待办专用通知渠道（响铃 / 震动 / 响铃+震动 / 静音），和上课提醒分开 —— 这样在系统设置里可以单独关掉上课提醒而保留自己的备忘。**待办提醒不受「上课提醒」总开关影响**，那个开关只管课程。
4. **背景图支持 GIF 动图**：选图时按文件头 `GIF87a`/`GIF89a` 判断（不看扩展名），是 GIF 就原样复制字节到 `background.gif`（不重新压缩，否则帧数据会被破坏），非 GIF 才走原来的限尺寸 + 压 JPEG 路径。渲染侧用 `ImageDecoder` + `AnimatedImageDrawable`，配自建的 `Drawable.Callback` 只重跑绘制不触发重组；跟随生命周期 `ON_START` 播放、`ON_STOP` 暂停；像素预算限制在屏幕像素的 2 倍，超出按比例 `setTargetSize`。背景不透明度与玻璃开关对 GIF 同样生效。
5. 顺带修复：Kotlin 字符串模板里 `$var` 紧跟中文会被当成标识符的一部分（`"还有 $span到期"` → `Unresolved reference 'span到期'`），已改成带空格，并给 `AppDataCodec` 的待办字段加了逐项净化（标题空白丢弃、时间解析失败置空、提前量越界回默认）。

### v1.3 改了什么

1. **详情页排版崩坏**（体育Ⅰ / 思想道德与法治 把文字挤成竖排一列）：根因在 `CourseDetailScreen.kt` 的 `SessionLine` —— 原本是 `Row { Column(weight(1f)) ; Text(周次) }`，右侧周次那个 `Text` 既没有宽度约束也没有 `maxLines`，周次串一长（十几项）就抢走几乎全部宽度，把左边压成逐字换行。其它课周次是「每周」或「第 17-17 周」所以看不出问题。现在改成单列纵向排（星期+节次 / 时间+地点 / 作息 / 周次右对齐），并从根上压缩周次文案：`compressWeeks()` 会把连续段折成区间，「第 5、6、7、8、9、10、12、14、16、17 周」变成「第 5-10、12、14、16-17 周」。顺带修了 `weekRangeText` 的一个逻辑错误：原来只有「所有时段都每周」才算每周，一门课有一段每周上、另一段只在 5-17 周时会被误报成「第 5-17 周」，现在是「任一段每周即每周都上」。
2. **「返回 / 课程详情」被系统通知栏遮住**：详情页和外观页是全屏覆盖、不走 `Scaffold`，`MainActivity` 又调了 `enableEdgeToEdge()`，标题栏直接画到状态栏下面。`TitleBar` 新增 `statusBarInset: Boolean = false` 参数，详情页与外观页传 `true`（加 `statusBarsPadding()`），Scaffold 内的页面保持原样不重复加内边距。
3. **底部三个控件改液态玻璃**：新建 `ui/appearance/GlassBottomBar.kt`，悬浮胶囊 + 半透明 + 斜向高光 + 1dp 白边 + 选中项高亮动画，替换掉原来的 `NavigationBar`。底栏浮在内容上，所以玻璃透明度给了下限（`alpha * 0.9 + 0.25`），否则课程块文字会透过底栏干扰阅读；关掉玻璃开关时退化为实色。
4. **批量粘贴作息**（这是第 4 条「时间不对」的正解）：先说结论 —— **学习通接口不返回你学校的真实作息**。我用你导出的原始数据逐项核对过：`lessonTimeConfigArray` 给的是「06:15 起、早自习 + 每天 11 节」那套，而你在课表页看到的是「08:45 起、10 节」；整份 56 KB 响应里搜 `08:45` / `09:30` / `10:30` / `13:30` / `18:50` **出现次数全是 0**，`schools` 是空数组，`config` 只有 `{"conflictStyle":1}`。也就是说 App 无法凭这份数据算出真实时间，自动抓取这条路在当前接口下走不通。所以改成给「一个一个改太慢」这个真问题解锁：设置页作息卡片底部新增「批量粘贴作息」，弹出多行输入框（一行一节 `08:45-09:30`），支持全角横杠/波浪号/`至`/`0845-0930`/空格分隔，空行和 `#` 注释行忽略，实时显示「识别到 N 节」，出错按你看到的行号报「第 N 行：…」，保存时整表一次性替换。设备实测：把 10 节改成 9 节后，课表色块时间立刻跟着变，磁盘也落盘。

### v1.2 改了什么

1. **上课时间整体错位一节**（真机反馈「时间不对、只能一节节手改」的根因）：真实响应 `lessonTimeConfigArray` 是 13 项，前 11 项有效、末尾两项是空串，而第 `[0]` 项 `06:15-08:00` 是**早自习行**不是第 1 节（`earlyMorningSection=1`）。旧解析器把 11 个非空项**紧凑重排**成第 1..11 节，位置信息全丢，于是第 1 节被认成 06:15，后面每节都错。现在 `parseTimeConfigArray` 按位置解析（空串留 `null` 占位、只裁尾部空项、中间有洞就整表回退），`stripEarlySlots` 按 `earlyMorningSection` 丢掉表头早自习行，`offsetOf()` 恒返回 0。真实数据核对：第 1 节 `08:15-09:00`，第 12 项 `20:10-20:55`，课表用到 1..10 节。
   - 顺带修了一个坑：`stripEarlySlots` 最初多写了一条 `slots.size < early + maxLength 就不裁` 的判断，而真实 `maxLength=12`、数组只有 11 项（真正在用的是 `existMaxLength=10`），导致整表不裁、第 1 节又变回 06:15。**不能再拿 maxLength 当门槛。**
2. **校区读不到**：真实响应里**没有** `campusLessonTimeConfigArray`，`curriculum` 里也没有 campus 字段；校区藏在每节课 `lessonArray[i].extend` 里，是个**被转义的 JSON 字符串**：`"{\"campus\":\"光谷东校区\",...}"`。新增 `readCampus(lesson)` 专门解 `extend`，解析到 `CourseSession.campus`，然后课表色块（块高三节以上）、今日页、课程详情、设置页「识别到校区」、提醒通知正文都会显示校区。
3. **作息时间自动抓取 + 课程去重**：`courseId` 原来取 `lessonConfigUuid`，但真实数据里**每段排课都不同**（「基础应用英语Ⅰ」3 段排课 3 个 uuid），导致课程数虚高成 11 门、单课提醒各存一份。现在优先取数字 `courseId`，取不到才退回课程名 —— 同一门课合并成 7 门。
4. **真实响应回归测试**：新增 `app/src/test/java/com/example/smartlife/RealResponseParsingTest.kt` 12 个用例，全部跑在真实响应夹具 `app/src/test/resources/chaoxing-week14.json` 上。之前 30 多个单测全绿但真实数据一接上就整体错位，原因就是测试数据是按自己的理解造的 —— 这批用例就是为了让这种事不能再发生。
5. **液态玻璃外观**：新增外观页（设置 → 外观 → 自定义外观），可调主题色（6 套预设 + 色相/饱和度自定义）、玻璃开关与不透明度、背景图（相册选图，复制进私有目录并压到长边 2160px、JPEG 90）、背景不透明度、明暗模式（跟随系统/浅色/深色）。全部即时生效，不需要重启。
   - 说明：Compose 没有系统级毛玻璃 API，`LiquidGlassCard` 实际是「半透明 surface + 斜向高光 + 1dp 白边」，视觉上的通透感来自底下铺的 `AppBackground` 背景层，不是真实模糊。
6. **两个白烧预算的候选 URL 删掉了**：真实导出证实 `/curriculum/index` 与 `/pc/curriculum/index` 都返回 **HTTP 404**，候选从 7 条缩到 5 条。

### v1.1 改了什么

1. **账号名显示成「首页」**：`USER_NAME_JS` 里删掉了过宽的 `.name` 选择器，`document.title` 兜底改成按 `-` `|` `—` 切第一段，并加了 12 个词的黑名单（首页/学习通/个人空间/消息/通知/课程/空间/超星/登录/我的/home/Home），长度限制 2..20，含 `-`/`|` 一律丢弃；取不到就留空，界面回退显示「已登录」或 Cookie 里的账号 id。
2. **同步后只看得到本周**：原来逐周抓取的判据是 `parsed.inferredWeeks`，而真实响应每行都带 `weeks` 字段（值清一色当前周），`inferredWeeks` 恒为 false，于是只发了一次请求。现在判据改成 `maxWeek > 1` 就逐周抓 1..maxWeek。同一处还有两个连带修复：抓取结果改为在超时保护**外面**交给 `WebViewPayload`（否则 30 秒超时会把已抓到的周次全丢掉）；探测候选 URL 的次数单独限到 8 次（原先 7 个候选 × 2 个 base 能把 30 次预算吃光，逐周一个都轮不到）。
3. **一天只有 10 节课却固定显示 12 节且改不了**：`SectionTimes.normalize` 去掉了「至少 4 节」的硬门槛（空表才回退默认），设置页作息卡片加了 `节数 － 共 N 节 ＋`；减少节数时若已有课超出范围会弹确认框。新增节次的时间按「最后一节的时长 + 10 分钟课间」往后推算，不再是硬抄 08:00 起的默认表。
4. **改完作息课表时间不刷新**：课表页与详情页原来各自 `remember(data.sections)`，只认全局那一套；现在统一走 `ScheduleCalculator.sectionTimeOf(data, session, section)`，按每门课自己的作息表算时间。改作息、改节数、改单课作息后都会调 `rescheduleAll` 重排闹钟（logcat 可见「重排完成：计划 N 个」）。
5. **两个校区上课时间不同**：新增 `SectionGroup(id, name, sections)` 与 `CourseSession.sectionGroupId`。解析器会把学习通返回的 `campusLessonTimeConfigArray[]` 解析成 `SectionGroup(id = "campus:<校区名>")`，用行级校区字段做唯一命中匹配（匹配不上或同时命中多个就跟随默认，不猜）；设置页新增「按课程指定作息」，识别不出来时手动给每门课选一套。网格高度取所有作息表里最多的那套，左侧时间列显示「主用作息」（用得最多的那套），其它作息上的课在自己的色块里印真实时间。
6. **导出同步原始数据**：「课表同步」卡片里新增按钮，把每个候选 URL 的响应原样写进 `getExternalFilesDir/rawdump/chaoxing-raw-<时间戳>.txt`（每段截断 300 KB，含 HTTP 状态码/字节数/耗时），可通过系统分享面板发出去。Cookie 只记录「是否有效 + uid 前 3 位」，不写原文。

## 功能

- **登录**：内置 WebView 打开学习通登录页，登录成功后自动抓取 Cookie。
- **课表同步**：带 Cookie 调用学习通课表接口，逐周抓取后合并，解析成「星期 + 节次 + 周次」的课程时段。
- **课表周视图**：7 天 × 节次网格，按周次过滤，今天是哪一列高亮；色块里印这门课的真实起止时间。
- **今日/待办页**：正在上的课 / 下一节课倒计时 / 今天的全部课程，都带校区；下面是自己建的提醒任务，可设到期时间与提前量，勾选完成后折叠进「已完成」。
- **待办写进课表**：待办可以勾选「显示在课表」，周视图会在对应时间画一条半透明待办条。
- **进度页**：每门课的任务点进度条与百分比、作业清单（已完成 / 待批阅 / 未交）与状态徽章、考试安排与剩余时间；未交作业可点「去交」在 App 内打开作业页。
- **课程详情**：查看一门课的所有上课时间、校区、用的哪套作息，并单独设置这门课的提前提醒时间。
- **提醒**：AlarmManager 精确闹钟 + 高优先级通知，支持响铃与震动；通知正文带校区和教室；开关机、时区变化后自动重排。上课提醒、待办提醒、截止提醒走三套彼此独立的通知渠道与开关。
- **设置**：默认提前量、响铃/震动、开学日期、总周数、多套作息时间（每门课可单独指定）、批量粘贴作息、导出同步原始数据。
- **外观**：6 套主题色预设 + 自定义色相/饱和度、液态玻璃开关与不透明度、自定义背景图（静态图或 GIF 动图）与不透明度、明暗模式。
- **检查更新**（Smart X v1.0）：每次启动 App 自动静默检查一次，有新版本时设置页「关于」卡里会显示版本号、更新说明与「下载更新」按钮（也可手动点「检查更新」）；数据来自 GitHub 仓库 `wg-ym/Smart-X` 的 latest release，下载后交给系统安装器安装。仓库还没发 release 时视为「已是最新版本」，不报错。

## 技术选型

| 方面 | 选择 | 原因 |
| --- | --- | --- |
| UI | Jetpack Compose + Material3 | 声明式、状态驱动，周视图网格易于自绘 |
| 数据持久化 | SharedPreferences + 单份 JSON | 数据量只有几十条课程，省掉 Room 的依赖与迁移成本 |
| 序列化 | kotlinx.serialization | 编译期生成，无需反射 |
| 闹钟 | `AlarmManager.setExactAndAllowWhileIdle` | 上课提醒必须准点；WorkManager 有 15 分钟最小周期，不适合 |
| 网络 | `HttpURLConnection` + `org.json` | 请求量极小，不引入 okhttp/retrofit |
| 导航 | 手写状态切换 + GlassBottomBar | 只有 4 个主页面，navigation-compose 属于过度设计 |
| 玻璃效果 | 自绘半透明卡片 + 背景层 | Compose 无系统毛玻璃 API；`RenderEffect` 在 minSdk 29 上不稳，且模糊层会拖慢滚动 |
| HTML 解析 | 自带轻量扫描器（无 jsoup） | 只需要按 class / 属性取十几种节点，引 jsoup 会多 400 KB 且它是 JVM 库 |

## 目录结构

```
app/src/main/java/com/example/smartlife/
├── MainActivity.kt                 唯一 Activity，初始化服务并挂载 主题 + 背景 + AppRoot
├── model/                          课程、时段、校区作息组、外观设置等纯数据模型
├── schedule/ScheduleCalculator.kt  纯函数课表计算（周次、下次课、倒计时、按课取作息）
├── data/                           JSON 编解码 + SharedPreferences 仓库
├── session/                        学习通登录 Cookie 保管
├── chaoxing/                       WebView 登录 + 课表接口调用与解析 + 进度/作业/考试抓取
├── reminder/                       AlarmManager 闹钟 + 通知 + 开机重排（上课 / 待办 / 截止三套）
├── di/ServiceLocator.kt            极简服务定位器
└── ui/                             全部 Compose 界面（含 AppRoot 入口、appearance/ 外观页、progress/ 进度页、todo/ 待办页、web/ 内置浏览器）
```

## 构建

需要 Android SDK（compileSdk 37）与 JDK 25。本机已验证的构建方式：

```powershell
$env:JAVA_HOME="D:\Android Studio\jbr"
cd "D:\Smart Life"
cmd /c "gradlew.bat --offline assembleDebug"
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

单元测试（纯 JVM，覆盖课表计算与 JSON 编解码）：

```powershell
$env:JAVA_HOME="D:\Android Studio\jbr"
cd "D:\Smart Life"
cmd /c "gradlew.bat --offline testDebugUnitTest"
```

## 安装到模拟器

```powershell
$adb = "C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe"
& $adb -s emulator-5554 install -r "app\build\outputs\apk\debug\app-debug.apk"
& $adb -s emulator-5554 shell am start -n com.example.smartlife/.MainActivity
```

## 已知限制

- 学习通课表接口不是公开 API，可能随官方改版失效。解析器做了多路兜底，但**无法保证长期可用**；失效时以设置页「开学日期 + 手动作息」的兜底方式仍可查看提醒。
- **接口返回的作息时间不等于你学校的真实作息**：接口给的是学校在超星后台配的模板（早自习 + 每天 11 节那套），课表页上显示的可能是另一套（10 节、08:45 起）。App 没法从响应里推出真实作息，只能用「批量粘贴作息」手动录一次。
- 部分学校课表需要额外参数（如 `fid`），抓不到时会退回手动录入路径。
- 精确提醒在 Android 12+ 需要「闹钟和提醒」权限；未授予时会退化为非精确提醒（通知文案会写明「系统可能稍晚送达」）。
- **进度/作业/考试抓取依赖学习通网页结构**：这条链路是「隐藏 WebView 打开真实页面 → 点侧边栏 → 读 iframe 的 `src` → 取 DOM」，一旦官方改版（侧边栏换成别的标记、iframe 不再用、列表项结构变化），抓取会拿不到数据。解析层有真实 HTML 回归测试兜着，但**页面导航这一步没有兜底**，失败时界面会给出错误提示而不是静默显示空列表。
- **只对「未交」作业抓详情页拿截止时间**：作业列表页本身不显示截止时间，必须逐条打开详情页；为了把请求数压在上限 60 次以内，目前只对未交的作业去查，待批阅/已完成的不显示截止时间（也就不会给它们排截止提醒）。
- **课程名单以移动版接口为准**（v1.5.6 起）：`https://mooc1.chaoxing.com/mooc-ans/course/phone/courselistdata?type=2` 返回纯静态 HTML，一次列出账号下全部课程（实测 10 门、7605 字节），不靠滚动；`type=1` 是「我教的课」（学生账号为空），先试 `type=2`。桌面版列表页（`/visit/interaction`）仍然会打开，但**只用来补任务点进度**，因为移动版接口不给进度。两者都失败会把页面留档到 `progressdump` 目录。
- **有些课的作业挂在「任务」页而不是「作业」页**（v1.5.3 已支持）：实测「Python程序设计」的作业列表是 `0/0 暂无作业`，它的 8 条作业以「任务」形式挂在任务页上。现在会去任务页抓这类条目，显示为「课程任务」。但**任务页不给截止时间**（只有「已结束」区有，那里全是过期签到），所以课程任务不参与截止提醒。若某门课两者都为空，界面才会显示「这门课没有作业和考试」。
- **待办提醒不受「上课提醒」总开关影响**：那个开关只管课程提醒，自己的备忘由系统通知设置里的「待办提醒」渠道单独控制。截止提醒同理，走「待办提醒」渠道。
- **GIF 背景按文件头判断**（`GIF87a`/`GIF89a`），不看扩展名；动画在 Activity 进入后台（`ON_STOP`）时暂停、回前台继续。像素预算上限是屏幕像素的 2 倍，超大 GIF 会被按比例缩小后再解码。
- **真实账号的课表同步链路未端到端验证**：开发环境没有学习通账号。登录 WebView 本身（加载、点选、输入）已验证。v1.2 的解析修复是用你导出的真实响应文件逐行核对并写成回归测试的，但**登录状态下逐周抓取的完整链路仍未在你的手机上跑通**。若还有异常，请用设置页「导出同步原始数据」把文件发回来。
- 解析不出校区作息时不会猜：一行课同时匹配到多个校区、或一个都匹配不上，就跟随默认作息，由你在「按课程指定作息」里手动指定。**校区名**来自每节课 `extend` 里的 `campus` 字段，若你的学校没填这个字段，校区就留空而不是瞎猜。
- **作息时间用手输对话框**（`HH:mm` 文本输入），不是系统 TimePicker。
- **7 天课表在 1080px 宽度下需横向滚动**（每天列宽 46dp × 7 + 节次列 > 屏宽）；屏幕更宽时自动撑满。
- 没有引入 `material-icons-core`，全部图标位用文字按钮（课表/今日/设置/返回/`<` `>`）。
- **液态玻璃不是真实模糊**：Compose 没有系统毛玻璃 API，`LiquidGlassCard` 是「半透明 surface + 斜向高光 + 1dp 白边」，通透感来自底下铺的背景层。玻璃不透明度调到 0% 时卡片会完全透明，字直接压在背景图上，可读性会变差。
- 背景图会被压到长边 2160px、JPEG 90 后存进 App 私有目录（`files/appearance/background.jpg`）；**GIF 不压缩**，原样存成 `background.gif`。两者「移除图片」都只清掉设置里的路径，不删文件。

## 已验证行为（模拟器 API 37 实测）

- 周视图：8 节课的网格、跨节高度、7 列对齐、5 色课程配色（用 12 节「标尺」数据逐节校准过，第 1–12 节无垂直漂移）。
- 今日页：正在上的课卡片、倒计时、当天课程列表与「正在上」标记。
- 课程详情页：概况、本周/全部上课时间、单课提醒提前量、接下来 5 节课倒计时。
- 返回键：详情页按系统返回回到课表，不会退出 App。
- 周次上界：连续点「>」停在总周数那一周，按钮变灰。
- 作息时间表：点任意一节改时间并保存 → 界面与磁盘（`shared_prefs/smart_life_data.xml`）同步更新；结束时间早于开始时间会拦下并提示「结束时间必须晚于开始时间。」
- 真实响铃：注入「20 分钟后上课、提前 15 分钟」的数据后，进程被 `am kill` 杀掉的**后台状态**下闹钟仍准时送达，通知标题/正文/小标题为「响铃验证课 / 22:39 在 教三-201 上课 / 还有 14 分钟上课」，`dumpsys alarm` 显示 `window=0 exactAllowReason=policy_permission`；点通知回到 App。
- 学习通登录页：内置 WebView 能正常加载真实的 passport2 登录页（账号框、密码框、同意协议勾选、登录/注册/验证码登录入口都在），可以点击、勾选、输入，`network_security_config` 没有拦到加载。
- **多校区作息**（v1.1，两校区 fixture 实测）：东校区 10 节 08:00 起、西校区 12 节 08:30 起的课同时出现在一张周视图里，各自色块印自己的真实时间（东-高等数学A `08:00-09:40`、西-数据结构 `08:30-10:15`），网格按最大节数（12）铺满；左侧时间列显示「主用作息」。
- **节数可增减**（v1.1）：设置页作息卡片有 `－ 共 N 节 ＋`，默认作息从 10 改为 9 后「西校区」仍是 12 节，两套互不影响；减少节数时若已有课超出范围会先弹确认框。
- **改作息后课表跟着变**（v1.1）：把默认作息第 1 节从 `08:00-08:45` 改成 `07:45-08:45`，课表里该课的色块时间立刻从 `08:00-09:40` 变成 `07:45-09:40`，`shared_prefs/smart_life_data.xml` 里也确实是 `1: 07:45 - 08:45`；每次改动都会触发闹钟重排（logcat `ReminderScheduler: 重排完成：计划 15 个，成功 15 个（精确 15 个）`）。
- **按课程指定作息**（v1.1）：把「东-高等数学A」从默认作息切到西校区后，该课色块时间从 `07:45-09:40` 变成 `08:30-10:15`。
- **账号名黑名单**（v1.1）：把注入数据的 `accountName` 改成「首页」后，设置页显示的是 Cookie 里的账号（`测试用户`），不会再出现「当前账号 首页」。
- **「打开课程」真的会打开**（v1.5.4）：进度页展开「人工智能应用基础」后点「打开课程」，`mCurrentFocus` 变成 `com.example.smartlife.ui.web.WebPageActivity`，标题栏是课程名，页面里加载的是学习通网页。修前这个按钮点了**完全没有反应**（本地课表没有这门课就什么都不做）。
- **闹钟全部以系统级闹钟排入**（v1.5.4）：`dumpsys alarm` 里本 App 的每一条（`action.CLASS_REMINDER` / `action.TODO_REMINDER` / `action.DEADLINE_REMINDER`）都带 `Alarm clock:` 段与 `showIntent=... com.example.smartlife startActivity`，`Next alarm clock information` 显示最近一条是 `2026-12-15 09:20:00`。注入「2 分钟后到期、提前 2 分钟」的待办后，通知实测送达：`channel=smart_life_todo_reminder`、标题「待办响铃验证」、小标题「还有 1 分钟到期」。
- **静音待办后台真的会弹通知**（v1.5.5）：把 prefs 里的 `sound`/`vibrate` 都置为 false、注入一条 4 分钟后到期的待办，`dumpsys alarm` 看到 `action.TODO_REMINDER origWhen=2026-12-14 18:51:16 window=0`；把 App 退到后台（`mCurrentFocus` 是 launcher）后到点，`dumpsys notification` 出现 `channel=smart_life_todo_reminder_silent_v2`、`importance=3`、`sound=null`、`vibrate=null`、标题「静音待办验证」—— 声音与震动都关着，但状态栏确实出通知了。
- **静音渠道的旧 id 升级后会被清理**（v1.5.5）：`dumpsys notification` 里 `smart_life_todo_reminder_silent` 显示 `mDeleted=true`、`smart_life_todo_reminder_silent_v2` 为 `mImportance=3`，两者并存时不会在系统设置里出现两个「待办提醒（静音）」。
- **关于卡「功能范围」不再折行**（v1.5.4）：「版本 1.5.4 (9)」下面「功能范围」独占一行，「登录 · 课表 · 课前提醒 · 待办 · 进度」完整一行显示（修前会折成两行、只剩「进度」孤零零挂在右边）。
- **导出同步原始数据**（v1.1）：点击后生成 `chaoxing-raw-<时间戳>.txt` 并显示大小，点「分享文件」能拉起系统分享面板（`mResumedActivity=com.android.intentresolver/ChooserActivityLauncher`）。文件里每段以 `===== GET <url> -> HTTP <code>, N bytes, N ms =====` 开头，Cookie 只写「有效（uid 已脱敏：123***）」。
- **真实响应驱动的时间解析**（v1.2，用真实导出文件 `chaoxing-raw-20261212-153916.txt` 核对）：`lessonTimeConfigArray` 13 项、前 11 项有效、末尾两项空串、第 `[0]` 项 `06:15-08:00` 是早自习行。解析结果第 1 节 `08:15-09:00`、第 10 节 `19:15-20:00`、第 12 项 `20:10-20:55`，不再整体错位一节。
- **校区读取**（v1.2）：真实响应把校区放在每节课 `extend` 的转义 JSON 里（`"{\"campus\":\"光谷东校区\",...}"`），解析后课程详情页「课程概况」显示「校区 西校区」，课表色块（三节高以上）也带校区行。
- **主题色实时生效**（v1.2）：外观页点「珊瑚橙」后整页立刻变橙（勾选标记、色相滑块跳到「第 11 度 / 饱和度 53%」、卡片高光、开关、底部导航全部跟着变），不需要重启。
- **背景图链路**（v1.2）：外观页「选择图片」拉起系统 Photo Picker，选中后图片被复制进 `files/appearance/background.jpg`（实测 148204 B），缩略图区显示文件名并出现「移除图片」，课表页能透出背景图；玻璃不透明度从 72% 调到 45% 后背景更明显。
- **明暗模式与自定义色相**（v1.2）：外观页有「跟随系统 / 浅色 / 深色」三态，色相与饱和度两个滑块可脱离预设自行调色。
- **详情页排版与标题栏**（v1.3）：用「周次不连续、共 10 项」的课（体育Ⅰ）验证 —— 「本周上课时间」纵向四行、「覆盖周次 第 5-10、12、14、16-17 周」右对齐，无竖排文字；「返回」「课程详情」完整显示在状态栏下方。
- **底部液态玻璃**（v1.3）：悬浮胶囊底栏，选中「课表」是浅蓝高亮胶囊，背景海水渐变透过底栏。
- **课表色块时间不再截断**（v1.3）：两节高的块只印开始时间，三节高以上把开始、结束分两行印（`08:45` / `12:05`），不再出现「08:45-12:」这种半截。
- **批量粘贴作息**（v1.3）：粘贴 9 行后显示「识别到 9 节」，粘错一行显示红字「第 1 行：开始时间看不懂」且「保存」变灰；超 16 节显示「一共 17 节，超过上限 16 节」；保存后设置页变「共 9 节」、课表色块时间同步改变。
- **待办新建与完成**（v1.4）：待办页点「＋ 新建待办」→ 填标题 `BuyMilk`、打开「设置时间」、时间填 `08:35`、「显示在课表」变为可用并打开 → 保存后列表出现「BuyMilk / 今天 08:35 · 提前 15 分钟提醒 · 显示在课表」。点左侧圆圈勾选完成 → 该条移入「已完成（1）」，展开后可见 ✓ 标记与「清理已完成」按钮。时间格式写错（如未补冒号）会红字提示「时间格式不对，请按 HH:mm 填，例如 08:30。」且「保存」变灰；只开「显示在课表」而没设时间时开关是灰的，并提示「要先设置时间才能显示在课表。」
- **待办进课表 + 待办闹钟**（v1.4）：第二条待办（`Report`，14:25，显示在课表）保存后，课表周视图在周日 14:25 那一格出现半透明待办块「待办 14:25 / Report」，压在课程之上。`dumpsys alarm` 可见独立的一条 `tag=*walarm*:com.example.smartlife.action.TODO_REMINDER`，与 22 条 `CLASS_REMINDER` 分开排程；`shared_prefs/smart_life_reminders.xml` 里有独立的 `scheduled_todo_ids` 集合。
- **GIF 动图背景**（v1.4）：把 6 帧 GIF（`docs/fixtures/test-bg.gif`，76115 B）放进 `files/appearance/background.gif` 并写入 `appearance.backgroundImagePath` 后重启，间隔 1.5 秒连截三帧（`anim1.png` / `anim2.png` / `anim3.png`），用 `docs/fixtures/diff_shots.py` 比较背景区域像素，**差异占比 100%** —— 帧确实在动，不是静态首帧。
- **背景图上的文字可读性**（v1.4）：待办页的「今天的课（N 节）」「待办」「已完成（N）展开」这类直接压在背景图上的文字，实测在深色 GIF 上几乎看不清；已给它们包一层与待办行同款半透明底板（`TextPlate`），深色背景下文字清晰可读。
- **进度页渲染**（v1.5）：注入真实课程数据后，进度 tab 显示三张统计卡「5 门 课程 / 2 条 未交作业 / 1 场 待办考试」、「最近 30 天截止 Python程序设计 · 第 3 章编程练习 / 2 天后」，五门课卡片带教师名与任务点进度条。展开「信息设计」→「作业（11）」全部列出，两条同名「AIGC生成思维导图」按 `workId` 正确区分（一条「未交」+「已截止」，一条「待批阅」），其余 9 条状态徽章正确；滑到底部「考试（1）」显示「结课考试 已完成 / 剩余114小时25分钟 / 完成100%任务点可参加考试」。
- **没有任务点的课不再显示满进度**（v1.5）：真实数据里「人工智能应用基础」卡片没有 `btm-cover`，早期画成「任务点 0/0 · 100%」满格进度条；修复后该卡片变成一行「这门课没有任务点进度」，进度条消失，其余四门课（信息设计 34/34、信创产业导论 73/73、Python程序设计 264/264 等）不受影响。
- **截止提醒两条闹钟并存**（v1.5）：`dumpsys alarm` 同时看到同一条作业的 `origWhen=2026-12-14 23:59` 与 `origWhen=2026-12-15 21:59` 两条 `action.DEADLINE_REMINDER`，`window=0 exactAllowReason=policy_permission`，证明同一条目的「提前一天」「提前两小时」不会互相覆盖。
- **作业页在 App 内打开**（v1.5）：进度页点未交作业的「去交」→ 前台变成 `com.example.smartlife.ui.web.WebPageActivity`，标题栏显示「作业详情」，没有跳去外部浏览器。
- **「任务」页作业渲染**（v1.5.3）：注入照真实结构的夹具后，Python程序设计卡片折叠态显示「课程任务 8 条」，展开后依次是「考试（1）阶段测验（第 4 周）进行中 剩余6小时30分钟」和「课程任务（8）」小节，说明文字为「这门课的作业挂在「任务」页上，学习通不给截止时间，要按自己的节奏完成。」，下面 8 条任务（task1 python环境搭建 / task2 基本语法 / 综合练习 / task8 文件读写 / task6 面向对象 …）各带「进行中」徽章；**不再显示「这门课没有作业和考试」**。
- **Smart X 检查更新**（v1.0）：设置页「关于」卡显示「版本 1.0 (13)」、一行「每次启动 App 会自动检查一次更新；有新版本才会在这里提示，没有就不出声。也可以随时点下面的按钮手动检查。」和「检查更新」按钮，点「检查更新」后显示「已经是最新版本（1.0）。」（仓库还没发 release / 模拟器无外网，此处实际走的是 404 → 已是最新）。底部四个 tab 坐标：课表 (191,2230)、待办 (424,2230)、进度 (657,2230)、设置 (890,2230)。
- 单元测试：`testDebugUnitTest` **134 个用例全绿**（课表计算 18、多校区作息 11、真实响应解析 12、课程/作业/考试/任务/移动版课程列表解析 32、截止提醒 15、JSON 编解码 17、提醒时刻计算 10、周次文案 9、更新检查 9、模板 1）。

## 调试技巧

- **静音渠道验证**：`dumpsys notification --noredact | grep smart_life_todo_reminder_silent_v2`，`mImportance` 应为 3（`DEFAULT`）、`mSound=null`、`mVibrationPattern=null`。如果看到的是 `smart_life_todo_reminder_silent`（没有 `_v2`）且 `mImportance=2`，说明装的是 v1.5.4 或更早的版本。**渠道的 importance 创建后不可修改，同 id 删掉重建也会被系统还原**，所以升级只能换新 id。


- 课表里出现「不是自己课表」的课，先看设置页「数据来源」；`fixture` 表示当前是注入的测试数据。
- 想验证某节课的提醒是否准时，用 `adb shell dumpsys alarm | grep 'Alarm{.*com.example.smartlife'` 看 `origWhen` 是否等于「该节开始时间 − 提前量」。
- 验证闹钟不要用 `am force-stop`（会清掉已排闹钟并抑制投递），用 `am kill`。
- 抓不到课表时先看设置页「数据来源」那一行的请求次数：只有 1 次说明连逐周抓取都没进去；`已抓 N/M 周` 说明学期周数超过请求预算（默认 30 次）。
- 多校区课表里左侧时间列和你预期的不一样是正常的：它显示的是「用得最多的那套作息」，其它作息上的课以自己的色块内时间为准。
- 外观调试：`backgroundImagePath` 存在 `shared_prefs/smart_life_data.xml` 的 `app_data_json` → `appearance` 里，直接用 `run-as` 改它比反复点 Photo Picker 快得多。
- 单测里 `org.json` 需要真实实现：android.jar 里的是桩，`JSONTokener.nextValue()` 恒返回 null。`app/build.gradle.kts` 已加 `testImplementation(libs.org.json)` 与 `testOptions { unitTests { isReturnDefaultValues = true } }`，缺任何一个真实响应测试都会全红。
- 验证待办闹钟：`adb shell dumpsys alarm | grep TODO_REMINDER` 应能看到 `action.TODO_REMINDER` 那一条；它的 id 集合存在 `shared_prefs/smart_life_reminders.xml` 的 `scheduled_todo_ids` 里，与上课的 `scheduled_ids` 分开。
- 验证 GIF 背景别去点 Photo Picker，直接 `adb shell run-as com.example.smartlife cp /data/local/tmp/bg.gif files/appearance/background.gif`，再把 `appearance.backgroundImagePath` 改成 `/data/user/0/com.example.smartlife/files/appearance/background.gif` 后重启，比走选图快得多。
- 判断 GIF 到底有没有在动，别靠肉眼看两张截图：用 `python docs/fixtures/diff_shots.py <a.png> <b.png>` 比较背景区域像素占比，`ANIMATING` 才算真的在播。截图间隔要 ≥1 秒，间隔太短可能截到同一帧。
- 截图里出现位置飘忽的白色或异色色块，先怀疑**背景图自己**：`ContentScale.Crop` 会把原图放大数倍，原图里一条几十像素的白带到了屏幕上就是一千多像素。本项目最初的测试 GIF 就画了一条纯白横条，坑过一次。
- 验证截止提醒：`adb shell dumpsys alarm | grep DEADLINE_REMINDER`，同一条作业应该出现**两条**（`origWhen` 相差约 22 小时）。只看到一条基本就是 `requestKey` 少了 `leadMinutes`，两个 PendingIntent 撞了同一个 requestCode。
- 新装包后想确认设备上跑的是不是最新构建：`python docs/fixtures/apk_has_strings.py <apk> "<新加的界面文案>"`，它会告诉你字符串落在哪个 dex 里。
- 进度抓取的调试顺序：先看设置/进度页的报错文案判断是「未登录」还是「抓取失败」；未登录多数是因为 Cookie 没进 WebView 的 CookieManager（`LoginActivity` 正常登录会写进去，手工注入 SharedPreferences 的 fixture 不会）。
- 抓取课程列表时看这一串日志判断「少列了几门」：`移动版课程列表 mooc1.chaoxing.com?type=2：N 门（M 字符）`、`课程清单采用移动版：N 门`（v1.5.6 起的权威名单，N 应为账号下全部课程数）；`课程列表 <host>：N 门（M 字符，K 张卡）` 与 `课程列表采用 <host> 的结果：N 门` 是桌面版页面的结果，只用来补任务点进度。如果移动版那行是 0 门、桌面版那行被采用，就说明移动版接口没通或返回了空。
- 验证通知能不能在后台送达：先注入一条几分钟后到期的待办（`python docs/fixtures/make_todo_now.py <in.xml> <out.xml> <几分钟后> [提前几分钟]`），`am force-stop` 后重开让它重排闹钟，再 `adb shell dumpsys alarm | grep TODO_REMINDER` 看是否带 `Alarm clock:` 段 —— 带 `Alarm clock:` 才是 `setAlarmClock` 排上的，只有 `RTC_WAKEUP` 则说明降级了。
- 模拟器 `emulator-5554` 常年 `PARTIAL_CONNECTIVITY`（`ping 8.8.8.8` 100% 丢包），但 WebView 走宿主代理能发出请求。所以抓取成功路径在模拟器上**永远验证不了**，只能验证失败提示与留档；真实抓取必须用有网真机。


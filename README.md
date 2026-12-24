# 湖理校园通（HBPU Hub）

> 面向湖北理工学院学生的个人校园效率工具 · **Android（Kotlin + Jetpack Compose）+ iOS（SwiftUI）**

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84?logo=android&logoColor=white)](#)
[![iOS](https://img.shields.io/badge/iOS-14%2B-black?logo=apple&logoColor=white)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](#)
[![Swift](https://img.shields.io/badge/Swift-SwiftUI-F05138?logo=swift&logoColor=white)](#)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](#)
[![Release](https://img.shields.io/github/v/release/25lwww/HBPU-Hub?label=Latest%20Release)](https://github.com/25lwww/HBPU-Hub/releases/latest)

**⬇️ [前往 Releases 下载最新版本](https://github.com/25lwww/HBPU-Hub/releases/latest)**

- Android：下载 `HBPUHub.apk` 直接安装（Android 8.0 及以上）
- iOS：下载 `HBPUHub.ipa`，需自签安装，步骤见 [iOS 安装与使用教程](docs/ios-install.md)

## 项目简介

**湖理校园通** 是基于 [江夏校园通](https://github.com/25lwww/jiangxia-hub) v0.7.1 二次开发的湖北理工学院适配版，把课表、教务导入、校园生活入口和宿舍热水集成在一个 App 里，Android 与 iOS 双端功能对齐、共用同一版本号。

- 课表数据、设置、备份全部保存在本机，不上传服务器；
- 教务登录通过内置 WebView 直连学校统一身份认证，账密仅保存在本机 Keychain/Keystore；
- 更新检查走 GitHub Releases（Android 取 apk，iOS 取 ipa）；
- 应用永久开源免费（Apache-2.0）。

## 湖理适配内容

- 应用名称：**湖理校园通**；Android 包名 / iOS Bundle ID：`edu.hbpu.hub`；
- 应用图标：原蓝色圆圈改为**红圈**；
- 作息时间：共 **13 节**，对应时间为
  - 1：08:00-08:45
  - 2：08:55-09:40
  - 3：10:10-10:55
  - 4：11:05-11:50
  - 5：12:00-12:45
  - 6：12:55-13:40
  - 7：14:30-15:15
  - 8：15:25-16:10
  - 9：16:40-17:25
  - 10：17:35-18:20
  - 11：18:30-19:15
  - 12：19:25-20:10
  - 13：20:20-21:05
- 开学日期提示：**一般为 2 月 22 日或 8 月 31 日**，具体以学校校历为准；
- 生活页顺序：趣智校园、胖乖生活、快递取件、慧新易校、运动世界、志愿汇、图书馆预约、必备指南、教务系统、网上办事大厅、学校官网；
  已移除：宿舍购电、乐校通、第二课堂、故障报修、学生缴费（首页常用服务可选项同步移除）；
- 必备指南仅保留 **校历** 与 **地图**，均使用湖北理工学院新图；
- 教务导入 / 统一身份认证 / 网上办事大厅地址改为
  `https://cas.hbpu.edu.cn/lyuapServer/login?service=https://portal.hbpu.edu.cn:4106/shiro-cas`；
  原江夏教务与湖理教务均为正方系统，课表导入解析逻辑沿用，网址已直接切换；
- 学校官网改为 [https://www.hbpu.edu.cn](https://www.hbpu.edu.cn)，界面与说明文字中的校名同步改为湖北理工学院；
- 下载链接与更新检测仓库改为 [25lwww/HBPU-Hub](https://github.com/25lwww/HBPU-Hub)；
- 其余功能、界面与实现沿用上游，不做额外改动。

## 核心功能

### 📅 首页与课表
- **今日课程**：按「节次 / 起止时间」+「课程名 / 教室」展示当天全部课程；
- **常用服务 & 必备指南**：可勾选、拖动排序，首页按保存顺序展示全部已选服务；
- **课表管理**：手动增删改课程、学期管理（新建 / 切换 / 删除）、开学日期日历（自绘，周一起始）；
- **课表展示**：七列 × 13 节网格、十一组柔和课程配色、单双周 / 周次区间、单次课程、跳课（长按停课，带撤销提示）、重叠课程聚合与角标；
- **点击课程**：单节直接进入编辑；重叠课程弹出列表可分别编辑；
- **完整信息 / 非本周课程**：可在偏好设置中开关。

### 🎓 教务
- 内置 WebView 登录学校统一身份认证（`cas.hbpu.edu.cn`）；
- 快速填充账密（右下角钥匙按钮，长按编辑；凭据使用系统安全存储加密）；
- **识别导课**：自动解析正方系统个人课表页，支持「清空并导入 / 覆盖 / 合并」与开学日期设置，导入前确认；
- 网上办事大厅、学校官网内置浏览器。

### ⚡ 慧新易校
- 生活页入口「慧新易校」：使用学号与慧新e校密码直连 `ecard.hbpu.edu.cn`，OAuth 令牌本机加密保存，支持续期。
- 宿舍房间：自动识别账号当前绑定的房间；也可按「校区 → 楼栋 → 房间」级联选择，或手填校区/楼栋/房间编号备用。
- 电费查询：显示剩余电量、电表总用电量、按单价估算的余额和查询时间；保留最近 30 条本机读数历史。
- 低电量提醒：可设置阈值；低于阈值时在刷新后发送本地通知（同一账号 12 小时内不重复），未授予通知权限时只在本页警示。
- 电费充值与官方页面：提供「打开官方电费/充值页」入口；不接入第三方推送或支付。
- 提示：账号密码不落盘；接口由学校慧新e校系统处理，频繁请求可能很慢或被限制。

### 🧺 胖乖生活
- 生活页入口「胖乖生活」：手机号 + 短信验证码登录，令牌使用 Keystore / Keychain 加密保存；首次可能需要手动完成阿里云滑块验证。
- 设备查询：粘贴胖乖设备二维码链接，或手动输入 `NQT` / `IMEI` / `SN` / `goodsId`；展示设备名称、状态、自检/故障、公告、上次订单、可选服务、附加项与可预约服务。
- 设备收藏：按手机号隔离保存在本机，最多 50 台，支持查询与删除。
- 官方入口：生成支付宝小程序设备链接，预约、下单和支付在官方小程序内完成；本页不代下单、不代支付。
- 提示：验证码不保存；设备码只用于查询与收藏；令牌失效需重新短信登录。

### 📚 图书馆预约
- 生活页入口「图书馆预约」：通过学校统一身份认证 WebView 登录，登录态（token / cookie）使用 Keystore / Keychain 加密保存，不保存账号密码。
- 自习室：读取图书馆 T1/T2 自习室与公共区域，显示座位数；支持按日期查询座位。
- 座位预约：查看座位开放时间、已有预约时段；下拉选择开始/结束时间，校验开放时间、时长和占用冲突后提交预约。
- 规则提示：通常可预约今明两天，22:30 后开放次日；预约后需在开始前 30 分钟至开始后 30 分钟内签到。
- 签到、暂离、取消预约和预约记录仍在官方预约页完成；本页提供「打开官方预约页」入口。
- 提示：图书馆系统为校内 HTTP 站点，已仅对 `zwyd.hbpu.edu.cn` 放行明文访问；登录失败时可点“统一身份认证登录”重试。

### 🎓 教务系统（直接查询）
- 生活页入口「教务系统」：学号 + 教务密码直连正方教务 `jwglnew.hbpu.edu.cn`，密码本机 RSA 加密提交；cookie 使用 Keystore / Keychain 加密保存；可选保存账密。
- 成绩：查询全部成绩，显示教务 GPA、百分制加权平均、按湖理规则计算的 GPA；同名课程按最高成绩计入。
- 课表：读取当前学期课表，可覆盖导入本地当前学期。
- 考试：读取当前学期考试安排（时间、地点、座位、考试性质等）。
- GPA 计算：手动添加/编辑/删除课程，选择成绩性质；支持从已查成绩导入，按湖理规则重新计算。
- 原「教务登录与导入」网页入口仍保留，可用于课表识别兜底；直接登录若遇到验证码会显示图片。
- 提示：教务 GPA 使用教务返回的学分绩点；手动 GPA 规则为正常 4.5/3.5/2.5/1.5、补考合格 1.0、重修 4.0/3.0/2.0/1.0。

### 🏃 运动世界
- 生活页入口「运动世界」：账号密码登录，按本机机型生成设备会话；登录前按需弹出 GT4 人机验证，会话使用 Keystore / Keychain 加密保存。
- 真实跑步：Android 前台定位服务 + 硬件计步；iOS CoreLocation 后台定位 + CMPedometer，不生成模拟轨迹。
- 跑步规则与打卡点：读取学校阳光跑规则、有效时间、距离/速度限制和打卡点顺序，实时提示打卡点进度与距离。
- 结束跑步后按官方协议直传：生成官方 31 字段签名、10 秒速度/步频窗口、11 键 OBS 轨迹对象并上传，随后提交 save/record。
- 退出登录同时请求服务端登出，避免换设备登录触发 1 小时限制。
- 提示：设备绑定与官方 App 在线可能顶号；登录前请确认官方 App 已退出。账号密码不落盘。

### 🏫 校园生活
- 生活页两列卡片（从左到右、从上到下）：趣智校园（宿舍洗澡/智慧饮水）、胖乖生活（洗衣洗鞋/设备查询）、快递取件、慧新易校、运动世界、志愿汇、图书馆预约、必备指南、教务系统、网上办事大厅、学校官网；
- **快递取件**：顶部菜鸟/淘宝/拼多多/抖音快捷入口；支持淘宝·菜鸟 / 拼多多 / 顺丰短信登录同步取件码、单号物流查询、平台安全验证、菜鸟身份码弹窗、短信取件码识别；数据全部本地 AES-GCM 加密、无后端上传；
- **必备指南**：校历、地图，支持双指缩放 1x–5x 与双击缩放。

### 🤝 志愿汇
- 生活页入口「志愿汇」：账号密码本地直连登录，会话用 Keystore/Keychain 加密保存，支持免登录预览。
- 活动聚合：当前签到状态、已报名活动、附近活动、历史记录。
- 6 位活动编码签到/签退：自动识别操作类型、实时定位与 BD-09 转换、围栏距离与时间校验；人脸核验活动提示回官方 App。
- 工时与积分：累计/信用/荣誉工时、培训时长、公益益币、个人排名；按月汇总与工时记录列表。
- 活动可一键写入系统日历并设置原生提醒。

### 🚿 趣智校园（淋浴 / 饮水）
- 手机号短信验证码登录；
- **淋浴 / 饮水两个独立板块**：顶部切换，各自维护设备列表、进行中订单、倒计时、余额与账单，互不覆盖；
- **饮水机支持**：按服务端 `bigTypeId=5`、类型名与设备名正向识别饮水机，区分直饮水机水温（冷水 / 温水 / 热水），独立绿色主题与接水/停水操作；
- **关联项目路由**：饮水机等设备按服务端返回的项目账户自动路由，项目账户缺失时要求用户核对，不猜测；饮水机与淋浴订单分别存储与后台监控；
- 余额、历史账单、常用设备收藏；设备名按 LinYu 规则精简显示；
- **附近设备**：扫描后自动识别并显示设备名与类型，自动归入淋浴或饮水板块；点击展开收藏 / 切换通道 / 开始使用；
- **蓝牙水控**：开阀前自动补结算设备遗留记录、关阀后采集结算并写回、断线重连复核；
- **超时关水**：1 / 2 / 5 / 8 / 10 分钟档位（默认 5 分钟），后台监控自动关阀；
- 结算金额延迟时自动登记待对账，稍后自动核对并提示实际扣费；
- 手机号脱敏、用户名空值显示「湖理学子」。

### 🔔 提醒
- **上课提醒 / 课前提醒**：上课时间到点弹上课提醒；课前提醒可选 5 / 10 / 15 / 20 / 25 / 30 / 40 / 50 / 60 / 90 / 120 分钟；
- **前晚汇总**：可开关、可设置时间（默认 21:00），提示明天有几门课及第一节等课程；
- **下课提醒**可选；
- Android 通过 AlarmManager 滚动排程（21 天窗口，每天 4:05 自动重排）；iOS 通过本地通知滚动排程（64 条上限，回前台补齐）。

### 💾 备份与恢复
- 我的页独立「备份与恢复」板块：
  - **导出**：勾选课表与学期 / 设置与首页 / 趣智校园常用设备 → 输入密码加密 → 系统文件管理器保存为 `hbpu-hub-backup-<日期>.json`；
  - **导入**：选择备份文件 → 输入密码解密 → 预览本地与备份数据量 → 选择**覆盖**/**合并**；
- 加密格式：`jxhub-backup` JSON 信封（PBKDF2-HMAC-SHA256 240000 轮 + AES-256-GCM），双端互通；同时兼容旧版 JXH1 二进制备份与明文 JSON。

### 🎓 学习通知
- 首页「学习通知」：标题右侧管理/登录；登录学习通后展示「作业」「收件箱」两行横向卡片，点击软件内弹窗看详情不跳转；已完成/已读归档并支持撤销；管理弹窗可查看归档与退出账号清空敏感信息。

### 🔄 更新检查
- 双端读取 GitHub 仓库 [Latest Release](https://github.com/25lwww/HBPU-Hub/releases/latest)；
- Android 取 `.apk` 资产，支持浏览器打开 / 应用内下载安装；
- iOS 取 `.ipa` 资产，用 Safari 打开下载后重新签名安装。

### 🎨 外观与其它
- 主题：跟随系统 / 深色 / 浅色；
- 我的页「课表概况」：当前学期与周数，右侧「赞助」入口（国内用户可扫码赞助）；
- 关于与开源致谢、反馈与建议、声明与隐私边界；
- Android 桌面小组件「当天课程表」4×2，可在「我的 → 偏好设置 → 添加桌面小组件」一键唤起系统添加界面。

## 最近更新

### v0.15.0（江夏 0.7.8 / 0.7.21 内容移植）
- 全局「交互震感反馈」：双端底部导航、按钮、开关、弹窗与指南页面统一轻震，滚动/拖动不触发。
- 教务优化：保留现有直接教务系统、成绩/课表/考试/GPA；新增课表定期自动更新、静默更新、失效时保存账密自动登录；覆盖在线课程时保留手动添加课程，兼容「【调】」前缀去重。
- 课表页「导课」改为弹窗：可设置 1-30 天自动更新、手动网页导课、立即更新当前课表，并显示上次更新时间与结果。
- 学期管理：有课程时先「清空」，课程为空才可「删除」；当前学期禁止删除；清空支持撤销。
- Android 常驻通知：课前提醒窗口显示「距离某课上课还有 X 分钟，上课地点在…」，按分钟刷新。
- 必备指南适配深色模式。
- 更新检查：下载直链切换到 v6.gh-proxy.org；版本比较兼容 0.7.21 特殊版本号。
- 版本号 Android 0.15.0（108）/ iOS 0.15.0（78）。

### v0.14.2（江夏 0.7.2 修复移植）
- 移植江夏校园通 v0.7.2 修复：双端课表导入支持混合单双周与列表视图解析；Android 修复下课提醒提前触发问题。
- 软件开源致谢新增「江夏校园通 (Jiangxia-Hub)」并置顶；README 同步。
- 版本号 Android 0.14.2（107）/ iOS 0.14.2（77）。

### v0.14.1（生活页与致谢）
- 生活页移除「宿舍购电」；按指定顺序重排：趣智校园、胖乖生活、快递取件、慧新易校、运动世界、志愿汇、图书馆预约、必备指南、教务系统、网上办事大厅、学校官网。
- 开源致谢补充所有已参考项目：PTU Campus、Cleanwash、HBLGLIB、ZFCheckScores、GPA_HBPU、zfn_api、ydsj-auto、astrbot_plugin_nuist_power 等。
- 版本号 Android 0.14.1（106）/ iOS 0.14.1（76）。

### v0.14.0（教务系统 + GPA）
- 新增生活页「教务系统」直接查询入口：正方教务 RSA 密码登录、成绩、课表、考试与验证码处理，cookie 加密保存。
- 成绩支持教务 GPA、百分制加权与湖理规则 GPA；同名课程按最高成绩计算。
- 课表支持覆盖导入当前学期；考试显示时间、地点、座位与性质。
- 新增 GPA 计算：手动添加课程与成绩性质，可从教务成绩导入，按湖理规则重新计算。
- 版本号 Android 0.14.0（105）/ iOS 0.14.0（75）。

### v0.13.0（图书馆预约）
- 新增生活页「图书馆预约」入口：学校统一身份认证 WebView 登录，token/cookie 加密保存。
- 支持 T1/T2 自习室与公共区域、今天/明天日期、座位列表与搜索、开放时间/占用时段展示、时段选择与预约提交。
- 预约时校验开放时间、最短/最长时长、当前时间和已有占用冲突；提供官方预约页入口用于签到、暂离、取消与预约记录。
- 版本号 Android 0.13.0（104）/ iOS 0.13.0（74）。

### v0.12.0（胖乖生活）
- 新增生活页「胖乖生活」入口：手机号 + 短信验证码登录，支持阿里云滑块验证、设备二维码/手动设备码查询、状态与公告展示、按账号隔离的设备收藏，以及支付宝官方小程序入口。
- 本页为设备只读查询；预约、下单和支付仍走官方小程序。
- 修复「设定开学日期」默认选中本周一而非今天的问题；新学期的默认开学日期同步改为今天。
- iOS CI 缓存 XcodeGen 与 DerivedData，并将单测与归档拆成并行 job，减少重复安装与串行等待。
- 版本号 Android 0.12.0（103）/ iOS 0.12.0（73）。

### v0.11.0（慧新易校）
- 新增生活页「慧新易校」入口，学号 + 慧新e校密码登录，OAuth 令牌 Keystore/Keychain 加密保存并自动续期。
- 电费查询：自动识别当前宿舍，或校区/楼栋/房间级联选择与手填参数；显示剩余电量、总用电量、估算余额和读数历史。
- 低电量提醒：可设阈值，刷新后发送本地通知（同账号 12 小时内不重复）；提供官方电费/充值页入口。
- 版本号 Android 0.11.0（102）/ iOS 0.11.0（72）。

### v0.10.1（运动世界稳定性修复）
- 修正 iOS 响应验签所使用的 RSA 公钥运算路径，并保留解密后的 MD5 校验。
- 登录、人机验证与密码认证统一去除账号首尾空白。
- iOS 退出登录时清理未上传的本地跑步状态。
- 版本号 Android 0.10.1（101）/ iOS 0.10.1（71）。

### v0.10.0（运动世界）
- 新增生活页「运动世界」入口，账号密码本地登录、GT4 人机验证、会话加密保存与服务端登出。
- 真实 GPS + 硬件计步跑步，Android 前台定位服务、iOS 后台定位与 CMPedometer，不生成模拟轨迹。
- 读取阳光跑规则与打卡点，实时显示打卡点进度/距离；结束后按运动世界官方协议生成签名、10 秒窗口与 OBS 轨迹对象，提交 save/record 并上传对象存储。
- 生活页「趣智校园」说明文字改为「宿舍洗澡/智慧饮水」。
- 版本号 Android 0.10.0（100）/ iOS 0.10.0（70）。

### v0.9.0（志愿汇）
- 新增生活页「志愿汇」入口与独立页面，支持账号密码本地登录/会话加密、免登录预览。
- 活动聚合：当前签到状态、已报名活动、附近活动、历史记录。
- 6 位活动编码签到/签退：自动判断签到/签退、实时 WGS-84 → BD-09 定位、围栏距离校验、活动时间校验；人脸核验活动提示改用官方 App。
- 工时与积分：累计/信用/荣誉工时、培训时长、公益益币、个人排名；按活动记录按月汇总工时；工时记录列表。
- 一键写入系统日历并设置原生提醒（Android 系统日历插入 / iOS EventKit 提前 10 分钟提醒）。
- 生活页「趣智校园」说明文字改为「智能饮水」。
- 课表节次调整为 13 节：08:00-08:45 … 20:20-21:05（中间含午间节次）。
- 版本号 Android 0.9.0（99）/ iOS 0.9.0（69）。

### v0.8.0（饮水机）
- 趣智校园页面拆分为**淋浴**与**饮水**两个独立板块，各自维护设备、进行中订单、计时、余额与账单。
- 按 LinYu（MIT）当前实现移植饮水机能力：服务端设备大类 / 类型名 / 设备名正向识别，冷 / 温 / 热水状态，绿色主题，接水/停水操作，设备名精简显示。
- 关联项目账户路由：按设备 `projectId` 取同一登录用户的项目账户，饮水机订单、账单、钱包与蓝牙费率均使用对应项目上下文；项目账户缺失时提示核对。
- 饮水机与淋浴订单分别持久化、分别后台监控，互不覆盖；蓝牙会话也按板块隔离。
- 新增饮水识别、水温、设备名、账单分类单元测试。
- 版本号 Android 0.8.0（98）/ iOS 0.8.0（68）。

### v0.7.1（湖理适配首版）
- 基于江夏校园通 v0.7.1 适配湖北理工学院：应用名改为「湖理校园通」，包名改为 `edu.hbpu.hub`，图标蓝圈改红圈；
- 课表改为湖北理工 8 节作息（08:00 开始、17:35-18:20 结束），最大节次同步改为 8；
- 开学日期提示改为「一般为 2 月 22 日或 8 月 31 日」；
- 生活页与首页常用服务移除乐校通、教务系统、第二课堂、故障报修、学生缴费；
- 必备指南替换为湖北理工学院校历与地图；
- 教务导入与网上办事大厅统一指向湖理统一身份认证地址，学校官网改为 `www.hbpu.edu.cn`；
- 更新检查、README 下载链接、Releases 仓库同步为新仓库 HBPU-Hub；
- 版本号 Android 0.7.1（97）/ iOS 0.7.1（67）。

## 国内下载加速

- 稳定直链（每个 Release 都会同时上传同名文件，永远指向最新版）：
  - Android：`https://github.com/25lwww/HBPU-Hub/releases/latest/download/HBPUHub.apk`
  - iOS：`https://github.com/25lwww/HBPU-Hub/releases/latest/download/HBPUHub.ipa`
- 国内加速直链（App 内检测到更新后也会自动使用这一形式，按版本号拼出）：
  - Android：`https://v4.gh-proxy.org/https://github.com/25lwww/HBPU-Hub/releases/download/v<版本>/HBPUHub.apk`
  - iOS：`https://v4.gh-proxy.org/https://github.com/25lwww/HBPU-Hub/releases/download/v<版本>/HBPUHub.ipa`
  - 更新检查接口：`https://gh-proxy.com/https://api.github.com/repos/25lwww/HBPU-Hub/releases/latest`（失败回退官方 API）
  - Release 页面：`https://gh-proxy.com/#https://github.com/25lwww/HBPU-Hub/releases/latest`
- 公共加速节点可能变动或限速，如果 `gh-proxy.com` 不可用，可换用 `https://ghfast.top/`、`https://ghproxy.net/` 等前缀（用法相同）。
- 源码 ZIP 加速：`https://gh-proxy.com/https://github.com/25lwww/HBPU-Hub/archive/refs/heads/main.zip`

## 下载与安装

前往 [Releases 页面](https://github.com/25lwww/HBPU-Hub/releases/latest)，按平台下载：

| 平台 | 文件 | 说明 |
|---|---|---|
| Android | `HBPUHub.apk` | 直接安装；如从更早版本升级，请先卸载再装（签名已统一） |
| iOS | `HBPUHub.ipa` | 未签名，需要用 Sideloadly / AltStore 以 Apple ID 自签，免费证书 7 天有效 |

- iOS 安装步骤、注意事项与常见问题：[docs/ios-install.md](docs/ios-install.md)
- 旧版本打开 App 后在「关于」里点「检查更新」会从 GitHub Releases 读取最新版本提示升级。

## 本地编译

### Android

- 环境要求：JDK 17、Android SDK 35（compileSdk 35，minSdk 26）
- 编译与单元测试：

```bash
cd android
./gradlew testDebugUnitTest assembleRelease
```

- 输出 APK：`android/app/build/outputs/apk/release/app-release.apk`
- 签名使用仓库内 `android/keystore/jiangxia-hub.jks`（沿用上游签名，别名 `jiangxia`，storePass / keyPass 均为 `jiangxiahub`），debug 与 release 共用。

### iOS

- 环境要求：macOS + Xcode（Xcode 16 / macOS 15 Intel runner 已验证），[XcodeGen](https://github.com/yonaskolb/XcodeGen)；
- 本地有 Mac 时：

```bash
cd ios
xcodegen generate
open JiangxiaHub.xcodeproj
```

- 命令行构建未签名 ipa：

```bash
cd ios
xcodegen generate
xcodebuild test -project JiangxiaHub.xcodeproj -scheme JiangxiaHub \
  -destination 'platform=iOS Simulator,name=iPhone 16'
xcodebuild archive -project JiangxiaHub.xcodeproj -scheme JiangxiaHub \
  -configuration Release -destination 'generic/platform=iOS' \
  -archivePath build/JiangxiaHub.xcarchive \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY=""
# 把 .xcarchive 里的 JiangxiaHub.app 放进 Payload/ 压缩成 .ipa 即可
```

- 没有 Mac？仓库已配置 GitHub Actions（`.github/workflows/ios.yml`，`macos-15-intel` runner），push 到 `main` 后自动跑单元测试、归档并上传未签名 ipa 产物（名为 `HBPUHub-<版本>.ipa`）。

### CI 与产物命名

- `.github/workflows/android.yml`：`ubuntu-latest`，跑 `testDebugUnitTest` 与 `assembleRelease`，产物改名 `HBPUHub-<版本>.apk`；
- `.github/workflows/ios.yml`：`macos-15-intel`，跑模拟器单元测试 + 无签名归档，产物 `HBPUHub-<版本>.ipa`；
- 发布时把这两个文件上传到 GitHub Release，并稳定命名为 `HBPUHub.apk` / `HBPUHub.ipa`，即可被客户端「检查更新」读取。

## 项目结构

```
HBPU-Hub/
├─ android/                     # Android 工程（Kotlin + Jetpack Compose）
│  ├─ app/src/main/java/edu/hbpu/hub/
│  │  ├─ MainActivity.kt        # 页面、首页、课表、我的、底部导航
│  │  ├─ Plan.kt / PlanStore.kt # 学期、课程、设置模型与本地存储
│  │  ├─ Alerts.kt              # 课表提醒与晚间汇总（AlarmManager）
│  │  ├─ Jwxt*.kt               # 教务登录、识别导课、快速填充
│  │  ├─ Qizhi*.kt / qizhi/ / ble/  # 趣智校园 API、BLE 协议（LinYu）
│  │  ├─ Widgets.kt             # 桌面小组件「当天课程表」
│  │  ├─ Backup.kt              # 备份与恢复（加密 JSON）
│  │  └─ GitHubUpdate.kt        # GitHub Release 更新检查
│  └─ app/src/test/             # JUnit 单元测试
├─ ios/                         # iOS 工程（SwiftUI，XcodeGen 配置）
│  ├─ project.yml               # 工程定义（最低 iOS 14）
│  ├─ JiangxiaHub/              # 源码（沿用上游目录名；Home/Schedule/Life/Jwxt/Qizhi/Backup …）
│  │  └─ Qizhi/                 # 趣智校园（CoreBluetooth 水控）
│  └─ JiangxiaHubTests/         # XCTest 单元测试
├─ docs/ios-install.md          # iOS 安装与使用教程
├─ .github/workflows/           # Android / iOS 云端构建
├─ LICENSE / NOTICE
└─ README.md
```

## 测试

- Android：`cd android && ./gradlew testDebugUnitTest`（课表周次 / 单双周 / 重叠 / 教务解析 / 蓝牙帧 / 微信版本判断等）
- iOS：在 Xcode 或 `xcodebuild test` 跑 `JiangxiaHubTests`（学期周次、课程匹配、配色哈希、导入导出、提醒排程等）

## 常见问题

**Q：Android 装不上（签名冲突）？**
A：本应用使用独立包名 `edu.hbpu.hub`，可与江夏校园通并存；如安装的是更早的同包名测试版，请先卸载旧版再安装（课表可先用「备份与恢复 → 导出」保存再导入）。

**Q：iOS 安装后打不开 / 7 天后闪退？**
A：免费 Apple ID 签名的证书 7 天到期，用 Sideloadly 重新签名安装即可；详见 [iOS 教程](docs/ios-install.md)。

**Q：收不到课程提醒？**
A：确认系统通知权限已授予；Android 上还需在系统设置里允许「湖理校园通」通知，并在设置中给电池优化设为「不限制」；「课程提醒」「前晚汇总」开关都要打开。

**Q：趣智校园蓝牙开阀提示「上笔账单已结清，请重新点一次」？**
A：设备里留有上一笔未结算记录，已自动结算并清理，再点一次「开始用水」即可。

**Q：备份文件能双端互换吗？**
A：可以。新版导出的 `jxhub-backup` 加密 JSON 在 Android / iOS 均可导入；也兼容旧版 JXH1 与明文 JSON。

## 声明与隐私边界

- **非官方作品**：本软件非湖北理工学院官方作品，仅由个人开发与维护，与学校官方及校内任何机构不存在隶属、合作、授权或赞助关系。
- **本地化**：课表导入通过应用内置网页直接访问学校教务系统，不在第三方服务器中继或保存账号密码；课表、提醒、偏好及备份数据均保存在手机本地，不上传云端。
- **凭据**：教务 / 趣智账密分别使用 Android Keystore / iOS Keychain 加密保存，不写入日志。
- **第三方服务**：趣智校园、快递、缴费、教务等第三方功能仅在你主动点击后与对应服务通信；学校相关系统的 IP 归其权利人所有。
- **使用提示**：学校教务、缴费、水控等第三方系统可能调整接口或规则，相关功能以实际可用为准；因使用第三方服务产生的账号、费用及数据风险由用户自行承担。

## 开源致谢

- [江夏校园通 (Jiangxia-Hub)](https://github.com/25lwww/jiangxia-hub)（本项目的上游工程，Apache-2.0）
- [CampusHub-User](https://github.com/qianyumeng0228/CampusHub-User)（相关功能参考）
- [WUTer-pocket](https://github.com/adrian147258/WUTer-pocket)（相关功能参考）
- [LinYu](https://github.com/yehu-imei/linyu)（蓝牙水控协议、签名与流程的逆向成果）
- [QuickJump](https://github.com/chuhe0719/QuickJump)（快递快捷跳转入口）
- [GKD](https://github.com/gkd-kit/gkd)（后台常驻保活思路参考）
- [ZZUPocket](https://github.com/3beuml/ZZUPocket)、[PalmZZU](https://github.com/Hutong1337/PalmZZU)（学习通通知/签到、快递取件适配器参考）
- [Schedule](https://gitcode.com/2401_87059416/Schedule)、[shangkeschedule](https://github.com/qiqqqqq517/shangkeschedule)、[轻屿课表](https://github.com/Mutx163/mikcb)（课程提醒与保活实现参考）
- [FolkPatch](https://github.com/LyraVoid/FolkPatch)、[Android Design System Skills](https://github.com/Yang-Ya-Chao/android-design-system-skills)（UI 设计参考）
- [PTU Campus](https://github.com/jbin5012-commits/PTU-campus)（志愿汇登录/工时、胖乖生活签名/登录/滑块验证参考）
- [Mashiro2000/volunteer](https://github.com/Mashiro2000/volunteer)（志愿汇旧接口参考）
- [ZYH-Lite](https://github.com/m3144732936-droid/ZYH-Lite)、[kkkzbh/bot](https://github.com/kkkzbh/bot)（志愿汇功能与公开接口参考）
- [ydsj-auto](https://github.com/blackpineapple114514/ydsj-auto)、[Zhuchen00123/android_wh_sportworld_analyse](https://github.com/Zhuchen00123/android_wh_sportworld_analyse)（运动世界协议与客户端分析参考）
- [BillHughChen03/Electricity_HBPU](https://github.com/BillHughChen03/Electricity_HBPU)、[hfut-elec-monitor](https://github.com/homebrew-fat-ice/hfut-elec-monitor)、[astrbot_plugin_nuist_power](https://github.com/wild0408/astrbot_plugin_nuist_power)（慧新易校电费与级联选房参考）
- [Cleanwash](https://github.com/MRhuang-zy/Cleanwash)（胖乖生活设备二维码与支付宝小程序入口参考）
- [YYYYYuanZi/HBLGLIB](https://github.com/YYYYYuanZi/HBLGLIB)（湖北理工图书馆预约接口参考）
- [BillHughChen03/ZFCheckScores](https://github.com/BillHughChen03/ZFCheckScores)、[openschoolcn/zfn_api](https://github.com/openschoolcn/zfn_api)（正方教务接口参考）
- [BillHughChen03/GPA_HBPU](https://github.com/BillHughChen03/GPA_HBPU)（湖北理工 GPA 计算规则参考）

## 许可

[Apache-2.0](LICENSE) · 第三方许可与归属见 [NOTICE](NOTICE) 与 `android/third_party/`

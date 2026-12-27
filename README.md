# 江夏校园通（Jiangxia Hub）

> 面向福建江夏学院学生的个人校园效率工具 · **Android（Kotlin + Jetpack Compose）+ iOS（SwiftUI）**

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84?logo=android&logoColor=white)](#)
[![iOS](https://img.shields.io/badge/iOS-14%2B-black?logo=apple&logoColor=white)](#)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](#)
[![Swift](https://img.shields.io/badge/Swift-SwiftUI-F05138?logo=swift&logoColor=white)](#)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue)](#)
[![Release](https://img.shields.io/github/v/release/25lwww/jiangxia-hub?label=Latest%20Release)](https://github.com/25lwww/jiangxia-hub/releases/latest)

**⬇️ [前往 Releases 下载最新版本](https://github.com/25lwww/jiangxia-hub/releases/latest)**

- Android：下载 `JiangxiaHub.apk` 直接安装（Android 8.0 及以上）
- iOS：下载 `JiangxiaHub.ipa`，需自签安装，步骤见 [iOS 安装与使用教程](docs/ios-install.md)
- 测试设备：一加Ace6（Android 17/ColorOS 17）/ iPhone 13 mini（iOS17.0.3）

## 项目简介

**江夏校园通** 是一款完全本地运行、无自建后端的校园工具客户端，把课表、教务导入、校园生活入口和宿舍热水集成在一个 App 里，Android 与 iOS 双端功能对齐、共用同一版本号。

- 课表数据、设置、备份全部保存在本机，不上传服务器；
- 教务登录通过内置 WebView 直连学校统一身份认证，账密仅保存在本机 Keychain/Keystore；
- 更新检查走 GitHub Releases（Android 取 apk，iOS 取 ipa）；
- 应用永久开源免费（Apache-2.0）。


## 预览图

<p>
  <img src="docs/1.jpg" width="19%" />
  <img src="docs/2.jpg" width="19%" />
  <img src="docs/3.jpg" width="19%" />
  <img src="docs/4.jpg" width="19%" />
  <img src="docs/5.jpg" width="19%" />
  <img src="docs/6.jpg" width="19%" />
</p>

## 核心功能

### 📅 首页与课表
- **今日课程**：按「节次 / 起止时间」+「课程名 / 教室」展示当天全部课程；
- **常用服务 & 必备指南**：可勾选、拖动排序，首页按保存顺序展示全部已选服务（不再限制数量）；
- **课表管理**：手动增删改课程、学期管理（新建 / 切换 / 删除）、开学日期日历（自绘，周一起始）；
- **课表展示**：七列 × 13 节网格、十一组柔和课程配色、单双周 / 周次区间、单次课程、跳课（长按停课，带撤销提示）、重叠课程聚合与角标；
- **点击课程**：单节直接进入编辑；重叠课程弹出列表可分别编辑；
- **完整信息 / 非本周课程**：可在偏好设置中开关。

### 🎓 教务
- 内置 WebView 登录学校统一身份认证（`authserver.fjjxu.edu.cn`）；
- 快速填充账密（右下角钥匙按钮，长按编辑；凭据使用系统安全存储加密）；
- **识别导课**：自动解析个人课表页，支持「清空并导入 / 覆盖 / 合并」与开学日期设置，导入前确认；
- 教务系统、网上办事大厅、学校官网内置浏览器。

### 🏫 校园生活
- 生活页两列卡片：趣智校园、乐校通、快递取件、宿舍购电、教务系统、网上办事大厅、第二课堂、必备指南、故障报修、学生缴费、学校官网；
- **乐校通**：单击按设置渠道（微信小程序 / 支付宝小程序）直达，长按修改设置；
- **快递取件**：顶部菜鸟/淘宝/拼多多/抖音快捷入口；移植 PalmZZU 适配器支持淘宝·菜鸟 / 拼多多 / 顺丰短信登录同步取件码、单号物流查询、平台安全验证、菜鸟身份码弹窗、短信取件码识别；数据全部本地 AES-GCM 加密、无后端上传；
- **必备指南**：校历、校园生活（快递站点、校园 WiFi 账密）、校园地图，支持双指缩放 1x–5x 与双击缩放。

### 🚿 趣智校园（宿舍热水）
- 手机号短信验证码登录；
- 余额、历史账单、常用设备收藏；
- **附近设备**：扫描后自动识别并显示设备名；点击就地展开收藏 / 切换通道 / 开始用水；
- **蓝牙水控**：开阀前自动补结算设备遗留记录、关阀后采集结算并写回、断线重连复核；
- **超时关水**：1 / 2 / 5 / 8 / 10 分钟档位（默认 5 分钟），后台监控自动关阀；
- 结算金额延迟时自动登记待对账，稍后自动核对并提示实际扣费；
- 手机号脱敏、用户名空值显示「江夏学子」。

### 🔔 提醒
- **上课提醒 / 课前提醒**：上课时间到点弹上课提醒；课前提醒可选 5 / 10 / 15 / 20 / 25 / 30 / 40 / 50 / 60 / 90 / 120 分钟；
- **前晚汇总**：可开关、可设置时间（默认 21:00），提示明天有几门课及第一节等课程；
- **下课提醒**可选；
- Android 通过 AlarmManager 滚动排程（21 天窗口，每天 4:05 自动重排）；iOS 通过本地通知滚动排程（64 条上限，回前台补齐）。

### 💾 备份与恢复
- 我的页独立「备份与恢复」板块：
  - **导出**：勾选课表与学期 / 设置与首页 / 趣智校园常用设备 → 输入密码加密 → 系统文件管理器保存为 `jiangxia-hub-backup-<日期>.json`；
  - **导入**：选择备份文件 → 输入密码解密 → 预览本地与备份数据量 → 选择**覆盖**/**合并**；
- 加密格式：`jxhub-backup` JSON 信封（PBKDF2-HMAC-SHA256 240000 轮 + AES-256-GCM），双端互通；同时兼容旧版 JXH1 二进制备份与明文 JSON。

### 🎓 学习通知
- 首页「学习通知」：标题右侧管理/登录；登录学习通后展示「作业」「收件箱」两行横向卡片，点击软件内弹窗看详情不跳转；已完成/已读归档并支持撤销；管理弹窗可查看归档与退出账号清空敏感信息。

### 🔄 更新检查
- 双端读取 GitHub 仓库 [Latest Release](https://github.com/25lwww/jiangxia-hub/releases/latest)；
- Android 取 `.apk` 资产，支持浏览器打开 / 应用内下载安装；
- iOS 取 `.ipa` 资产，用 Safari 打开下载后重新签名安装。

### 🎨 外观与其它
- 主题：跟随系统 / 深色 / 浅色；
- 我的页「课表概况」：当前学期与周数，右侧「赞助」入口（国内用户可扫码赞助）；
- 关于与开源致谢、反馈与建议、声明与隐私边界；
- Android 桌面小组件「当天课程表」4×2，可在「我的 → 偏好设置 → 添加桌面小组件」一键唤起系统添加界面。

## 最近更新

### v1.0.4
- 双端趣智校园结束用水冲突兜底：订单不匹配时强制结束本地订单、停止计时并等待账单核对；蓝牙关水未确认时继续云端关水。
- 版本 Android 1.0.4（116）/ iOS 1.0.4（85）。

### v1.0.3
- iOS 趣智校园点击清空后隐藏整个账单板块。
- 双端重叠课程角标改为深蓝色。
- 版本 Android 1.0.3（115）/ iOS 1.0.3（84）。

### v1.0.2
- Android 关于页更新弹窗修复粉色并补充“应用内下载”。
- iOS 学习通知/必备指南的收起/展开按钮移到“管理”右侧并持久化；生活页卡片可正常滑动。
- iOS 趣智校园恢复账单内嵌、月份切换与清空；开始用水/扫描按钮加入卡片式背景。
- 版本 Android 1.0.2（114）/ iOS 1.0.2（83）。

### v1.0.1
- iOS 常用服务增加宿舍电量查询、成绩查询、考试安排、查看学分、志愿汇、智子校园等入口。
- iOS 首页同步天气、学习通知与必备指南收起/展开；生活页分类并移除学校官网；同步课程新配色和趣智账单二级页。
- 双端备份支持志愿汇登录会话、宿舍电量绑定/历史曲线/定时设置、学习通归档记录、课表定期更新设置。
- 版本 Android 1.0.1（113）/ iOS 1.0.1（82）。

### v1.0.0
- Android 晴空蓝 UI 重构、天气卡片、液态底部导航、新图标与课程配色。
- Android 志愿汇、学分、电量等页面弹窗改用晴空蓝容器色。
- Android 新增乐校通内置入口、趣智账单二级页、志愿汇姓名修复。
- 双端宿舍电量页新增定时查询设置弹窗与电量折线图，纵轴按数值宽度自适应。
- 版本 Android 1.0.0（112）/ iOS 1.0.0（81）。

### v0.9.3
- Android 修复深色模式下志愿汇页面标题“志愿汇”仍为黑色的问题。
- Android 权限设置中“透明保活悬浮窗”补充“（可选）”。
- 双端生活页“宿舍电量查询”说明文字改为“低电预警”。
- 双端及 README 的声明与隐私边界补充“仅供学习交流”“免责声明”等说明。
- 版本 Android 0.9.3（111）/ iOS 0.9.3（80）。

## 最近更新

### v0.9.2
- 志愿汇首次进入加载超时修复：Android/iOS 网络请求强制关闭连接复用、缩短单次超时，并对个人信息读取增加自动重试；iOS 每次请求使用独立 URLSession，避免复用到已失效的连接。
- 修复首次打开长时间卡在加载、退出重进或手动刷新才成功的问题。
- 版本 Android 0.9.2（110）/ iOS 0.9.2（79）。

## 最近更新

## 国内下载加速

- 稳定直链（每个 Release 都会同时上传同名文件，永远指向最新版）：
  - Android：`https://github.com/25lwww/jiangxia-hub/releases/latest/download/JiangxiaHub.apk`
  - iOS：`https://github.com/25lwww/jiangxia-hub/releases/latest/download/JiangxiaHub.ipa`
- 国内加速直链（App 内检测到更新后也会自动使用这一形式，按版本号拼出）：
  - Android：`https://v6.gh-proxy.org/https://github.com/25lwww/jiangxia-hub/releases/download/v<版本>/JiangxiaHub.apk`
  - iOS：`https://v6.gh-proxy.org/https://github.com/25lwww/jiangxia-hub/releases/download/v<版本>/JiangxiaHub.ipa`
  - 更新检查接口：`https://gh-proxy.com/https://api.github.com/repos/25lwww/jiangxia-hub/releases/latest`（失败回退官方 API）
  - Release 页面：`https://gh-proxy.com/#https://github.com/25lwww/jiangxia-hub/releases/latest`
- 公共加速节点可能变动或限速，如果 `gh-proxy.com` 不可用，可换用 `https://ghfast.top/`、`https://ghproxy.net/` 等前缀（用法相同）；也可以把仓库导入到 Gitee/GitCode 等国内代码托管平台（手动上传 Release 附件或镜像仓库）。
- 源码 ZIP 加速：`https://gh-proxy.com/https://github.com/25lwww/jiangxia-hub/archive/refs/heads/main.zip`

## 下载与安装

前往 [Releases 页面](https://github.com/25lwww/jiangxia-hub/releases/latest)，按平台下载：

| 平台 | 文件 | 说明 |
|---|---|---|
| Android | `JiangxiaHub.apk` | 直接安装；若从很旧的版本升级，请先卸载再装（签名已统一） |
| iOS | `JiangxiaHub.ipa` | 未签名，需要用 Sideloadly / AltStore 以 Apple ID 自签，免费证书 7 天有效 |

- iOS 安装步骤、注意事项与常见问题：[docs/ios-install.md](docs/ios-install.md)
- 旧版本打开 App 后在「关于」里点「检查更新」会从 GitHub Releases 读取最新版本提示升级。

## 本地编译

### Android

- 环境要求：JDK 17、Android SDK 35（compileSdk 35，minSdk 26）
- 编译与单元测试：

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

- 输出 APK：`android/app/build/outputs/apk/debug/app-debug.apk`
- 签名使用仓库内 `android/keystore/jiangxia-hub.jks`（别名 `jiangxia`，storePass / keyPass 均为 `jiangxiahub`），debug 与 release 共用。

### iOS

- 环境要求：macOS + Xcode（Xcode 16 / macOS 15 runner 已验证），[XcodeGen](https://github.com/yonaskolb/XcodeGen)；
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

- 没有 Mac？仓库已配置 GitHub Actions（`.github/workflows/ios.yml`，`macos-15` runner），push 到 `main` 后自动跑单元测试、归档并上传未签名 ipa 产物（名为 `JiangxiaHub-<版本>.ipa`）。

### CI 与产物命名

- `.github/workflows/android.yml`：`ubuntu-latest`，跑 `testDebugUnitTest` 与 `assembleDebug`，产物改名 `JiangxiaHub-<版本>.apk`；
- `.github/workflows/ios.yml`：`macos-15`，跑模拟器单元测试 + 无签名归档，产物 `JiangxiaHub-<版本>.ipa`；
- 发布时把这两个文件上传到 GitHub Release 即可被客户端「检查更新」读取。

## 项目结构

```
jiangxia-hub/
├─ android/                     # Android 工程（Kotlin + Jetpack Compose）
│  ├─ app/src/main/java/edu/fjjxu/hub/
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
│  ├─ JiangxiaHub/              # 源码（Home/Schedule/Life/Jwxt/Qizhi/Backup …）
│  │  └─ Qizhi/                 # 趣智校园（CoreBluetooth 水控）
│  └─ JiangxiaHubTests/         # XCTest 单元测试
├─ docs/ios-install.md          # iOS 安装与使用教程
├─ .github/workflows/           # Android / iOS 云端构建
└─ README.md
```

## 测试

- Android：`cd android && ./gradlew testDebugUnitTest`（课表周次 / 单双周 / 重叠 / 教务解析 / 蓝牙帧 / 微信版本判断等）
- iOS：在 Xcode 或 `xcodebuild test` 跑 `JiangxiaHubTests`（学期周次、课程匹配、配色哈希、导入导出、提醒排程等 11 项）

## 常见问题

**Q：Android 装不上（签名冲突）？**
A：0.3.1 起统一签名；更早版本是旧的调试签名，需要先卸载旧版再安装（课表可先用「备份与恢复 → 导出」保存再导入）。

**Q：iOS 安装后打不开 / 7 天后闪退？**
A：免费 Apple ID 签名的证书 7 天到期，用 Sideloadly 重新签名安装即可；详见 [iOS 教程](docs/ios-install.md)。

**Q：收不到课程提醒？**
A：确认系统通知权限已授予；Android 上还需在系统设置里允许「江夏校园通」通知，并在设置中给电池优化设为「不限制」；「课程提醒」「前晚汇总」开关都要打开。

**Q：趣智校园蓝牙开阀提示「上笔账单已结清，请重新点一次」？**
A：设备里留有上一笔未结算记录，已自动结算并清理，再点一次「开始用水」即可。

**Q：备份文件能双端互换吗？**
A：可以。新版导出的 `jxhub-backup` 加密 JSON 在 Android / iOS 均可导入；也兼容旧版 JXH1 与明文 JSON。

## 声明与隐私边界

- **非官方作品**：本软件非福建江夏学院官方作品，仅由个人开发与维护，与学校官方及校内任何机构不存在隶属、合作、授权或赞助关系。
- **本地化**：课表导入通过应用内置网页直接访问学校教务系统，不在第三方服务器中继或保存账号密码；课表、提醒、偏好及备份数据均保存在手机本地，不上传云端。
- **凭据**：教务 / 趣智账密分别使用 Android Keystore / iOS Keychain 加密保存，不写入日志。
- **第三方服务**：趣智校园、快递、缴费、教务等第三方功能仅在你主动点击后与对应服务通信；学校相关系统的 IP 归其权利人所有。
- **使用提示**：学校教务、缴费、水控等第三方系统可能调整接口或规则，相关功能以实际可用为准；因使用第三方服务产生的账号、费用及数据风险由用户自行承担。
- **仅供学习交流**：本应用仅供学习、交流及个人校园生活辅助使用，不得用于商业用途、违法用途或对第三方系统进行干扰、滥用；请遵守学校规定及相关平台服务条款。
- **免责声明**：本应用与所对接的学校教务、完美校园、志愿汇、快递平台等第三方服务不存在隶属、合作、授权或赞助关系，相关名称、接口、商标及数据权利归各自权利人所有。因使用本应用产生的直接或间接损失、账号风险、数据风险、服务中断或合规责任，由使用者自行承担；如权利人认为相关内容侵犯其权益，请联系维护者处理。

## 开源致谢

- [CampusHub-User](https://github.com/qianyumeng0228/CampusHub-User)（相关功能参考）
- [WUTer-pocket](https://github.com/adrian147258/WUTer-pocket)（相关功能参考）
- [LinYu](https://github.com/yehu-imei/linyu)（蓝牙水控协议、签名与流程的逆向成果）
- [QuickJump](https://github.com/chuhe0719/QuickJump)（快递快捷跳转入口）
- [GKD](https://github.com/gkd-kit/gkd)（后台常驻保活思路参考）
- [ZZUPocket](https://github.com/3beuml/ZZUPocket)、[PalmZZU](https://github.com/Hutong1337/PalmZZU)（学习通通知/签到、快递取件适配器参考）
- [Schedule](https://gitcode.com/2401_87059416/Schedule)、[shangkeschedule](https://github.com/qiqqqqq517/shangkeschedule)、[轻屿课表](https://github.com/Mutx163/mikcb)（课程提醒与保活实现参考）
- [FolkPatch](https://github.com/LyraVoid/FolkPatch)、[Android Design System Skills](https://github.com/Yang-Ya-Chao/android-design-system-skills)（UI设计参考）
- [HBPU-Hub](https://github.com/25lwww/HBPU-Hub)（志愿汇功能与实现参考）
- [perfect-campus_electricity-alert](https://github.com/zuwei522/perfect-campus_electricity-alert)、[wanmeixiaoyuandianfei](https://github.com/peterli222/wanmeixiaoyuandianfei)、[campus-electricity-monitor](https://github.com/jialiangh/campus-electricity-monitor)、[wanxiao-electric-apis](https://github.com/Jursin/wanxiao-electric-apis)、[WMXY](https://github.com/Mokusei-Hana/WMXY)、[campus-power-monitor](https://github.com/devfishzen/campus-power-monitor)、[astrbot_plugin_wanmei_dorm_power](https://github.com/cyqmq/astrbot_plugin_wanmei_dorm_power)（完美校园电量查询、云缴费接口与房间结构参考）
- [sleepy](https://github.com/lingion/sleepy)、[torn-pda](https://github.com/Manuito83/torn-pda)、[DSHA](https://github.com/DSH-APP/DSHA)（ColorOS 流体云/Android 16 Live Updates 行为与样式参考）

## 许可

[Apache-2.0](LICENSE) · 第三方许可与归属见 [NOTICE](NOTICE) 与 `android/third_party/`

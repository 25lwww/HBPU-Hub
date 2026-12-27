# iOS 版安装与使用教程

江夏校园通 iOS 版以**未签名 ipa** 形式发布在 [GitHub Releases](https://github.com/25lwww/jiangxia-hub/releases/latest)（文件名 `JiangxiaHub.ipa`）。

iOS 不允许像 Android 那样直接安装未签名应用，需要用电脑以 Apple ID 对 ipa 签名后安装。下面是最常用的两种方式，任选其一即可。

## 环境与准备

- iPhone 需 **iOS 14 或更高版本**；
- 一台 Windows 或 macOS 电脑（只需第一次安装和证书过期后重签时用到电脑）；
- 一个可正常登录的 **Apple ID**（免费个人账号即可，无需付费开发者账号）；
- 最新版 `JiangxiaHub.ipa`，从 Releases 页面下载。

> 免费 Apple ID 签名的应用**证书 7 天有效**：到期后图标还在但打开会闪退，重新用电脑签一次即可（数据不会丢）。
> 同一个免费账号最多同时安装 3 个自签名应用。

## 方式一：爱思助手（推荐）

- 优点：适合小白，快捷方便
- 缺点：每7天需要手动连接电脑重新签名安装软件
1. 下载release页最新版本的ipa文件
2. 跟着这个教程来签名安装（https://www.bilibili.com/video/BV1UsbezNEPY/ ）

## 方式二：LiveContainer+SideStore（推荐）

- 优点：无感快捷指令续签
- 缺点：需要美区id
1. 下载release页最新版本的ipa文件
2. 跟着这个教程来签名安装（https://www.bilibili.com/video/BV1rok4zTEDQ ）

## 方式三：Sideloadly（Windows / macOS）

- 优点：会自动续签，不用理会软件的失效
- 缺点：需要花点时间跟教程钻研，上手有点门槛
1. 从 <https://sideloadly.io/> 下载并安装 Sideloadly；
2. 用数据线连接 iPhone，在手机上点「信任此电脑」；
3. 打开 Sideloadly：
   - **IPA** 框选择下载好的 `JiangxiaHub.ipa`；
   - **Apple ID** 填你的 Apple ID；
   - 左侧 **iDevice** 选择你的 iPhone；
4. 点击 **Start**，按提示输入 Apple ID 密码或双重认证验证码；
5. 等待显示 `Done` 后，在 iPhone 上打开：
   **设置 → 通用 → VPN 与设备管理 → 开发者 App → 你的 Apple ID → 信任**；
6. 回到桌面打开「江夏校园通」，首次启动时允许通知；使用趣智蓝牙水控时允许蓝牙。

## 方式四：AltStore / SideStore（需iOS18+）

- 优点：可自动续签
- 缺点：需要手机和电脑在同一wifi下，且续签依赖电脑的运行
1. 电脑安装 AltServer，把 AltStore 安装到手机（AltStore 官方教程：<https://altstore.io/>）；
2. 在 AltStore 中登录同一个 Apple ID；
3. 用数据线连接电脑后，在 AltStore 的「My Apps → +」里选择 `JiangxiaHub.ipa` 安装；
4. 安装后在手机「设置 → 通用 → VPN 与设备管理」信任开发者证书；
5. AltStore 会在电脑同 Wi-Fi 下自动续签（需保持 AltServer 运行），避免 7 天过期。

## 首次使用建议

- **权限**：通知（课程提醒 / 前晚汇总）、蓝牙（趣智校园蓝牙水控）；
- **备份**：我的 → 备份与恢复，支持导出加密 JSON 备份（与 Android 互通），升级或重装前建议先导出（如果用的是爱思助手可以不用理会，该软件可自动备份与恢复数据）；
- **更新**：应用内「关于 → 检查更新」会读取 GitHub Releases 最新版；下载新 ipa 后重复上面的签名步骤覆盖安装即可（同一签名下数据保留）；
- **教务导入**：我的 → 教务登录 → 完成统一身份认证 → 打开「信息查询 → 个人课表查询」→ 点底部「识别导课」，确认导入并设置开学日期。

## 常见问题

**打不开 / 提示「未受信任的开发者」**
设置 → 通用 → VPN 与设备管理 → 信任对应 Apple ID。

**打开后立刻闪退**
多半是签名过期（7 天）：删除或保留图标都可以（注意备份好数据以免丢失），用 爱思助手/Sideloadly 重新签名安装即可。

**提示「无法安装，已达 3 个免费应用上限」**
免费 Apple ID 同时最多 3 个自签应用，删除不用的自签应用或等待旧的过期后再装。

**收不到课表提醒**
到「设置 → 通知 → 江夏校园通」确认允许通知；应用内「我的 → 课程提醒」打开「课程提醒」和「前晚汇总」；iOS 会在打开 App 时自动补齐未来通知排程。

**趣智校园蓝牙水控**
iOS 无法拿到蓝牙广播 MAC，扫描后会自动连接设备并从状态帧反查设备信息；请保持靠近设备、蓝牙开启并授予蓝牙权限。若提示「未能核验设备信息」，把设备放近再点一次扫描。

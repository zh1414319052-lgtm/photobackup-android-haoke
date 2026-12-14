# 照片即时备份（PhotoBackup）— 浩科社区优化版

[![License: GPL](https://img.shields.io/badge/License-GPLv2%20%2F%20GPLv3%2B-14726A.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-5.0%2B%20(API%2021–35)-14726A.svg)](https://www.haoke.org/software/7233dd673d0c6e00)

- **官方正式版下载与更新说明（浩科工具站）**：https://www.haoke.org/software/7233dd673d0c6e00
- **当前正式版本**：`0.11.0-haoke.3`（`versionCode 37`）
- **独立正式包名**：`fr.s13d.photobackup.haoke`（与上游 F-Droid 官方包 `fr.s13d.photobackup` 安全共存，无签名冲突）
- **上游开源项目**：[PhotoBackup/client-android](https://github.com/PhotoBackup/client-android)（原作者 Stéphane Péchard，官方主页 https://photobackup.github.io/，基于上游 `v0.11.0` / commit `2d632b8` 增量维护与现代化重构）
- **开源协议**：GNU General Public License v2.0 / GPL-3.0-or-later（完整保留上游 `LICENSE` 与版权声明；新增依赖 OkHttp、SMBJ、ZXing 均为 Apache-2.0）

---

## 中文说明

### 核心功能与本版亮点（`0.11.0-haoke.3`）

1. **三大存储后端自由切换**
   - **PhotoBackup 原生协议**：完整保留 `/test` 探测、SHA-512 multipart 上传、`200/409` 去重兼容、HTTP Basic Auth 与受控重定向。
   - **WebDAV 后端**：纯 OkHttp 原生实现，直连群晖 / 飞牛 / 威联通 NAS、Alist、Nextcloud、Rclone；支持 `PROPFIND`/`OPTIONS` 连接测试、`MKCOL` 按 `YYYY/MM` 自动归档、`HEAD` 同大小秒跳过与流式 `PUT`。
   - **SMB2/SMB3 局域网共享后端**：基于 `SMBJ 0.13.0` 直连 Windows / macOS / NAS 共享文件夹，支持自定义端口、子目录、账号/匿名/域名登录、自动按 `YYYY/MM` 建目录与 64 KB 分块流式上传。
2. **内网优先 / 外网备用双地址 + 家庭 Wi-Fi（SSID）白名单**
   - 三种后端均支持配置主地址（局域网优先）与备用地址（外出公网/域名/VPN），主地址不可达时自动故障切换。
   - 支持配置家庭 Wi-Fi 名称白名单，外出连接其他 Wi-Fi 时静默等待不打扰，回家自动续传。
3. **电源保护、文件过滤与安全空间释放**
   - 新增「仅充电时自动备份」开关与「低电量自动暂停」阈值（默认 20%），前台服务动态监听电源恢复自动续传。
   - 支持「跳过极小缓存图」与「移动网络单文件上限」过滤。
   - 上传日志支持实时搜索、状态计数筛选、长按多选批量上传、一键重试失败项、重置同步状态，以及 Android 11+ 调用系统原生 `MediaStore.createTrashRequest()` 的回收站二次确认空间释放。
4. **实时进度、系统分享直传、二维码导入导出与建站指引**
   - 首页与通知栏同步显示当前文件名、上传百分比、实时网速（KB/s / MB/s）与累计已安全备份体积。
   - 支持从系统相册、微信、文件管理器通过「分享」菜单直接上传。
   - 支持相机扫码与相册选图导入服务器配置，支持导出配置二维码（默认排除密码/摘要），内置三协议新手快速部署指引。
5. **全新「柔光微立体 2.5D 陶瓷质感工艺」全量 UI 与同风格图标**
   - 重绘首页、配置服务器、上传日志、关于页、系统分享弹层及全部对话框/溢出菜单（适配浅色/深色主题、Android 15 Edge-to-Edge，无默认 M3 淡紫底色），配套全新 2.5D 陶瓷质感自适应图标与物理按压微动效。
6. **中英文双语与现代 Android（API 21–35）修复**
   - 严格依据系统首选语言第一项自动切换应用名与全部文案（任何 `zh*` 简/繁变体→简体中文「照片即时备份」，英文或其他语言→英文「PhotoBackup」）。
   - 升级至 Gradle 8.9 / AGP 8.7.3 / `compileSdk 35` / `targetSdk 35` / AndroidX / OkHttp 4.12.0，修复 Android 11+ MediaStore SQL 崩溃（#78）、HTTP/2 `:status` 异常（#63）、合规 `dataSync` 前台服务与 `NetworkCallback` 续传（#57）等多项历史问题。
7. **Ed25519 签名版本更新通知**
   - 接入 `haoke.org` Android v2 签名更新检查（零遥测、无强制下载，仅在用户点击后由系统浏览器打开浩科工具站对应版本页）。

### 正式版产物核验信息

- **正式安装包**：请前往 [浩科工具站详情页](https://www.haoke.org/software/7233dd673d0c6e00) 下载
- **版本**：`0.11.0-haoke.3`（`versionCode 37`）
- **最低 / 目标系统**：Android 5.0（API 21）– Android 15+（`targetSdk 35`），纯 Java 架构无关（兼容 `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64`）
- **安装包大小**：`4,751,341` 字节（约 4.53 MB）
- **APK SHA-256**：`8e361c44799e812a925de8b45d2e3420066c1eebf16f9f7dbff2961e0953d88e`
- **发布签名证书 SHA-256（RSA-4096）**：`9cded5db3fe48dcc926f0a1dbab24f89440046bbc2c403c522d0d3e08a867814`

### 验证记录与已知边界

- **自动化测试（PASS）**：`./gradlew testReleaseUnitTest` 共 12 项全部通过（含双语主语言映射、偏好迁移、三后端配置与二维码往返、SSID 白名单、Ed25519 RFC 8032 与 `haoke.org` v2 签名互通/防回滚/防篡改测试）。
- **静态检查（PASS）**：`./gradlew lintRelease` 为 `0 Errors`。
- **物理真机验收（PASS）**：已在一台 Android 17 真机（`PKG110`，`1080×2376 @ 480 dpi`）完成全新安装、同签覆盖升级、冷启动（192 ms）、全页面与弹窗/溢出菜单视觉复查、系统自适应图标核验与「检查浩科版更新」手动检查，全程无崩溃。
- **已知限制与未测边界**：
  - Android 8.1+ 读取当前 Wi-Fi SSID 需开启系统定位并授予位置权限（也可直接手动输入家庭 Wi-Fi 名称）；
  - SMB 后端仅支持 SMB2/SMB3，不支持已淘汰的 SMBv1；
  - 本版尚未在真机连接真实外部 PhotoBackup / WebDAV / SMB 服务器执行大批量相册上传、相机扫码、系统分享直传与回收站空间释放实机压测。

### 本地编译方式

需要 JDK 17/21 与 Android SDK（API 35）：

```bash
./gradlew testReleaseUnitTest lintRelease assembleQa
```

构建签名的正式版时，通过进程环境变量传入你自己的签名库（请勿将私钥或密码写入仓库）：

```bash
HAOKE_STORE_FILE=/path/to/release.p12 \
HAOKE_KEY_ALIAS=your-alias \
HAOKE_STORE_PASS=... \
HAOKE_KEY_PASS=... \
./gradlew assembleRelease
```

---

## English Overview

**PhotoBackup (Haoke Community Edition)** is a modernized, open-source Android client for backing up device photos and videos directly to your own self-hosted storage, built on top of [PhotoBackup/client-android](https://github.com/PhotoBackup/client-android) by Stéphane Péchard under GPLv2 / GPLv3+.

- **Official Download & Release Page**: https://www.haoke.org/software/7233dd673d0c6e00
- **Release**: `0.11.0-haoke.3` (`versionCode 37`), `applicationId`: `fr.s13d.photobackup.haoke` (coexists safely alongside upstream `fr.s13d.photobackup`)
- **APK Size / SHA-256**: `4,751,341` bytes / `8e361c44799e812a925de8b45d2e3420066c1eebf16f9f7dbff2961e0953d88e`
- **Release Certificate SHA-256**: `9cded5db3fe48dcc926f0a1dbab24f89440046bbc2c403c522d0d3e08a867814`

### Highlights
- **Three Backends**: Native PhotoBackup protocol, **WebDAV** (Synology/QNAP/fnOS NAS, Alist, Nextcloud, Rclone), and **SMB2/SMB3** LAN shares (`SMBJ 0.13.0`) with automatic `YYYY/MM` folder archiving.
- **LAN/WAN Failover & Home Wi-Fi Whitelist**: Primary LAN + fallback WAN target failover and SSID whitelist quiet waiting.
- **Power & Filter Guards**: Charging-only mode, configurable low-battery pause with automatic resume, tiny-file skip, and mobile single-file size cap.
- **Live Progress, Share Sheet & Journal Tools**: Live progress/speed readout in app and notification, Android Share Sheet direct upload, live search, long-press multi-select batch upload, QR config import/export (credentials omitted by default), quick setup guide, and OS-confirmed Trash space cleanup (`MediaStore.createTrashRequest` on Android 11+).
- **Tactile 2.5D Ceramic UI & Icon**: Full Soft Tactile 2.5D Ceramic redesign (light/dark themes, Edge-to-Edge, zero M3 lavender popups, tactile press micro-motion) with a matching 2.5D ceramic adaptive icon.
- **Strict Bilingual Primary-Language Support**: Simplified Chinese (`照片即时备份`) when the first system language is `zh*`; English (`PhotoBackup`) for `en*` or any other primary language.
- **Ed25519 Signed Update Checks**: Verifies signed Android v2 update metadata from `haoke.org` with zero telemetry and user-clicked external browser navigation.

### Verification Summary
- `testReleaseUnitTest`: 12/12 passed; `lintRelease`: 0 errors.
- Verified on physical Android 17 handset (`PKG110`): clean install, same-signature upgrade, 192 ms cold start, full UI/dialog/popup/adaptive-icon visual audit, and manual update check with zero crashes. Live end-to-end bulk uploads against external PhotoBackup/WebDAV/SMB servers, live camera QR scan, Share Sheet upload, and Trash cleanup were not tested on hardware.

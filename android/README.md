# 鹊可の梗力收购工具（安卓版）

《星布谷地》梗力收购用的“逐条粘贴文本”工具，安卓移植版。对应 Windows 版 LinePaste 的“导入多行文本 → 一条条放进剪贴板/输入框”思路；由于安卓没有 `Ctrl+V` 全局监听，改为三种用法：专用输入法、悬浮球、无障碍自动发送。

- 包名：`com.linepaste.android`（v1.0.0 起未变，可覆盖安装保留已导入文本与进度）
- 版本：**v1.3.0**（versionCode 4）
- 系统要求：Android 6.0+（推荐 Android 10+）
- 安装包：[`release/鹊可の梗力收购工具-v1.3.0.apk`](release/鹊可の梗力收购工具-v1.3.0.apk)
- 详细图文步骤见 [`release/鹊可の梗力收购工具-v1.3.0-使用说明.txt`](release/鹊可の梗力收购工具-v1.3.0-使用说明.txt)

## 功能

1. **专用输入法「鹊可の梗力收购键盘」**：键盘上显示“第 x/N 条”和当前条预览，按大按钮把这一条写进当前输入框并自动前进；可重输本条 / 上一条 / 复制到剪贴板 / ⌫退格 / 切回其他键盘。最稳，不弹任何界面。
2. **悬浮球**：可拖动的“粘 x/N”小球，点开面板可“复制下一条 / 上一条 / 重置 / 启停自动发送 / 收起”。v1.2.0 起复制**只写剪贴板**，不再弹应用界面。
3. **自动发送（无障碍，可选）**：坐标校准（把准星拖到输入框和发送按钮）后，自动执行“写剪贴板 → 点输入框 → 粘贴 → 点发送”，按设定间隔逐条发送。
   - **发言检测（v1.3.0）**：点输入框后若键盘未弹出 / 没有可编辑焦点（《星布谷地》的非发言环节），不粘贴、不消耗当前条，约每 3 秒重新点一次输入框试探；轮到自己发言或进入自由发言能输入时自动继续。
   - 开始前若系统键盘已开着，会自动按一次「返回」收起后再按正常流程执行（v1.3.0 修复开头几条贴不上的问题）。
   - 发送间隔 `auto_interval`：默认 3000ms，最小 1000，最大 600000（用于避开游戏发送冷却）。
   - 输入框弹出等待 `auto_input_wait`：默认 800ms，范围 200–10000。
   - 粘贴优先走无障碍 `ACTION_PASTE`，失败则长按输入框 650ms 后在弹出菜单里点“粘贴”。

## 目录结构

```
android/
├─ AndroidManifest.xml          清单：4 个组件 + 悬浮窗/前台服务/通知权限，无网络权限
├─ build-apk.ps1                无 Gradle 构建脚本（aapt2 → javac → d8 → zipalign → apksigner）
├─ linepaste.keystore           签名密钥（alias/pass 均为 linepaste2026，仅用于本工具更新一致性）
├─ icon_source.png              图标原图（鹊可头像）
├─ res/                         strings / 输入法 method / 无障碍配置 / 通知图标 / 启动图标
├─ src/com/linepaste/android/
│  ├─ MainActivity.java           主界面：导入、保存、进度、悬浮窗开关、自动发送设置
│  ├─ PasteKeyboardService.java   输入法服务
│  ├─ FloatingService.java        悬浮球前台服务（specialUse）
│  ├─ AutoClickService.java       无障碍服务：点击/长按/粘贴
│  ├─ AutoEngine.java             自动发送状态机与间隔控制
│  ├─ CalibrateService.java       坐标校准浮层
│  └─ QueueStore.java             队列与设置持久化（SharedPreferences）
└─ release/                     已编译的 APK 与使用说明
```

## 从源码编译

环境：Windows + JDK 21 + Android SDK（build-tools 36.0.0、platform android-34）。无需 Gradle / Android Studio。

```powershell
pwsh -NoProfile -File .\android\build-apk.ps1
```

脚本会在 `android/` 的上一级输出 APK，并自动执行 `apksigner verify` 校验。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `SYSTEM_ALERT_WINDOW` | 悬浮球、坐标校准准星 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 悬浮球常驻通知 |
| `POST_NOTIFICATIONS` | 显示悬浮球通知（Android 13+） |
| 无障碍服务 `AutoClickService` | 自动发送时点击坐标、粘贴、点“粘贴”菜单；不读取或上传屏幕内容 |

本应用**不申请网络权限**，不会上传任何数据；文本只保存在本机 App 私有存储中。

## 说明与已知限制

- “安卓 10+ 后台写剪贴板直接允许（仅限制读）”来自 AOSP `ClipboardService` 源码；v1.2.0 已移除 v1.1 的透明 Activity 兜底。
- 自动发送依赖“输入框可被无障碍聚焦或弹系统键盘 + 发送按钮位置固定”，未在真机上完整实测；若游戏为全屏自绘输入框可能失效，此时请用输入法或悬浮球用法。
- `linepaste.keystore` 为公开的自签名密钥，只能保证同一签名下覆盖安装，不适用于上架应用商店。
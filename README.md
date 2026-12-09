# 慧眼屏幕助手 · 安卓版（ScreenEye Android）

安卓端「看屏幕 → 识别 → 自动点」的小工具，是 PC 版 [ScreenEye](https://github.com/wc7891pc/ScreenEye) 的移植。

**不用 root**：靠系统「无障碍服务」模拟点击与滑动，靠「屏幕录制授权（MediaProjection）」读取屏幕画面；
识别文字用 ML Kit 中文 OCR，认图标用 OpenCV 模板匹配。全程本地处理，不上传任何截图或识别结果。

- 包名：`com.huayan.screene`（调试版 `com.huayan.screene.debug`）
- 当前版本：**1.5**（versionCode 6）
- 系统要求：Android 8.0（API 26）及以上，arm64-v8a / armeabi-v7a
- 语言/构建：Kotlin + Gradle（AGP 8.5.2 / Gradle 8.9 / JDK 17）

## 功能

- **规则引擎**：三种触发方式
  - 文字：指定区域出现某段文字就动作
  - 秒数：指定区域里的倒计时数字「停住 N 秒」就动作（必须带「秒」字，避免误触关卡数字）
  - 图案：指定区域出现某个图标/按钮（模板匹配，可调相似度）
- **动作**：点击指定坐标、点在图案中心、滑动、等待、返回等，可串成序列
- **动作录制**：截一张图，在图上点几下、写几行滑动，回放即成
- **悬浮窗**：运行中可随时启停、看日志、切规则
- **日志**：每次触发/未触发都写清原因（例如「有数字但没有『秒』字，不触发」）

详细用法见 [docs/使用说明.md](docs/使用说明.md)。

## 检查更新（v1.5）

设置页底部「版本与更新」：

- **检查更新**：同时查询 GitHub 与 Gitee 的 Releases（GitHub 优先，接口限流时自动退化为解析发行页），比较版本号后提示新版本、包大小与更新说明。
- **下载并安装**：App 内直接下载 APK（进度条可取消），下载完拉起系统安装器覆盖安装。首次使用需要允许「安装未知应用」——
  Android 8.0 起由系统把关，App 无法静默安装，这是设计上的安全边界。
- **启动时自动检查**：默认开启，每天最多一次；发现新版会弹提示，不会自动装。可在同一处关掉。
- 只替换 APK 本体：规则、动作、日志、设置都存在应用数据里，覆盖安装后保留。
- 更新包放在 `cacheDir/updates/`，并通过 FileProvider 交给安装器，不暴露 `file://` 路径。

## 更新日志

**v1.5（versionCode 6）· 稳定性修复**

- 修复「识别到一次之后就不再识别」：
  - 秒数触发在命中后把计时归零，同一个数字长期停住也能再过一周期再触发，不再一次就哑掉；
  - 画面完全静止时系统不再推新帧，现在会把上一帧按当前时刻续上，避免引擎一直等一帧新的；
  - 采集端不再手动关闭硬件缓冲（旧代码会和 `Image.close()` 重复释放），单帧转换失败也不再让采集线程停摆，连续多次失败会自动重建虚拟屏幕；
  - 换下来的旧帧位图会回收，长时间运行不再一直堆内存。
- 修复「配置没填全时命中过一次就长时间静默」：没取到点击位置、没选动作等情况下不再消耗次数与冷却，日志会说明缺什么。
- 取点 / 框选流程中断时（停留超过 3 分钟）自动恢复规则运行，不再被它挡住。
- 画面长时间没有更新时日志会明确提示，而不是悄悄不动。

## 安装

1. 到 [Releases](../../releases) 下载最新 `ScreenEye-Android-v1.5.apk`，传到手机安装。
2. 系统提示「未知来源应用」时允许安装；小米/OPPO/vivo/华为提示「安全风险」选「继续安装」。
3. 打开 App，首页三张状态卡会告诉你还差哪一步：
   - **无障碍点击服务**：去系统设置里打开「慧眼屏幕助手」
   - **屏幕捕获**：点「开启」→ 系统弹「开始录制或投放屏幕？」→ 选整个屏幕 → 允许
   - 两项都绿了，点「开始」即可

> 手机重启或被系统清理后，屏幕捕获需要重新授权一次（安卓系统限制，任何免 root 方案都一样）。

## 权限与隐私

| 权限 | 用途 |
| --- | --- |
| 无障碍服务（AccessibilityService） | 执行点击、滑动、返回等手势；监听前台应用以便悬浮窗跟随 |
| 屏幕捕获（MediaProjection） | 读取屏幕画面做 OCR / 模板匹配，仅在点「开始」后运行 |
| 通知 | 常驻通知栏显示运行状态与停止按钮 |
| 忽略电池优化（可选） | 防止长时间运行被系统杀掉 |

- 所有画面只在设备内存中处理，**不联网、不上传、不写外部存储**（除非你主动导出日志）。
- 无障碍服务是本项目唯一能"操作其它应用"的通道，请只在你信任的场景使用；随时可在系统设置里关闭。

## 自己编译

准备 JDK 17、Gradle 8.9、Android SDK（platform 34 + build-tools 34.0.0）。

```bash
# 1. 指向你的 Android SDK
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 2. 配置签名（可选；不配也能编，只是 release 包未签名）
cp keystore.properties.example keystore.properties
# 编辑 keystore.properties，填入 storeFile / storePassword / keyAlias / keyPassword
# 并把你的 .jks 放到 keystore/ 目录（该目录已在 .gitignore 中）

# 3. 构建
gradle assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk（已签名则可直接安装）
```

调试版：`gradle assembleDebug`（包名带 `.debug` 后缀，可与正式版共存）。

**注意**：仓库不含签名密钥。要用自己的 keystore，别复用别人的；签名一旦公开，任何人都能签出"你的应用"的更新包。

## 目录结构

```
app/src/main/java/com/huayan/screene/
├── access/      无障碍服务、悬浮窗、覆盖层、手势执行
├── capture/     屏幕捕获服务与帧分发
├── engine/      规则引擎、OCR、模板匹配、动作回放、文本工具
├── model/       规则与动作的数据结构
├── store/       规则/动作持久化与日志
├── ui/          主界面、规则编辑、动作录制
└── util/        偏好设置、屏幕工具、时间解析等
```

## 相关仓库

- PC 版（Windows，PySide6 + RapidOCR）：https://github.com/wc7891pc/ScreenEye ｜ https://gitee.com/zhangjiahang7891/ScreenEye

## 许可

自身代码 MIT（见 [LICENSE](LICENSE)）。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，
其中 OCR 依赖的 Google ML Kit 为闭源 SDK（构建时由 Gradle 拉取，本仓库不分发其二进制）。

## 免责声明

本工具用于自动化你自己有权操作的应用界面。请遵守目标应用的服务条款与当地法律法规；
因使用本工具导致的账号风险、封禁或损失，由使用者自行承担。

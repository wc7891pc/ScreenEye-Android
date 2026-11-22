# 第三方组件与许可说明（安卓版）

本项目自身代码以 MIT 许可发布（见 LICENSE）。下面是运行与构建时用到的第三方组件。

## 运行时依赖

| 组件 | 版本 | 许可 | 说明 |
| --- | --- | --- | --- |
| Google ML Kit Text Recognition（中文） | 16.0.1 | **闭源 SDK，按 Google 服务条款使用** | 本仓库**不包含**其二进制与模型文件，构建时由 Gradle 从 Google Maven 下载。详见下节说明 |
| OpenCV（org.opencv:opencv） | 4.14.0 | Apache-2.0 | 模板匹配与图像处理 |
| AndroidX Core / AppCompat / Activity / ConstraintLayout | 见 app/build.gradle | Apache-2.0 | 基础库 |
| Material Components for Android | 1.12.0 | Apache-2.0 | 界面控件 |
| Kotlin & kotlinx-coroutines-android | 1.9.24 / 1.8.1 | Apache-2.0 | 语言与协程 |
| JUnit（仅测试） | 4.13.2 | EPL-1.0 | 单元测试 |

## 关于 ML Kit（重要）

- 本仓库是**源码仓库**，不含、也不分发 ML Kit 的任何 `.aar`、`.jar`、`.so` 或模型文件（`mlkit-google-ocr-models` 等）。它们由 Gradle 在构建时拉取。
- 发布到 Release 的 APK 是按 ML Kit 条款正常使用该 SDK 打包出的应用成品，不是把 SDK 单独再分发。
- 使用 ML Kit 需遵守 [Google APIs 服务条款](https://developers.google.com/terms) 与 [ML Kit 使用条款](https://developers.google.com/ml-kit/terms)；如需商用请自行确认这些条款对你场景的要求。
- 若你希望仓库完全不依赖闭源 SDK，可把 `app/src/main/java/com/huayan/screene/engine/OcrEngine.kt` 替换为 Tesseract、PaddleOCR 等开源 OCR 实现（接口很小，替换成本不高）。

## 其他

- 应用图标、界面文案为本项目原创。
- 无障碍服务仅用于在用户主动开启并点击「开始」后模拟点击/滑动，不做后台静默操作，不上传任何屏幕内容。

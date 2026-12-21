# 构建与贡献

## 开发环境

- 用 Git 克隆仓库，保留 `.git` 目录。Windows 建议选择简短的英文路径。
- 使用 Android Studio 安装 Android SDK Platform 37，设置 `ANDROID_HOME` 或在本机 `local.properties` 配置 `sdk.dir`。
- Gradle 运行环境可用 JDK 21，另请确保 Gradle 能找到 Java 17 工具链。
- 准备 Python 3 和 curl。部分系统需要将下文的 `python` 换为 `python3`。

## 准备模型

在项目根目录运行 `python scripts/fetch-panel-model.py`。脚本会把[分格模型](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n)保存为 `data/src/main/assets/panel_detector/model.tflite`。如已手动下载 `manga_panel_detector_int8.tflite`，将它改名并放到上述位置，再运行脚本校验即可。文件不匹配时脚本会停止，保留原文件。

三个超分模型已随源码提供。详见[模型说明](MODEL_ATTRIBUTION.md)。

## 构建和测试

```sh
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest :data:testDebugUnitTest
```

Windows 使用 `.\gradlew.bat`。Debug 包名为 `io.github.huacao59109.gezimanga.dev`。安装后可用自己的本地漫画验证单格阅读、跨页预载、长按切换和转屏。验证分格时可在断网状态下打开之前没有读过的本地章节。

公开源码没有附带签名密钥、Firebase 配置或上游服务的 OAuth 凭据。默认构建无需启用遥测。要调试书目追踪登录，请使用自己的应用注册信息，在 `app/src/main/java/eu/kanade/tachiyomi/data/track/` 对应服务的 `*Api.kt` 中本地配置所需的 `CLIENT_ID`、`CLIENT_SECRET` 或 `CLIENT_REFERENCE`。请勿提交个人凭据。

## 正式构建

准备好模型后运行 `./gradlew :app:assembleRelease`。正式版使用包名 `io.github.huacao59109.gezimanga`，关闭调试和性能分析，开启 R8 与资源压缩。输出位于 `app/build/outputs/apk/release/`。使用 Android SDK Build Tools 的 apksigner 和自己的发布密钥进行签名（R26 兼容版启用 V1、V2 和 V3），再执行 `apksigner verify --verbose` 验证。请为后续更新妥善备份密钥。

## 提交改动

欢迎在[本项目的 Issues](https://github.com/huacao59109/gezi-manga/issues) 反馈问题。请附上 Android 版本、阅读模式和复现步骤。涉及裁切边界的问题，优先使用自绘示意图或归一化坐标，并为修复补充测试。请勿上传私人书库、设备标识或签名文件。

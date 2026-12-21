<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" width="88" alt="格">

# 格子漫画 · Gezi Manga

**[下载 R26 正式版 APK（ARM64）](https://github.com/huacao59109/gezi-manga/releases/download/r26/gezi-manga-r26-arm64-v8a.apk)**　·　[版本说明与校验值](https://github.com/huacao59109/gezi-manga/releases/tag/r26)

**[下载 R26 兼容版 APK（ARM64）](https://github.com/huacao59109/gezi-manga/releases/download/r26-compat/gezi-manga-r26-compat-arm64-v8a.apk)**　·　[兼容版说明与校验值](https://github.com/huacao59109/gezi-manga/releases/tag/r26-compat)

口袋阅二代等设备如果提示「没有文件管理器」，请使用兼容版，选择「使用默认存储目录」。兼容版可直接覆盖 R26 正式版，已选目录会保留。兼容版内部版本号较高，通常无法直接降级回 R26 原版。

适用于 Android 8.0 及以上的 ARM64 手机。正式版使用独立包名和签名，可与早期测试版共存。从测试版迁移时，请先备份书库，再在正式版恢复。

在手机上逐格读漫画。开启「每页显示一个分镜」后，一次翻页切换一格，阅读器会预载相邻内容。长按音量键可以看回整页，再长按就能回到刚才那一格。

这是基于 [Yomihon v0.4.3](https://github.com/yomihon/yomihon/tree/v0.4.3) 和 [Mihon](https://github.com/mihonapp/mihon) 的独立 Android 项目，与上游团队没有隶属关系。仓库不提供漫画内容。

## 阅读方式

| 功能 | 用法 |
| --- | --- |
| 逐格阅读 | 在分页阅读器里开启「每页显示一个分镜」。转动手机时保留当前格和已完成的高清结果，按新屏幕尺寸重新居中。 |
| 音量键 | 默认开启。音量＋翻上一页，音量－翻下一页，长按任一键切换整页和单格。 |
| 单格高清增强 | 默认关闭。对需要放大的格子先显示原图，再后台增强并预载下一格。可选 waifu2x 和两款 Real-CUGAN 模型，速度取决于设备。 |
| 高清标记 | △ 无需增强，□ 处理中，○ 增强完成。标记在页码右侧，隐藏页码后占用页码的位置。 |
| 浩瀚小 Q | 默认关闭。先在系统蓝牙中配对，再在阅读器设置中开启。上下键翻前后页，左下快门键翻下一页。 |

使用小 Q 随格旋转时，请从竖屏开始，解锁电机并留出转动空间。启用「旋转横向图片」后，遇到实际旋转的横格会切换方向，连续横格不会重复转动。应用不测量夹子的初始角度。

## 没有系统文件夹选择器的设备

首次设置时点「使用默认存储目录」。支持传统存储权限的设备可以授权使用内部共享存储的 `GeziManga` 文件夹。本地漫画放在它的 `local` 子目录，下载和自动备份分别存放在 `downloads` 和 `autobackup`。

如果共享目录不可用，应用会显示可用的专属目录。确认前请核对路径，卸载会清除该目录中的文件。也可以在「数据与存储」里更改位置。更改位置不会自动搬迁已有内容。

## 分格如何工作

分格模型在手机本地检测格子和文字区域。阅读器利用文字框调整裁切范围，优先合并共享对白的相邻小格，对较大的格子尽量只补出越界的气泡，并利用未归属的对白找回漏格。复杂排版仍可能识别错误，可长按音量键查看整页。

**模型随 APK 安装，阅读时可以离线分格。** 源码仓库不存放分格权重。自行构建时需要下载一次，脚本会核对 SHA-256。R26 已移除原有的文字识别和查词功能，分格无需 OCR 模型。

## 从源码构建

准备 Git、Python 3、curl、JDK 和 Android SDK，详见[构建说明](CONTRIBUTING.md)。请用 Git 克隆，构建脚本会读取提交信息。

```sh
git clone https://github.com/huacao59109/gezi-manga.git
cd gezi-manga
python scripts/fetch-panel-model.py
./gradlew :app:assembleDebug
```

Windows 下最后一步使用 `.\gradlew.bat :app:assembleDebug`。安装包输出到 `app/build/outputs/apk/debug/`。自行构建使用本机签名，无法直接覆盖签名不同的已安装版本。

## 许可与致谢

本仓库的应用源码采用 [Apache License 2.0](LICENSE)。模型及其权重另有许可，详见[模型来源、许可与数据集引用](MODEL_ATTRIBUTION.md)。发布包含模型的安装包前，请核对相应许可要求。

感谢 Tachiyomi、Mihon、Yomihon 及各模型作者的工作。

- Copyright © 2015 Javier Tomás
- Copyright © 2024 Mihon Open Source Project
- Copyright © 2025 Yomihon

# Lanvize Beauty

*[English](README.md) | 中文*

基于 Jetpack Compose 的 **QuickVO 美颜 SDK** Android 参考 demo。演示如何在 SDK 之上接入实时相机美颜、
静态图编辑与本地视频美颜，供接入 SDK 的开发者作为示例代码参考。

> QuickVO 美颜 SDK 是通过 JitPack 引入的第三方闭源依赖。运行美颜功能需要你自己的 `AppId` 与美颜证书。
> 未配置有效凭证时应用仍可运行，但只显示原始（未美颜）画面。

## 功能

- **首页**：能力宫格启动器，可深链进入对应相机美颜面板。
- **美颜相机**：Camera2 实时预览 + GL 自渲染 + 完整美颜面板。
- **编辑照片**：通过系统相册选择器选图，应用美颜/美妆/滤镜/贴纸后保存。
- **视频美颜**：选择本地视频，循环预览并音视频同步，使用同一套美颜面板，支持导出。
- 覆盖 SDK 八大能力：美脸、单点美妆、风格妆、滤镜、特效、画质调色、虚拟背景、贴纸。
- **国际化**：英文 / 简体中文界面（`values` / `values-zh-rCN`），首页右上角支持应用内切换语言；手动选择优先，未手动切换时跟随系统语言。
- 可选的应用内更新检查。

## 环境要求

- Android Studio（最新稳定版），JDK 11+
- Android 7.0（API 24）及以上的真机（推荐）
- QuickVO 美颜 SDK 的 `AppId` 与美颜证书

## 快速开始

### 1. 获取 SDK 凭证

从 QuickVO 控制台 / SDK 提供方获取你的 `AppId` 与美颜证书。

### 2. 配置 `local.properties`

在根目录创建 `local.properties`
（该文件已被 git 忽略），填入你的凭证：

```properties
SDK_APP_ID=<你的 AppId>
SDK_BEAUTY_CERT=<你的美颜证书>
```

若缺少 `SDK_APP_ID` 或 `SDK_BEAUTY_CERT`，构建会立即报错（见 [app/build.gradle](app/build.gradle)）。

### 3. 构建运行

```bash
./gradlew assembleDebug
```

或用 Android Studio 打开项目，连接真机后点击 Run。

## SDK 集成速览

本 demo 当前使用的 Maven 坐标（见 [app/build.gradle](app/build.gradle)）：

```gradle
implementation("com.github.quickvo:QuickBase:1.3.1")
implementation("com.github.quickvo:QuickBeauty:1.2.20")
```

集成面刻意做得很小，以下文件建议优先阅读：

- [`BeautyManager`](app/src/main/java/com/lanvize/beauty/beauty/BeautyManager.kt)：轻量 SDK 门面，
  负责引擎创建、证书鉴权、全局美颜开关，并暴露各子能力。初始化时序：
  `QuickCore.instance.create(CoreConfig(appId)) -> getService(BeautyService) -> init(certificate) -> setBeautyEnable(true)`。
- [`BeautyConfig`](app/src/main/java/com/lanvize/beauty/beauty/BeautyConfig.kt)：面板选项到 SDK 枚举的
  数据模型，理解 SDK 能力从这个文件入手最快。
- 相机实时帧：Camera2 `Image` -> `beautyService.imageToI420(...)` -> `beautyService.processI420(...)`
  -> `GLSurfaceView` 自渲染，见 [`render/`](app/src/main/java/com/lanvize/beauty/render) 包。
- 静态图（照片编辑）：`beautyService.processBitmap(bitmap)`。
- 本地视频（视频编辑）：解码 → 逐帧 `processI420` → GL 预览 / 重编码导出
  （`VideoBeautyDecoder`、`VideoAudioPlayer`）。

## 目录结构

```
app/src/main/java/com/lanvize/beauty/
├── beauty/          # SDK 门面 + 配置（BeautyManager、BeautyConfig）
├── render/          # Camera2 / 视频解码 + GL 渲染管线
├── ui/
│   ├── home/        # 首页启动器
│   ├── camera/      # 实时美颜相机
│   ├── editor/      # 照片编辑 + 视频编辑
│   ├── beauty/      # 共用美颜面板
│   └── nav/         # 导航宿主
└── update/          # 可选的应用内更新模块
```

## 技术栈

Kotlin、Jetpack Compose（Material 3）、Navigation Compose、Camera2 + OpenGL ES、MediaCodec、
Coil、OkHttp。

## 说明

- 仓库在 `keystore/` 下附带一个**一次性 demo 签名密钥**，方便开箱即构建。请**不要**用它签名对外正式
  分发的 APK——正式分发请生成你自己的发布密钥。
- `release` 构建为演示方便做了简化（未混淆、使用 demo 签名）。用于正式应用前请自行加固。

## 许可

以 [MIT License](LICENSE) 发布。QuickVO 美颜 SDK 本身为闭源，受其自身许可条款约束。

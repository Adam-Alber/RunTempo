# RunTempo Android（Kotlin + Jetpack Compose / SaltUI + Media3 Sonic）

基于桌面版 `RunTempo` 构建的独立 Android 工程，采用 **100% 原生 Jetpack Compose（Kotlin 2.0 + Material 3 + Coil 2 + Palette）+ Media3/ExoPlayer（Sonic 实时保调变速）+ 前台 `MediaSessionService` + 原生 `AudioTrack` 锁屏节拍器 + 网易云纯 Kotlin 加密客户端**。

在架构与视觉交互上参考了 **[Moriafly/SaltPlayerSource](https://github.com/Moriafly/SaltPlayerSource)** 与 **SaltUI**：
- **SaltUI 现代设计语言**：`RoundedColumn` 圆角分组卡片、`ItemOuterTitle` 标题层级、`FloatingGlassBottomBar` 悬浮玻璃底栏与悬浮迷你播放条，支持深色 / 纯黑 OLED / 浅色 / 跟随系统四套主题与 6 档主题色（含随封面动态取色）。
- **沉浸式动态流光播放页**：根据当前专辑封面主色调实时渲染柔和动态流光背景（可在设置中关闭），展示音质/原始 BPM/目标步频/实时倍率胶囊。
- **网易云 8 档音质选择（播中无缝切换）**：标准 (`STD`) / 较高 (`HQ`) / 极高 (`320K`) / 无损 (`SQ`) / Hi-Res (`HR`) / 高清环绕声 (`FX`) / 沉浸环绕声 (`SKY`) / 超清母带 (`MASTER`)，支持自动降级链、实际码率与本地缓存状态提示。
- **逐字歌词与桌面悬浮歌词**：支持网易云 `yrc` 逐字时间轴、双语翻译、罗马音，以及本地 `.lrc`（UTF-8/GBK 自动识别），点击任意行跳转，并提供可拖拽/锁定的桌面悬浮歌词。
- **SALT FX 声学引擎**：内置 8 组预设 + 自定义 5 段 EQ + `BassBoost` / `Virtualizer` / `LoudnessEnhancer` / `PresetReverb`。
- **曲库 6 大子视图与本地扫描**：歌单 / 歌曲 / 专辑网格 / 艺术家 / 文件夹（含黑名单过滤）/ 收藏与最近播放。
- **队列、睡眠定时与后台防杀**：完整播放队列排序/存为歌单、定时关闭与「播完当前歌曲后停止」、忽略电池优化与 MIUI/HyperOS、ColorOS、OriginOS、HarmonyOS、Flyme 防杀指引。
- **APK ABI 分包构建**：`build.gradle.kts` 已配置 `arm64-v8a` / `armeabi-v7a` / `universal` 分包。

## 目录结构

```text
android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/                               # 主题、网络安全配置、自适应图标
        └── java/com/runtempo/android/
            ├── MainActivity.kt                # Edge-to-edge Compose 入口 + 权限 + 服务绑定
            ├── model/Models.kt                # @Immutable 状态模型与 8 档 NetEaseQuality
            ├── audio/
            │   ├── CadenceEngine.kt           # 1:1 移植桌面端 audio_engine.py + Tap 测速
            │   ├── AudioFxController.kt       # SALT FX 音效预设 / 5 段 EQ / 混响 / 低音增强
            │   ├── NativeMetronomeEngine.kt   # AudioTrack 息屏低延迟零漂移节拍器
            │   ├── FloatingLyricsService.kt   # 可拖拽/锁定桌面悬浮歌词服务
            │   └── RunTempoPlaybackService.kt # Media3 Foreground MediaSessionService (Sonic)
            ├── data/
            │   ├── RunTempoDatabase.kt        # SQLite WAL v2（歌单/收藏/历史/黑名单/bpm_cache）
            │   ├── LocalMediaScanner.kt       # MediaStore 本地音乐扫描与 .lrc 编码识别
            │   └── CacheManager.kt            # 原子落盘、LRU 命中、容量上限自动清理
            ├── netease/
            │   ├── NetEaseCrypto.kt           # 1:1 移植 netease_crypto.py (WEAPI/EAPI)
            │   ├── QrCodeEncoder.kt           # ZXing Bitmap 二维码渲染
            │   └── NetEaseClient.kt           # 扫码登录、歌单、发现推荐、百科 BPM、YRC 歌词、8 档音质
            ├── viewmodel/
            │   └── RunTempoViewModel.kt       # 异步 IO 初始化、并发防竞态、播中无缝切音质
            └── ui/
                ├── RunTempoApp.kt             # 主框架与浮层调度
                ├── theme/SaltTheme.kt         # 四套主题与动态取色
                ├── components/SaltComponents.kt # SaltUI 核心组件库
                ├── screens/                   # Library / Discover / CadenceFx / Settings / Player / Lyrics
                └── sheets/                    # AudioQuality / Queue / Timer / QrLogin / TrackEdit
```

## 构建与测试

1. 安装 **Android Studio**（或本地 JDK 17 + Android SDK 35）。
2. 在 Android Studio 中打开目录：`android/`（或直接在仓库根目录运行 Gradle）。
3. 运行 JVM 单元测试并构建 Debug APK：
   ```powershell
   .\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
   ```
4. 生成的 APK 位于 `app/build/outputs/apk/debug/`（含 `arm64-v8a`、`armeabi-v7a` 与 `universal` 通用包）。

## 注意事项

- 网易云音乐接口严格遵循用户自身账号权限与公开接口，不绕过任何付费/VIP 限制。

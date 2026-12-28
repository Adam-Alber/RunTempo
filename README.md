# RunTempo（独立双端项目：Windows 桌面端 + Android 移动端）

**RunTempo** 是一款面向跑步场景的**实时保调变速音乐播放器**，支持根据目标步频（120–220 BPM）实时匹配歌曲节拍并保持人声原调，同时集成网易云音乐扫码登录、全量云端歌单、首页发现推荐、官方「音乐百科」BPM 自动读取、节拍器与本地缓存管理。

---

## 目录结构

```text
E:\RunTempo\
├── main.py              # Windows 桌面端入口（PySide6 + QWebEngineView + QWebChannel）
├── web_bridge.py        # 桌面端前后端桥接
├── audio_engine.py      # BPM 自动检测与智能半/倍拍倍率算法
├── data_manager.py      # SQLite 歌单/预设/设置/bpm_cache 管理
├── workers.py           # 后台分析与并发百科 BPM 拉取队列
├── music_sources/       # 网易云 WEAPI/EAPI 加密协议与本地流媒体代理
├── web_ui/              # 桌面端 Rhine 3D 透明平面 × Division 风格界面 + Web Audio 节拍器
├── tests/               # 桌面端单元测试（17 项）
├── android/             # Android 移动端独立工程（Kotlin + Media3/Sonic + Salt Player 风格 UI）
└── data/                # 运行时 SQLite 数据库与音频缓存（已在 .gitignore 中排除）
```

---

## 快速启动

### 1. Windows 桌面端

```powershell
cd E:\RunTempo
.\.venv\Scripts\python.exe main.py
```

运行全部单元测试：

```powershell
cd E:\RunTempo
.\.venv\Scripts\python.exe -m unittest discover -s tests -v
```

### 2. Android 移动端

已配置纯 ASCII 路径与轻量工具链（`E:\Android\Sdk`、`E:\Android\jdk-17.0.21.1+2`、`E:\Android\GradleHome`）：

```powershell
cd E:\RunTempo\android
.\gradlew.bat assembleDebug --no-daemon
```

安装到已连接的真机或模拟器：

```powershell
E:\Android\Sdk\platform-tools\adb.exe install -r -g app\build\outputs\apk\debug\app-universal-debug.apk
```

（真机 `arm64-v8a` 设备也可安装精简包 `app\build\outputs\apk\debug\app-arm64-v8a-debug.apk`。）

更多 Android 架构与 Salt Player 参考说明见 [android/README.md](android/README.md)。

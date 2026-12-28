# RunTempo QWebChannel 前端接入规范（供 Claude Opus 重塑 Rhine 3D 透明平面 UI 使用）

后端（网易云扫码登录、全量云端歌单加载、**网易云官方音乐百科 BPM 自动读取 + 本地 `bpm_cache` 缓存**、VIP 会员流解析、Qt 6.12 原生保调实时变速播放、本地曲库 CRUD）已全部完成并通过测试。
前端只需要用 `PySide6.QtWebEngineWidgets.QWebEngineView` + `QWebChannel` 加载本地 `web_ui/index.html`（使用 Three.js / CSS3D `perspective()` + `backdrop-filter: blur()` 还原 **Rhine-Music-Database** 的 3D 专辑唱片墙与透明玻璃面板），即可直接调用完整后端能力。

> **注意**：已移除多余的 MSR / Bilibili / 插件页以及手动 `TAP` 敲击测速，产品聚焦于 **网易云音乐账号 + 本地音乐**，每一首网易云歌曲会自动从网易云官方“音乐百科”读取 BPM（比如 `Adore -> 64`、`起风了 -> 75`、`Telescope -> 63`）并按目标跑步步频实时保调变速。

---

## 1. Rhine 官方 UI 风格参考

视觉设计参考 Rhine-Music-Database 的 4 个核心界面方向：
- **唱片脊档案墙**：3D 唱片脊档案墙 + 透明玻璃底栏 + 轨道信息
- **唱片脊选择界面**：3D 唱片脊选择视图 + 刻度线导航
- **专辑详情面板**：3D 可拖拽 CD 盒 + 透明详情面板
- **曲目目录页**：歌单曲目列表视图

---

## 2. QWebEngineView + QWebChannel 挂载方式

```python
from PySide6.QtCore import QUrl
from PySide6.QtWebChannel import QWebChannel
from PySide6.QtWebEngineWidgets import QWebEngineView
from web_bridge import BackendBridge

view = QWebEngineView(window)
channel = QWebChannel(view.page())
bridge = BackendBridge(dm, pm, proxy, parent_widget=window, parent=window)
channel.registerObject("backend", bridge)
view.page().setWebChannel(channel)
view.load(QUrl.fromLocalFile(str(Path(__file__).parent / "web_ui" / "index.html")))
```

HTML 中引入 Qt 内置脚本：
```html
<script src="qrc:///qtwebchannel/qwebchannel.js"></script>
<script>
  new QWebChannel(qt.webChannelTransport, (channel) => {
    window.backend = channel.objects.backend;
    window.backend.getInitialState((raw) => {
      const init = JSON.parse(raw);
      // init.state, init.playlists, init.tracks, init.account
    });
    window.backend.stateChanged.connect((raw) => { /* 更新进度/实时倍率/步频 */ });
    window.backend.playlistsChanged.connect((raw) => { /* 更新本地+网易云歌单 */ });
    window.backend.tracksChanged.connect((raw) => { /* 更新曲目列表与自动补全的官方BPM */ });
    window.backend.accountChanged.connect((raw) => { /* 更新账号头像/VIP */ });
    window.backend.qrStatusChanged.connect((raw) => { /* 更新登录二维码与状态 */ });
    window.backend.searchResultsChanged.connect((raw) => { /* 更新网易云搜歌结果 */ });
    window.backend.toastEmitted.connect((level, msg) => { /* 提示气泡 */ });
  });
</script>
```

---

## 3. `window.backend` Slots（JS → Python）

| 方法签名 | 说明 |
|---|---|
| `getInitialState() -> str` | 返回 `{ state, playlists, tracks, account }` 初始 JSON 快照，并后台刷新网易云登录态与歌单 |
| `startNetEaseQrLogin()` | 生成网易云登录二维码，通过 `qrStatusChanged` 推送 base64 PNG 并每 1.5s 自动轮询 |
| `cancelNetEaseQrLogin()` | 关闭弹窗时停止二维码轮询 |
| `logoutNetEase()` | 退出网易云登录并清除保存的 Cookie |
| `refreshNetEasePlaylists()` | 刷新已登录网易云账号信息与全部歌单 |
| `loadNetEasePlaylist(playlistId)` | 加载指定网易云歌单的**全部曲目**，自动命中 `bpm_cache` 并后台并发拉取官方音乐百科 BPM（通过 `tracksChanged` 增量推送） |
| `saveNetEasePlaylistToLocal(playlistId, name)` | 将指定网易云歌单保存到本地 SQLite 并自动补全 BPM |
| `selectLocalPlaylist(playlistId)` | 切换当前查看的本地歌单 |
| `createPlaylist(name)` / `renamePlaylist(id, name)` / `deletePlaylist(id)` | 本地歌单增删改 |
| `importLocalFiles()` / `importLocalFolder()` | 调起原生文件/文件夹选择框导入本地音频 |
| `updateTrackBpm(songId, bpm)` / `scaleTrackBpm(songId, factor)` | 修改歌曲 BPM（`40–250`）或快捷 `×2` / `÷2` |
| `editTrack(songId, title, artist, bpm)` / `deleteTracks(idsJson)` | 编辑曲目信息或批量删除 |
| `playTrack(trackJson)` | 立即播放本地或网易云曲目（若网易云曲目 BPM 尚未返回会插队优先拉取官方百科 BPM） |
| `togglePlay()` / `seek(ms)` / `playNext()` / `playPrev()` | 播放控制与拖拽进度 |
| `setVolume(vol)` / `cyclePlayMode()` | 音量 `0–100`，切换 `list_loop` / `single_loop` / `sequential` |
| `setTargetBpm(bpm)` / `addPreset(bpm)` / `deletePreset(bpm)` | 设置目标跑步步频（`120–220`）与预设 |
| `setSyncLock(bool)` / `setPitchComp(bool)` / `setSmartOctave(bool)` | 控制步频锁定、保调补偿、智能半/倍拍 |
| `setMaxStretch(pct)` / `setClampOverLimit(bool)` | 设置最大变速幅度（`10–40`）与超限钳制 |
| `nudgeSpeed(deltaPct)` / `resetSpeedNudge()` | 实时微调（`±5%` / 重置） |
| `searchNetEase(keyword)` / `loadNetEaseHot()` | 搜索网易云曲目或拉取网易云热歌榜 |
| `addOnlineTrackToPlaylist(trackJson)` | 将网易云曲目加入本地歌单并自动读取官方百科 BPM |
| `loadNetEaseDiscover(category)` | 拉取网易云首页推荐歌单（登录态含每日推荐）与推荐单曲，结果通过 `discoverChanged` 推送 |
| `getCacheInfo() -> str` | 获取本地音频缓存目录、占用大小、文件列表与 BPM 缓存统计，同时推送 `cacheInfoChanged` |
| `chooseCacheDir()` / `setCacheDirPath(path)` / `resetCacheDir()` / `openCacheDir()` | 更改（含自动迁移）、手动设定、恢复默认或在资源管理器打开缓存目录 |
| `setCachePolicy(maxMb, autoClean)` | 配置音频缓存容量上限（`0` 为不限，或 `50–4096 MB`）及超限自动清理开关 |
| `deleteCacheFiles(namesJson)` / `keepOnlyCacheFiles(namesJson)` | 批量删除指定缓存文件，或仅保留选中文件并清理其余音频缓存 |
| `clearAllAudioCache()` / `clearBpmCache()` | 一键清空全部音频缓存或清空 SQLite `bpm_cache` 表 |

---

## 4. Signals 数据结构（Python → JS）

- **`stateChanged(json)`**：
  `{ playing, position_ms, duration_ms, current_track, target_bpm, live_rate, over_limit, sync_lock, pitch_comp, smart_octave, max_stretch, clamp_over_limit, manual_offset_pct, play_mode, volume, presets }`
- **`playlistsChanged(json)`**：
  `{ local: [{id, name, song_count}], netease: [{id, name, track_count, cover_url, creator, is_mine}], active: {type, id, name} }`
- **`tracksChanged(json)`**：
  `{ playlist_type, playlist_id, playlist_name, tracks: [{ id?, path, title, artist, album, duration, bpm, status, source_id, remote_id, cover_url, stretch_mult, stretch_rate, stretch_pct, over_limit, sync_status }] }`
- **`accountChanged(json)`**：
  `{ logged_in, uid?, nickname?, avatar_url?, vip_type? }`
- **`qrStatusChanged(json)`**：
  `{ status: "waiting"|"confirming"|"expired"|"success", message, qr_png_base64, nickname, avatar_url }`
- **`discoverChanged(json)`**：
  `{ is_personalized, logged_in, category, playlists: [{id, name, cover_url, play_count, track_count, copywriter, creator, tag}], songs: [...] }`
- **`cacheInfoChanged(json)`**：
  `{ cache_dir, default_cache_dir, is_default, total_bytes, file_count, max_mb, auto_clean, bpm_cache_count, db_size_bytes, db_path, files: [{name, size_bytes, modified_ts, modified_at, ext}] }`

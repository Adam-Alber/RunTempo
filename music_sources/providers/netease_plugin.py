"""网易云音乐官方加密协议插件：二维码扫码登录、全量用户歌单、全量曲目加载与会员音质流播放。"""

from __future__ import annotations

import json
import re
import threading
from typing import Any

import requests
from requests.adapters import HTTPAdapter

from music_sources.base import (
    MusicSourcePlugin,
    PlaybackInfo,
    PluginManifest,
    TrackItem,
)
from music_sources.providers.netease_crypto import (
    eapi_encrypt,
    format_cookie_dict,
    parse_cookie_string,
    weapi_encrypt,
)

_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
)
_PLAYLIST_ID_RE = re.compile(r"(?:[?&]id=|playlist/)(\d+)")
_BPM_NUM_RE = re.compile(r"(\d+(?:\.\d+)?)")


def extract_wiki_bpm(payload: Any) -> float | None:
    """从网易云音乐百科接口返回的 JSON 中递归提取官方 BPM 数值。"""
    if isinstance(payload, dict):
        ct = str(payload.get("creativeType") or "").strip().lower()
        ui = payload.get("uiElement") or {}
        mt = str(((ui.get("mainTitle") or {}).get("title")) or "").strip().upper()
        if ct == "bpm" or mt == "BPM":
            candidates: list[str] = []
            for tl in ui.get("textLinks") or []:
                if isinstance(tl, dict) and tl.get("text") is not None:
                    candidates.append(str(tl["text"]))
            for key in ("subTitles", "descriptions"):
                for item in ui.get(key) or []:
                    if isinstance(item, dict) and item.get("title"):
                        candidates.append(str(item["title"]))
                    elif isinstance(item, str):
                        candidates.append(item)
            for text in candidates:
                m = _BPM_NUM_RE.search(text)
                if m:
                    val = round(float(m.group(1)), 1)
                    if 30.0 <= val <= 260.0:
                        return val
        for v in payload.values():
            found = extract_wiki_bpm(v)
            if found is not None:
                return found
    elif isinstance(payload, list):
        for item in payload:
            found = extract_wiki_bpm(item)
            if found is not None:
                return found
    return None

_QUALITY_LABELS = {
    "standard": "标准音质",
    "higher": "较高音质",
    "exhigh": "极高音质",
    "lossless": "无损音质",
    "hires": "Hi-Res",
    "jyeffect": "高清环绕",
    "sky": "沉浸环绕",
    "jymaster": "超清母带",
}


def extract_playlist_id(url_or_id: str) -> str:
    """从网易云歌单链接或纯数字 ID 中提取歌单 ID。"""
    raw = (url_or_id or "").strip()
    if raw.isdigit():
        return raw
    m = _PLAYLIST_ID_RE.search(raw)
    if m:
        return m.group(1)
    raise ValueError("未能识别网易云歌单 ID，请输入纯数字 ID 或完整歌单链接")


class NetEasePlugin(MusicSourcePlugin):
    """网易云音乐认证音源插件（扫码登录 + 全量歌单 + 会员权限音质）。"""

    manifest = PluginManifest(
        id="netease",
        name="网易云音乐",
        version="2.0.0",
        description="支持扫码登录网易云账号，读取全部个人歌单与会员曲库，全量加载歌单曲目并实时保调变速播放。",
        author="Rhine / RunTempo",
        kind="builtin",
        capabilities=[
            "QR_LOGIN",
            "ACCOUNT",
            "USER_PLAYLISTS",
            "SEARCH",
            "STREAM",
            "PLAYLIST_IMPORT",
            "AUTO_BPM",
        ],
        auth_fields=[
            {
                "key": "cookie",
                "label": "Cookie（推荐使用扫码登录自动获取，也可手动粘贴 MUSIC_U=...）",
                "hint": "扫码登录后会自动保存会话 Cookie；仅用于校验您本人账号的会员与歌单权限",
            }
        ],
    )

    def __init__(self) -> None:
        self._credentials: dict[str, str] = {}
        self._lock = threading.Lock()
        self._cookies: dict[str, str] = {
            "os": "pc",
            "appver": "3.0.18.203152",
        }
        self._cookie_version = 0
        self._tls = threading.local()

    @staticmethod
    def _new_session(cookies: dict[str, str]) -> requests.Session:
        sess = requests.Session()
        adapter = HTTPAdapter(pool_connections=8, pool_maxsize=16)
        sess.mount("https://", adapter)
        sess.mount("http://", adapter)
        sess.headers.update(
            {
                "User-Agent": _UA,
                "Referer": "https://music.163.com",
                "Origin": "https://music.163.com",
            }
        )
        for k, v in cookies.items():
            sess.cookies.set(k, v, domain=".music.163.com")
        return sess

    def _get_thread_session(self) -> requests.Session:
        with self._lock:
            ver = self._cookie_version
            cookies_snap = dict(self._cookies)
        sess = getattr(self._tls, "session", None)
        sess_ver = getattr(self._tls, "version", -1)
        if sess is None or sess_ver != ver:
            sess = self._new_session(cookies_snap)
            self._tls.session = sess
            self._tls.version = ver
        return sess

    def configure(self, credentials: dict[str, str]) -> None:
        with self._lock:
            self._credentials = dict(credentials or {})
            new_cookies: dict[str, str] = {
                "os": "pc",
                "appver": "3.0.18.203152",
            }
            cookie_str = (self._credentials.get("cookie") or "").strip()
            if cookie_str:
                for k, v in parse_cookie_string(cookie_str).items():
                    new_cookies[k] = v
            self._cookies = new_cookies
            self._cookie_version += 1

    def _cookie_dict(self) -> dict[str, str]:
        with self._lock:
            return dict(self._cookies)

    def _csrf(self) -> str:
        return self._cookie_dict().get("__csrf", "")

    def _headers_for_stream(self) -> dict[str, str]:
        hdrs = {
            "User-Agent": _UA,
            "Referer": "https://music.163.com",
        }
        cookie_str = format_cookie_dict(self._cookie_dict())
        if cookie_str:
            hdrs["Cookie"] = cookie_str
        return hdrs

    def _post_weapi(self, path: str, data: dict[str, Any]) -> tuple[dict[str, Any], requests.Response]:
        body = dict(data)
        csrf = self._csrf()
        if csrf:
            body.setdefault("csrf_token", csrf)
        enc = weapi_encrypt(body)
        url = f"https://music.163.com/weapi/{path.lstrip('/')}"
        if csrf:
            url = f"{url}?csrf_token={csrf}"
        sess = self._get_thread_session()
        resp = sess.post(url, data=enc, timeout=15)
        resp.raise_for_status()
        return resp.json(), resp

    def _post_eapi(self, api_path: str, data: dict[str, Any]) -> dict[str, Any]:
        cookies = self._cookie_dict()
        header_obj = {
            "os": "pc",
            "appver": "3.0.18.203152",
            "channel": "netease",
            "MUSIC_U": cookies.get("MUSIC_U", ""),
            "__csrf": cookies.get("__csrf", ""),
        }
        body = dict(data)
        body["header"] = json.dumps(header_obj, separators=(",", ":"))
        enc = eapi_encrypt(api_path, body)
        endpoint = api_path.removeprefix("/api/").lstrip("/")
        url = f"https://interface3.music.163.com/eapi/{endpoint}"
        sess = self._get_thread_session()
        resp = sess.post(
            url,
            data=enc,
            headers={"User-Agent": _UA, "Referer": "https://music.163.com"},
            timeout=15,
        )
        resp.raise_for_status()
        return resp.json()

    # ------------------------------------------------------------------
    # 扫码登录与账号管理
    # ------------------------------------------------------------------
    def qr_login_begin(self) -> dict[str, str]:
        """申请网易云扫码登录 unikey 与二维码 URL。"""
        payload, _ = self._post_weapi("login/qrcode/unikey", {"type": 1})
        unikey = str(payload.get("unikey") or "")
        if not unikey:
            raise RuntimeError("未能获取网易云登录二维码 Key")
        return {
            "unikey": unikey,
            "qr_url": f"https://music.163.com/login?codekey={unikey}",
        }

    def qr_login_poll(self, unikey: str) -> dict[str, Any]:
        """轮询二维码扫码状态（800过期 / 801等待 / 802待确认 / 803登录成功）。"""
        payload, resp = self._post_weapi(
            "login/qrcode/client/login", {"key": unikey, "type": 1}
        )
        code = int(payload.get("code") or 0)
        nickname = str(payload.get("nickname") or "")
        avatar_url = str(payload.get("avatarUrl") or "")

        if code == 800:
            return {
                "code": 800,
                "status": "expired",
                "message": "二维码已过期，请点击刷新",
                "nickname": "",
                "avatar_url": "",
                "cookie": "",
            }
        if code == 801:
            return {
                "code": 801,
                "status": "waiting",
                "message": "请使用网易云音乐 App 扫码登录",
                "nickname": "",
                "avatar_url": "",
                "cookie": "",
            }
        if code == 802:
            return {
                "code": 802,
                "status": "confirming",
                "message": f"已扫码（{nickname or '待确认'}），请在手机上确认登录",
                "nickname": nickname,
                "avatar_url": avatar_url,
                "cookie": "",
            }
        if code == 803:
            merged = self._cookie_dict()
            merged.update({k: v for k, v in resp.cookies.get_dict().items() if v})
            if not merged and payload.get("cookie"):
                merged.update(parse_cookie_string(str(payload["cookie"])))
            cookie_str = format_cookie_dict(merged)
            self.configure({"cookie": cookie_str})

            account = self.get_account_info()
            return {
                "code": 803,
                "status": "success",
                "message": "登录成功",
                "nickname": account.get("nickname") or nickname,
                "avatar_url": account.get("avatar_url") or avatar_url,
                "uid": account.get("uid"),
                "vip_type": account.get("vip_type", 0),
                "cookie": cookie_str,
            }

        return {
            "code": code,
            "status": "waiting",
            "message": str(payload.get("message") or f"状态码 {code}"),
            "nickname": nickname,
            "avatar_url": avatar_url,
            "cookie": "",
        }

    def get_account_info(self) -> dict[str, Any]:
        """获取当前已登录网易云账号详情及 VIP 类型。"""
        if not self._cookie_dict().get("MUSIC_U"):
            return {"logged_in": False}
        try:
            payload, _ = self._post_weapi("w/nuser/account/get", {})
        except Exception:
            return {"logged_in": False}

        profile = payload.get("profile")
        account = payload.get("account") or {}
        if not profile:
            return {"logged_in": False}
        return {
            "logged_in": True,
            "uid": int(profile.get("userId") or account.get("id") or 0),
            "nickname": str(profile.get("nickname") or "网易云用户"),
            "avatar_url": str(profile.get("avatarUrl") or ""),
            "vip_type": int(account.get("vipType") or profile.get("vipType") or 0),
        }

    def logout(self) -> None:
        self.configure({})

    # ------------------------------------------------------------------
    # 全量用户歌单与全量曲目拉取
    # ------------------------------------------------------------------
    def list_user_playlists(
        self, uid: int | None = None, limit: int = 100
    ) -> list[dict[str, Any]]:
        """获取登录用户的全部创建及收藏歌单。"""
        if uid is None:
            info = self.get_account_info()
            if not info.get("logged_in") or not info.get("uid"):
                raise RuntimeError("请先扫码登录网易云音乐账号")
            uid = int(info["uid"])

        payload, _ = self._post_weapi(
            "user/playlist",
            {
                "uid": int(uid),
                "limit": limit,
                "offset": 0,
                "includeVideo": True,
            },
        )
        if payload.get("code") not in (200, None):
            raise RuntimeError(f"获取用户歌单失败（code={payload.get('code')}）")

        playlists: list[dict[str, Any]] = []
        for p in payload.get("playlist") or []:
            creator = p.get("creator") or {}
            playlists.append(
                {
                    "id": str(p.get("id") or ""),
                    "name": str(p.get("name") or "未命名歌单"),
                    "track_count": int(p.get("trackCount") or 0),
                    "cover_url": str(p.get("coverImgUrl") or ""),
                    "creator": str(creator.get("nickname") or ""),
                    "is_mine": int(creator.get("userId") or 0) == int(uid),
                    "description": str(p.get("description") or ""),
                }
            )
        return playlists

    @staticmethod
    def _song_obj_to_track(s: dict[str, Any]) -> TrackItem | None:
        sid = str(s.get("id") or "")
        if not sid:
            return None
        artists = s.get("ar") or s.get("artists") or []
        artist_name = (
            " / ".join(str(a.get("name") or "") for a in artists if a.get("name"))
            or "未知艺术家"
        )
        alb = s.get("al") or s.get("album") or {}
        dur_ms = s.get("dt") or s.get("duration") or 0
        cover = str(alb.get("picUrl") or (alb.get("artist") or {}).get("img1v1Url") or "")
        return TrackItem(
            source_id="netease",
            remote_id=sid,
            title=str(s.get("name") or "未命名曲目"),
            artist=artist_name,
            album=str(alb.get("name") or ""),
            duration=round(float(dur_ms) / 1000.0, 2),
            cover_url=cover,
        )

    def import_playlist(self, url_or_id: str) -> tuple[str, list[TrackItem]]:
        """完整加载歌单内所有曲目（突破匿名接口 10 首限制，按 400 首分批拉全）。"""
        pid = extract_playlist_id(url_or_id)
        payload, _ = self._post_weapi(
            "v6/playlist/detail", {"id": int(pid), "n": 100000, "s": 8}
        )
        if payload.get("code") not in (200, None):
            raise RuntimeError(f"网易云歌单接口返回异常（code={payload.get('code')}）")

        pl = payload.get("playlist") or {}
        pl_name = str(pl.get("name") or f"网易云歌单 {pid}")

        track_ids = [
            int(t["id"])
            for t in (pl.get("trackIds") or [])
            if t and t.get("id") is not None
        ]
        if not track_ids:
            items: list[TrackItem] = []
            for s in pl.get("tracks") or []:
                t = self._song_obj_to_track(s)
                if t is not None:
                    items.append(t)
            return pl_name, items

        songs_by_id: dict[int, dict[str, Any]] = {}
        batch_size = 400
        for start in range(0, len(track_ids), batch_size):
            batch = track_ids[start : start + batch_size]
            c_param = json.dumps([{"id": tid} for tid in batch], separators=(",", ":"))
            detail_payload, _ = self._post_weapi("v3/song/detail", {"c": c_param})
            for s in detail_payload.get("songs") or []:
                if s.get("id") is not None:
                    songs_by_id[int(s["id"])] = s

        tracks: list[TrackItem] = []
        for tid in track_ids:
            raw = songs_by_id.get(tid)
            if raw is None:
                continue
            item = self._song_obj_to_track(raw)
            if item is not None:
                tracks.append(item)
        return pl_name, tracks

    def search(self, keyword: str, limit: int = 30) -> list[TrackItem]:
        kw = (keyword or "").strip()
        if not kw:
            return self.get_featured(limit)

        songs: list[dict[str, Any]] = []
        for path in ("cloudsearch/get/web", "search/get"):
            try:
                payload, _ = self._post_weapi(
                    path,
                    {"s": kw, "type": 1, "limit": limit, "offset": 0, "total": True},
                )
                if payload.get("code") == 200:
                    songs = (payload.get("result") or {}).get("songs") or []
                    if songs:
                        break
            except Exception:
                continue

        if not songs:
            return []

        # 若返回条目缺少高清封面（search/get 常见情况），批量补全详情
        need_detail = any(
            not ((s.get("al") or s.get("album") or {}).get("picUrl"))
            for s in songs
        )
        if need_detail:
            ids = [int(s["id"]) for s in songs if s.get("id") is not None]
            try:
                c_param = json.dumps(
                    [{"id": tid} for tid in ids], separators=(",", ":")
                )
                detail_payload, _ = self._post_weapi("v3/song/detail", {"c": c_param})
                by_id = {
                    int(d["id"]): d
                    for d in (detail_payload.get("songs") or [])
                    if d.get("id") is not None
                }
                if by_id:
                    songs = [by_id.get(int(s["id"]), s) for s in songs if s.get("id") is not None]
            except Exception:
                pass

        items: list[TrackItem] = []
        for s in songs:
            t = self._song_obj_to_track(s)
            if t is not None:
                items.append(t)
        return items

    def get_featured(self, limit: int = 30) -> list[TrackItem]:
        _, tracks = self.import_playlist("3778678")
        return tracks[:limit]

    def get_home_recommendations(
        self,
        playlist_limit: int = 18,
        song_limit: int = 20,
        category: str = "全部",
    ) -> dict[str, Any]:
        """获取网易云首页推荐歌单与推荐曲目（已登录时自动优先拉取个人每日推荐）。"""
        cat = (category or "全部").strip() or "全部"
        has_login = bool(self._cookie_dict().get("MUSIC_U"))
        is_personalized = False

        playlists: list[dict[str, Any]] = []
        seen_pl_ids: set[str] = set()

        def _append_playlist(item: dict[str, Any], tag: str) -> None:
            pid = item.get("id")
            if pid is None:
                return
            sid = str(pid)
            if sid in seen_pl_ids:
                return
            seen_pl_ids.add(sid)
            creator = item.get("creator") or {}
            cover = str(item.get("picUrl") or item.get("coverImgUrl") or "")
            play_cnt = item.get("playCount")
            if play_cnt is None:
                play_cnt = item.get("playcount") or 0
            playlists.append(
                {
                    "id": sid,
                    "name": str(item.get("name") or f"推荐歌单 {sid}"),
                    "cover_url": cover,
                    "play_count": int(float(play_cnt or 0)),
                    "track_count": int(item.get("trackCount") or 0),
                    "copywriter": str(item.get("copywriter") or "").strip(),
                    "creator": str(creator.get("nickname") or "").strip(),
                    "tag": tag,
                }
            )

        if cat == "全部":
            if has_login:
                try:
                    res, _ = self._post_weapi("v1/discovery/recommend/resource", {})
                    if res.get("code") == 200 and isinstance(res.get("recommend"), list):
                        if res["recommend"]:
                            is_personalized = True
                        for pl in res["recommend"]:
                            _append_playlist(pl, "每日推荐")
                except Exception:
                    pass

            try:
                res, _ = self._post_weapi(
                    "personalized/playlist",
                    {"limit": playlist_limit, "total": True, "n": 1000},
                )
                if res.get("code") == 200 and isinstance(res.get("result"), list):
                    for pl in res["result"]:
                        _append_playlist(pl, "首页推荐")
            except Exception:
                pass

            if len(playlists) < playlist_limit:
                try:
                    res, _ = self._post_weapi(
                        "playlist/highquality/list",
                        {"cat": "全部", "limit": playlist_limit, "lasttime": 0, "total": True},
                    )
                    if res.get("code") == 200 and isinstance(res.get("playlists"), list):
                        for pl in res["playlists"]:
                            _append_playlist(pl, "精品精选")
                except Exception:
                    pass
        else:
            try:
                res, _ = self._post_weapi(
                    "playlist/highquality/list",
                    {"cat": cat, "limit": playlist_limit, "lasttime": 0, "total": True},
                )
                if res.get("code") == 200 and isinstance(res.get("playlists"), list):
                    for pl in res["playlists"]:
                        _append_playlist(pl, cat)
            except Exception:
                pass
            if len(playlists) < playlist_limit:
                try:
                    res, _ = self._post_weapi(
                        "playlist/list",
                        {"cat": cat, "order": "hot", "limit": playlist_limit, "offset": 0, "total": True},
                    )
                    if res.get("code") == 200 and isinstance(res.get("playlists"), list):
                        for pl in res["playlists"]:
                            _append_playlist(pl, cat)
                except Exception:
                    pass

        songs: list[dict[str, Any]] = []
        seen_song_ids: set[str] = set()

        if has_login:
            try:
                res, _ = self._post_weapi("v3/discovery/recommend/songs", {})
                daily = (res.get("data") or {}).get("dailySongs") or []
                if res.get("code") == 200 and daily:
                    is_personalized = True
                    for s in daily[:song_limit]:
                        t = self._song_obj_to_track(s)
                        if t is not None and t.remote_id not in seen_song_ids:
                            seen_song_ids.add(t.remote_id)
                            d = t.to_song_dict()
                            d["recommend_reason"] = str(s.get("reason") or "每日推荐")
                            songs.append(d)
            except Exception:
                pass

        if not songs:
            try:
                res, _ = self._post_weapi(
                    "personalized/newsong",
                    {"type": "recommend", "limit": song_limit},
                )
                if res.get("code") == 200 and isinstance(res.get("result"), list):
                    for item in res["result"][:song_limit]:
                        s_obj = item.get("song") or {}
                        t = self._song_obj_to_track(s_obj)
                        if t is not None and t.remote_id not in seen_song_ids:
                            seen_song_ids.add(t.remote_id)
                            d = t.to_song_dict()
                            if not d.get("cover_url") and item.get("picUrl"):
                                d["cover_url"] = str(item["picUrl"])
                            d["recommend_reason"] = str(item.get("copywriter") or "推荐新歌")
                            songs.append(d)
            except Exception:
                pass

        if not songs:
            try:
                for t in self.get_featured(limit=song_limit):
                    if t.remote_id not in seen_song_ids:
                        seen_song_ids.add(t.remote_id)
                        d = t.to_song_dict()
                        d["recommend_reason"] = "热歌精选"
                        songs.append(d)
            except Exception:
                pass

        return {
            "is_personalized": is_personalized,
            "logged_in": has_login,
            "category": cat,
            "playlists": playlists[:playlist_limit],
            "songs": songs[:song_limit],
        }

    def get_song_bpm(self, remote_id: str) -> float | None:
        """从网易云音乐百科接口获取歌曲官方 BPM。"""
        try:
            payload = self._post_eapi(
                "/api/song/play/about/block/page",
                {"songId": int(remote_id)},
            )
            if payload.get("code") not in (200, None):
                return None
            return extract_wiki_bpm(payload)
        except Exception:
            return None

    # ------------------------------------------------------------------
    # 认证音频流解析（使用账号自身会员权限）
    # ------------------------------------------------------------------
    def resolve_playback(
        self, remote_id: str, level: str = "exhigh"
    ) -> PlaybackInfo:
        song_id = int(remote_id)
        item: dict[str, Any] | None = None
        last_err: Exception | None = None

        for try_level in (level, "standard") if level != "standard" else (level,):
            try:
                payload = self._post_eapi(
                    "/api/song/enhance/player/url/v1",
                    {
                        "ids": json.dumps([song_id]),
                        "level": try_level,
                        "encodeType": "mp3",
                    },
                )
                data_list = payload.get("data") or []
                if data_list and data_list[0].get("url"):
                    item = data_list[0]
                    break
            except Exception as exc:
                last_err = exc

        if item is not None and item.get("url"):
            stream_url = str(item["url"])
            ext = str(item.get("type") or "mp3").lower()
            if ext not in ("mp3", "flac", "m4a", "wav", "ogg"):
                ext = "mp3"
            lvl_key = str(item.get("level") or level).lower()
            quality = _QUALITY_LABELS.get(lvl_key, lvl_key.upper())
            is_trial = item.get("freeTrialInfo") is not None
            return PlaybackInfo(
                url=stream_url,
                headers=self._headers_for_stream(),
                ext=ext,
                supports_auto_bpm=(ext != "m4a"),
                quality="30秒试听" if is_trial else quality,
                is_trial=is_trial,
            )

        # 未登录或 EAPI 网络受限时尝试公开外链校验（不绕过 VIP）
        outer_url = f"https://music.163.com/song/media/outer/url?id={song_id}.mp3"
        hdrs = self._headers_for_stream()
        try:
            resp = requests.head(
                outer_url, headers=hdrs, allow_redirects=True, timeout=10
            )
            if resp.status_code == 405:
                resp.close()
                resp = requests.get(
                    outer_url, headers=hdrs, stream=True, allow_redirects=True, timeout=10
                )
            try:
                ctype = (resp.headers.get("Content-Type") or "").lower()
                final_url = str(resp.url or outer_url)
                if (
                    resp.status_code < 400
                    and ctype.startswith("audio/")
                    and not final_url.rstrip("/").endswith("/404")
                ):
                    return PlaybackInfo(
                        url=outer_url,
                        headers=hdrs,
                        ext="mp3",
                        supports_auto_bpm=True,
                        quality="标准音质",
                        is_trial=False,
                    )
            finally:
                resp.close()
        except Exception:
            pass

        if last_err is not None and not self._cookie_dict().get("MUSIC_U"):
            raise RuntimeError("请先扫码登录网易云账号后再试，或该曲目暂无可用音源") from last_err
        raise RuntimeError(
            "未获取到可播放音频流（请先扫码登录网易云账号，或该曲目暂无版权/需单独数字专辑购买）"
        )

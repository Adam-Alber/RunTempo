"""网易云音乐 WEAPI / EAPI 协议加密与 Cookie 解析工具（纯 Python 实现）。"""

from __future__ import annotations

import base64
import hashlib
import json
import secrets
import string

from Crypto.Cipher import AES
from Crypto.Util.Padding import pad

PRESET_KEY = b"0CoJUm6Qyw8W8jud"
IV = b"0102030405060708"
RSA_MODULUS = (
    "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725"
    "152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312"
    "ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424"
    "d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
)
RSA_EXPONENT = 0x10001
EAPI_KEY = b"e82ckenh8dichen8"

_KEY_ALPHABET = string.ascii_letters + string.digits


def _aes_cbc_encrypt(plaintext: bytes, key: bytes) -> bytes:
    cipher = AES.new(key, AES.MODE_CBC, IV)
    return base64.b64encode(cipher.encrypt(pad(plaintext, 16)))


def weapi_encrypt(payload: dict) -> dict[str, str]:
    """使用网易云 WEAPI 协议加密请求载荷，返回 params 与 encSecKey。"""
    text = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    secret_key = "".join(secrets.choice(_KEY_ALPHABET) for _ in range(16))

    first = _aes_cbc_encrypt(text, PRESET_KEY)
    params = _aes_cbc_encrypt(first, secret_key.encode("ascii"))

    rev = secret_key[::-1].encode("ascii")
    enc_int = pow(int.from_bytes(rev, "big"), RSA_EXPONENT, int(RSA_MODULUS, 16))
    enc_sec_key = f"{enc_int:0256x}"

    return {
        "params": params.decode("ascii"),
        "encSecKey": enc_sec_key,
    }


def eapi_encrypt(api_path: str, payload: dict) -> dict[str, str]:
    """使用网易云 EAPI 协议加密请求载荷，返回十六进制大写 params。"""
    text = json.dumps(payload, separators=(",", ":"), ensure_ascii=False)
    digest = hashlib.md5(
        f"nobody{api_path}use{text}md5forencrypt".encode("utf-8")
    ).hexdigest()
    raw = f"{api_path}-36cd479b6b5-{text}-36cd479b6b5-{digest}".encode("utf-8")
    cipher = AES.new(EAPI_KEY, AES.MODE_ECB)
    encrypted = cipher.encrypt(pad(raw, 16))
    return {"params": encrypted.hex().upper()}


def parse_cookie_string(cookie_str: str) -> dict[str, str]:
    """将 HTTP Cookie 字符串解析为字典。"""
    result: dict[str, str] = {}
    for part in (cookie_str or "").split(";"):
        chunk = part.strip()
        if not chunk or "=" not in chunk:
            continue
        k, v = chunk.split("=", 1)
        key = k.strip()
        if key:
            result[key] = v.strip()
    return result


def format_cookie_dict(cookies: dict[str, str]) -> str:
    """将 Cookie 字典格式化为标准请求头字符串。"""
    return "; ".join(f"{k}={v}" for k, v in cookies.items() if k and v is not None)

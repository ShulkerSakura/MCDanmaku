#!/usr/bin/env python3
import argparse
import hashlib
import json
import re
import ssl
import struct
import threading
import time
import urllib.parse
import urllib.request
import uuid
import zlib
from pathlib import Path

import brotli
import websocket

DANMU_INFO_URL = "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo"
NAV_URL = "https://api.bilibili.com/x/web-interface/nav"
ROOM_INIT_URL = "https://api.live.bilibili.com/room/v1/Room/room_init?id={}"
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
WBI_MIXIN_KEY_ENC_TAB = [
    46, 47, 18, 2, 53, 8, 23, 32,
    15, 50, 10, 31, 58, 3, 45, 35,
    27, 43, 5, 49, 33, 9, 42, 19,
    29, 28, 14, 39, 12, 38, 41, 13,
    37, 48, 7, 16, 24, 55, 40, 61,
    26, 17, 0, 1, 60, 51, 30, 4,
    22, 25, 54, 21, 56, 59, 6, 63,
    57, 62, 11, 36, 20, 34, 44, 52,
]


def load_login_cookie(path):
    if not path.exists():
        return ""
    for line in path.read_text().splitlines():
        if line.startswith("cookie="):
            return line[len("cookie="):].replace("\\=", "=")
    return ""


def cookie_value(cookie, name):
    for part in cookie.split(";"):
        part = part.strip()
        if part.startswith(name + "="):
            return part.split("=", 1)[1]
    return ""


def cookie_names(cookie):
    return ",".join(part.strip().split("=", 1)[0] for part in cookie.split(";") if "=" in part)


def http_get_json(url, headers):
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode("utf-8"))


def extract_key(url):
    name = url.rsplit("/", 1)[1]
    return name.split(".", 1)[0]


def encode(value):
    return urllib.parse.quote(str(value), safe="")


def build_query(params, filter_value_chars=False):
    parts = []
    for key, value in sorted(params.items()):
        text = str(value)
        if filter_value_chars:
            text = re.sub(r"[!'()*]", "", text)
        parts.append(f"{encode(key)}={encode(text)}")
    return "&".join(parts)


def get_mixin_key(cookie):
    headers = {
        "User-Agent": USER_AGENT,
        "Referer": "https://www.bilibili.com/",
        "Cookie": cookie,
    }
    nav = http_get_json(NAV_URL, headers)
    data = nav.get("data") or {}
    wbi_img = data.get("wbi_img") or {}
    img_key = extract_key(wbi_img["img_url"])
    sub_key = extract_key(wbi_img["sub_url"])
    raw = img_key + sub_key
    return "".join(raw[i] for i in WBI_MIXIN_KEY_ENC_TAB)[:32]


def sign_params(params, mixin_key):
    signed = dict(params)
    signed["wts"] = int(time.time())
    query = build_query(signed, filter_value_chars=True)
    signed["w_rid"] = hashlib.md5((query + mixin_key).encode("utf-8")).hexdigest()
    return signed


def resolve_real_room_id(room_id):
    headers = {
        "User-Agent": USER_AGENT,
        "Referer": f"https://live.bilibili.com/{room_id}",
    }
    result = http_get_json(ROOM_INIT_URL.format(room_id), headers)
    if result.get("code") != 0:
        raise RuntimeError(f"room_init failed: {result}")
    return int(result["data"]["room_id"])


def get_danmu_info(room_id, cookie):
    mixin_key = get_mixin_key(cookie)
    params = sign_params({"id": room_id, "type": 0}, mixin_key)
    url = DANMU_INFO_URL + "?" + build_query(params)
    headers = {
        "User-Agent": USER_AGENT,
        "Referer": f"https://live.bilibili.com/{room_id}",
        "Origin": "https://live.bilibili.com",
        "Cookie": cookie,
    }
    result = http_get_json(url, headers)
    if result.get("code") != 0:
        raise RuntimeError(f"getDanmuInfo failed: {result}")
    return result["data"]


def build_packet(payload, version, operation, sequence=1):
    if isinstance(payload, str):
        payload = payload.encode("utf-8")
    total_len = 16 + len(payload)
    return struct.pack(">IHHII", total_len, 16, version, operation, sequence) + payload


def parse_packets(data, on_command, stats):
    offset = 0
    while offset + 16 <= len(data):
        packet_len, header_len, version, operation, sequence = struct.unpack(">IHHII", data[offset:offset + 16])
        if packet_len <= 0 or header_len < 16 or offset + packet_len > len(data):
            stats["bad_packets"] += 1
            print(f"[bad-packet] packet_len={packet_len} header_len={header_len} total={len(data)} version={version} op={operation}")
            return
        body = data[offset + header_len:offset + packet_len]
        offset += packet_len
        if operation == 5:
            if version == 2:
                parse_packets(zlib.decompress(body), on_command, stats)
            elif version == 3:
                parse_packets(brotli.decompress(body), on_command, stats)
            elif version in (0, 1):
                msg = json.loads(body.decode("utf-8", "replace"))
                cmd = msg.get("cmd", "")
                stats["commands"] += 1
                on_command(cmd, msg)
            else:
                stats["unsupported"] += 1
        elif operation == 8:
            stats["auth"] += 1
            print(f"[auth] {body.decode('utf-8', 'replace')}")
        elif operation == 3:
            stats["heartbeat"] += 1
        else:
            stats["other_ops"] += 1


def choose_host(host_list, prefer_broadcast, host_index):
    if host_index is not None:
        return host_list[host_index]
    if prefer_broadcast:
        for host in host_list:
            if host.get("host") == "broadcastlv.chat.bilibili.com":
                return host
    return host_list[0]


def main():
    parser = argparse.ArgumentParser(description="Bilibili logged-in websocket UID experiment")
    parser.add_argument("room_id", type=int)
    parser.add_argument("--seconds", type=int, default=60)
    parser.add_argument("--protover", type=int, default=2, choices=(2, 3))
    parser.add_argument("--prefer-broadcast", action="store_true")
    parser.add_argument("--host-index", type=int)
    parser.add_argument("--cookie-file", type=Path, default=Path("run/config/mcdanmaku/bilibili-auth.properties"))
    parser.add_argument("--http-auth", choices=("anonymous", "login"), default="anonymous")
    parser.add_argument("--ws-cookie", choices=("anonymous", "login", "none"), default="anonymous")
    parser.add_argument("--auth-buvid", choices=("generated", "cookie"), default="generated")
    parser.add_argument("--auth-uid", choices=("zero", "cookie"), default="zero")
    parser.add_argument("--show-raw-uid0", action="store_true")
    args = parser.parse_args()

    login_cookie = load_login_cookie(args.cookie_file)
    generated_buvid3 = str(uuid.uuid4()).upper() + "infoc"
    generated_cookie = f"buvid3={generated_buvid3}; b_nut={int(time.time())}"
    cookie_buvid3 = cookie_value(login_cookie, "buvid3") or generated_buvid3
    login_uid = cookie_value(login_cookie, "DedeUserID") or "0"

    http_cookie = login_cookie if args.http_auth == "login" and login_cookie else generated_cookie
    if args.ws_cookie == "login" and login_cookie:
        ws_cookie = login_cookie
    elif args.ws_cookie == "anonymous":
        ws_cookie = generated_cookie
    else:
        ws_cookie = ""
    auth_buvid = cookie_buvid3 if args.auth_buvid == "cookie" else generated_buvid3
    auth_uid = int(login_uid) if args.auth_uid == "cookie" else 0

    room_id = resolve_real_room_id(args.room_id)
    print(f"[room] input={args.room_id} real={room_id}")
    print(f"[mode] http_auth={args.http_auth} ws_cookie={args.ws_cookie} auth_buvid={args.auth_buvid} auth_uid={args.auth_uid} protover={args.protover}")
    print(f"[cookie] login_loaded={bool(login_cookie)} http_cookie_names={cookie_names(http_cookie)} ws_cookie_names={cookie_names(ws_cookie)} login_uid={login_uid}")

    info = get_danmu_info(room_id, http_cookie)
    host_list = info["host_list"]
    host = choose_host(host_list, args.prefer_broadcast, args.host_index)
    ws_url = f"wss://{host['host']}:{host.get('wss_port', 443)}/sub"
    print(f"[connect] {ws_url}")

    stats = {
        "danmu": 0,
        "uid_zero": 0,
        "uid_nonzero": 0,
        "commands": 0,
        "heartbeat": 0,
        "auth": 0,
        "other_ops": 0,
        "bad_packets": 0,
        "unsupported": 0,
    }

    def on_command(cmd, msg):
        if cmd.startswith("DANMU_MSG"):
            stats["danmu"] += 1
            info_arr = msg.get("info") or []
            text = info_arr[1] if len(info_arr) > 1 else ""
            user_info = info_arr[2] if len(info_arr) > 2 else []
            uid = user_info[0] if len(user_info) > 0 else None
            username = user_info[1] if len(user_info) > 1 else "Unknown"
            extra = info_arr[0][15] if len(info_arr) > 0 and isinstance(info_arr[0], list) and len(info_arr[0]) > 15 else {}
            nested_uid = None
            nested_name = None
            user_hash = None
            if isinstance(extra, dict):
                user = extra.get("user") or {}
                nested_uid = user.get("uid")
                base = user.get("base") or {}
                nested_name = base.get("name")
                extra_json = extra.get("extra")
                if isinstance(extra_json, str):
                    try:
                        user_hash = json.loads(extra_json).get("user_hash")
                    except Exception:
                        pass
            if uid:
                stats["uid_nonzero"] += 1
            else:
                stats["uid_zero"] += 1
            print(f"[danmu #{stats['danmu']}] uid={uid} nested_uid={nested_uid} name={username!r} nested_name={nested_name!r} user_hash={user_hash!r} text={text}")
            if args.show_raw_uid0 and not uid:
                print(f"[uid0-raw] {json.dumps(info_arr, ensure_ascii=False)[:3000]}")

    headers = [
        f"User-Agent: {USER_AGENT}",
        "Origin: https://live.bilibili.com",
        f"Referer: https://live.bilibili.com/{room_id}",
    ]
    if ws_cookie:
        headers.append(f"Cookie: {ws_cookie}")

    ws = websocket.create_connection(
        ws_url,
        timeout=15,
        header=headers,
        sslopt={"cert_reqs": ssl.CERT_NONE},
    )

    auth = {
        "uid": auth_uid,
        "roomid": room_id,
        "protover": args.protover,
        "platform": "web",
        "clientver": "1.14.3",
        "type": 2,
        "key": info["token"],
        "buvid": auth_buvid,
    }
    print(f"[auth-send] uid={auth_uid} buvid_source={args.auth_buvid} token_len={len(info['token'])}")
    ws.send_binary(build_packet(json.dumps(auth, separators=(",", ":")), 1, 7))

    stop = threading.Event()

    def heartbeat_loop():
        while not stop.wait(30):
            try:
                ws.send_binary(build_packet(b"", 1, 2))
            except Exception as exc:
                print(f"[heartbeat-send-error] {exc!r}")
                return

    threading.Thread(target=heartbeat_loop, daemon=True).start()
    ws.send_binary(build_packet(b"", 1, 2))

    start = time.time()
    last_stats = start
    try:
        while time.time() - start < args.seconds:
            frame = ws.recv()
            if isinstance(frame, str):
                print(f"[text-frame] {frame[:200]!r}")
                continue
            parse_packets(frame, on_command, stats)
            now = time.time()
            if now - last_stats >= 30:
                print(f"[stats] elapsed={int(now - start)}s {stats}")
                last_stats = now
    except Exception as exc:
        print(f"[recv-error] {exc!r}")
    finally:
        stop.set()
        try:
            ws.close()
        except Exception:
            pass
        print(f"[final] {stats}")


if __name__ == "__main__":
    main()

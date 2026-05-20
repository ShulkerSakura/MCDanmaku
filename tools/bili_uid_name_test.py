#!/usr/bin/env python3
import argparse
import json
import urllib.request
from pathlib import Path

USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
CARD_URL = "https://api.bilibili.com/x/web-interface/card?mid={}"
ACCOUNT_INFO_URL = "https://api.bilibili.com/x/space/wbi/acc/info?mid={}&token=&platform=web"


def load_cookie(path):
    if not path or not path.exists():
        return ""
    for line in path.read_text().splitlines():
        if line.startswith("cookie="):
            return line[len("cookie="):].replace("\\=", "=")
    return ""


def get_json(url, uid, cookie):
    headers = {
        "User-Agent": USER_AGENT,
        "Referer": f"https://space.bilibili.com/{uid}",
    }
    if cookie:
        headers["Cookie"] = cookie
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as response:
        return json.loads(response.read().decode("utf-8"))


def resolve_with_card(uid, cookie):
    data = get_json(CARD_URL.format(uid), uid, cookie)
    name = (((data.get("data") or {}).get("card") or {}).get("name"))
    return data.get("code"), name, data


def resolve_with_account_info(uid, cookie):
    data = get_json(ACCOUNT_INFO_URL.format(uid), uid, cookie)
    name = (data.get("data") or {}).get("name")
    return data.get("code"), name, data


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("uids", nargs="*", type=int)
    parser.add_argument("--cookie-file", type=Path, default=Path("run/config/mcdanmaku/bilibili-auth.properties"))
    args = parser.parse_args()

    uids = args.uids or [289603188, 25135805, 25876945]
    cookie = load_cookie(args.cookie_file)
    print(f"cookie_loaded={bool(cookie)} cookie_names={','.join(part.split('=', 1)[0].strip() for part in cookie.split(';') if '=' in part)}")

    for uid in uids:
        print(f"\nuid={uid}")
        for label, resolver in (("card", resolve_with_card), ("acc_info", resolve_with_account_info)):
            try:
                code, name, raw = resolver(uid, cookie)
                print(f"  {label}: code={code} name={name!r}")
                if code != 0:
                    print(f"    raw={json.dumps(raw, ensure_ascii=False)[:500]}")
            except Exception as exc:
                print(f"  {label}: error={exc!r}")


if __name__ == "__main__":
    main()

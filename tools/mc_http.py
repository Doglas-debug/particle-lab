"""本地 HTTP 调试通道的客户端封装。

只做一件事：把 `tools/_probe.py` 那套「写文件等 tick」换成一次 HTTP 往返，
省掉读日志、按字节偏移、解析聊天格式三步。

用法（在项目根）：
    python tools/mc_http.py health
    python tools/mc_http.py stats
    python tools/mc_http.py cmd "particlex stats count"
    python tools/mc_http.py chat --since 0
    python tools/mc_http.py dump --group g1
    python tools/mc_http.py shot --out _tools/tmp/shot.png --downscale 2
"""

import argparse
import json
import pathlib
import sys
import urllib.parse
import urllib.request

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE = "http://127.0.0.1:25580"


def request(path, body=None, timeout=10):
    url = BASE + path
    data = body.encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET")
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def get_json(path, timeout=10):
    return json.loads(request(path, timeout=timeout).decode("utf-8"))


def send_cmd(text, timeout=10):
    """发一批指令。多行用换行分隔，服务端逐行投递。

    返回服务端回执（投递了几行），不代表指令执行成功——要看 chat。
    """
    return json.loads(request("/cmd", body=text, timeout=timeout).decode("utf-8"))


def chat_since(since=0):
    return get_json("/chat?since=%d" % since)


def screenshot(out, downscale=1, timeout=15):
    """抓一帧存成 png。

    注意 downscale：RenderTarget 的宽高必须能被它整除，否则游戏内会抛
    IllegalArgumentException。856x480 能被 1/2/4/8 整除。
    """
    raw = request("/screenshot?downscale=%d" % downscale, timeout=timeout)
    path = pathlib.Path(out)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(raw)
    return path, len(raw)


def main():
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="op", required=True)

    sub.add_parser("health")
    sub.add_parser("stats")

    p_cmd = sub.add_parser("cmd")
    p_cmd.add_argument("text", nargs="+", help="一行或多行指令，自动加换行")

    p_chat = sub.add_parser("chat")
    p_chat.add_argument("--since", type=int, default=0)

    p_dump = sub.add_parser("dump")
    p_dump.add_argument("--group", default="")
    p_dump.add_argument("--limit", type=int, default=5)

    p_shot = sub.add_parser("shot")
    p_shot.add_argument("--out", default="_tools/tmp/shot.png")
    p_shot.add_argument("--downscale", type=int, default=1)

    args = parser.parse_args()

    if args.op == "health":
        print(json.dumps(get_json("/health"), ensure_ascii=False))
    elif args.op == "stats":
        print(json.dumps(get_json("/stats"), ensure_ascii=False))
    elif args.op == "cmd":
        text = "\n".join(args.text)
        print(json.dumps(send_cmd(text), ensure_ascii=False))
    elif args.op == "chat":
        data = chat_since(args.since)
        for line in data.get("lines", []):
            print(line)
        print("cursor=%d" % data.get("cursor", 0))
    elif args.op == "dump":
        query = "/dump?limit=%d" % args.limit
        if args.group:
            query += "&group=" + urllib.parse.quote(args.group)
        data = get_json(query)
        for line in data.get("lines", []):
            print(line)
        print(data.get("summary", ""))
    elif args.op == "shot":
        path, size = screenshot(args.out, args.downscale)
        print("%s %d bytes" % (path, size))


if __name__ == "__main__":
    main()

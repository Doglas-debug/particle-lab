#!/usr/bin/env python3
"""从任意 jar 里按名字取出若干 .class，写到本地目录。

存在的理由有两个：
1. Mojang 的 client.jar 越来越大（26.3 已 41MB），但只需要其中几十个类；
   HTTP Range 请求 + 自己解压即可，不必下整包。
2. 1.21.4 及更早的 client.jar 类名是混淆的（`gji` 之类），需要配合映射文件才认得；
   26.x 起 Mojang 不再发布混淆映射，jar 里的类名直接就是 `net/minecraft/...` 真名。

用法：
  python tools/jar_extract.py <jar 路径或 http URL> <输出目录> <类名>...
  python tools/jar_extract.py <jar> <out> --list particle     # 列名字含该子串的类
"""

import os
import struct
import sys
import zlib

import urllib.request


class RemoteJar:
    """既可读本地 jar，也可通过 HTTP Range 只取需要的部分。"""

    def __init__(self, src):
        self.url = src if src.startswith('http') else None
        self.path = None if self.url else src
        if self.url:
            req = urllib.request.Request(self.url, method='HEAD',
                                         headers={'User-Agent': 'Mozilla/5.0'})
            resp = urllib.request.urlopen(req, timeout=30)
            self.size = int(resp.headers['Content-Length'])
        else:
            self.size = os.path.getsize(src)
        self.entries = self._read_central_directory()

    def read(self, start, end):
        """两端闭区间的字节读取。"""
        if not self.url:
            with open(self.path, 'rb') as f:
                f.seek(start)
                return f.read(end - start + 1)
        headers = {'User-Agent': 'Mozilla/5.0', 'Range': 'bytes=%d-%d' % (start, end)}
        req = urllib.request.Request(self.url, headers=headers)
        return urllib.request.urlopen(req, timeout=60).read()

    def _read_central_directory(self):
        tail = self.read(self.size - 65536, self.size - 1)
        i = tail.rfind(b'PK\x05\x06')
        if i < 0:
            raise ValueError('end of central directory not found')
        _, cd_size, cd_off = struct.unpack('<HII', tail[i + 10:i + 20])
        cd = self.read(cd_off, cd_off + cd_size - 1)
        entries = {}
        p = 0
        while p < len(cd) and cd[p:p + 4] == b'PK\x01\x02':
            hdr = cd[p:p + 46]
            method, = struct.unpack('<H', hdr[10:12])
            csize, usize = struct.unpack('<II', hdr[20:28])
            nlen, elen, clen = struct.unpack('<HHH', hdr[28:34])
            lho, = struct.unpack('<I', hdr[42:46])
            name = cd[p + 46:p + 46 + nlen].decode('utf-8', 'replace')
            entries[name] = (method, csize, usize, lho)
            p += 46 + nlen + elen + clen
        return entries

    def extract(self, name):
        method, csize, _, lho = self.entries[name]
        head = self.read(lho, lho + 29)
        nlen, elen = struct.unpack('<HH', head[26:30])
        start = lho + 30 + nlen + elen
        raw = self.read(start, start + csize - 1)
        return zlib.decompress(raw, -15) if method == 8 else raw


def main(argv):
    if len(argv) < 4:
        print(__doc__)
        return 1
    jar = RemoteJar(argv[1])
    outdir = argv[2]
    os.makedirs(outdir, exist_ok=True)

    if argv[3] == '--list':
        needle = argv[4] if len(argv) > 4 else ''
        hits = [n for n in jar.entries if n.endswith('.class') and needle in n]
        print('%d classes match %r' % (len(hits), needle))
        for n in hits:
            print(' ', n)
        return 0

    for name in argv[3:]:
        if name not in jar.entries:
            print('MISSING %s' % name)
            continue
        data = jar.extract(name)
        dst = os.path.join(outdir, name.split('/')[-1])
        with open(dst, 'wb') as f:
            f.write(data)
        print('wrote %s (%d bytes)' % (dst, len(data)))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))

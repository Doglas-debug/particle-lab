#!/usr/bin/env python3
"""读取任意版本的 Java class 文件的类名、父类、字段与方法签名。

存在的理由：`javap` 会拒绝较新的 class file 版本
（26.3 是 major 69 / Java 25，输出 `Unsupported class file version: 69`），
而 Minecraft 26.1+ 就是用 Java 25 编译的。本脚本只解析常量池与字段/方法表，
不读字节码指令，所以不受 class 文件版本限制。

用法：python tools/classdump.py <file.class> [--fields-only]
"""

import struct
import sys


def parse(path):
    b = open(path, 'rb').read()
    if b[:4] != b'\xca\xfe\xba\xbe':
        raise ValueError('not a class file: %s' % path)
    minor, major = struct.unpack('>HH', b[4:8])
    p = 8
    cp_count, = struct.unpack('>H', b[p:p + 2])
    p += 2
    cp = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = b[p]
        p += 1
        if tag == 1:                       # Utf8
            ln, = struct.unpack('>H', b[p:p + 2])
            p += 2
            cp[i] = b[p:p + ln].decode('utf-8', 'replace')
            p += ln
        elif tag == 7:                     # Class：指向一个 Utf8 的名字
            ref, = struct.unpack('>H', b[p:p + 2])
            p += 2
            cp[i] = ('Class', ref)
        elif tag in (8, 16, 19, 20):       # String/MethodType/Module/Package
            p += 2
        elif tag == 15:                    # MethodHandle
            p += 3
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):  # 四字节常量
            p += 4
        elif tag in (5, 6):                # Long/Double，占两个槽
            p += 8
            i += 1
        else:
            raise ValueError('unknown constant pool tag %d at offset %d' % (tag, p))
        i += 1

    def u2():
        nonlocal p
        v, = struct.unpack('>H', b[p:p + 2])
        p += 2
        return v

    def u4():
        nonlocal p
        v, = struct.unpack('>I', b[p:p + 4])
        p += 4
        return v

    def skip_attrs():
        nonlocal p
        n = u2()
        for _ in range(n):
            u2()
            length = u4()      # 必须先赋给变量：写成 p += u4() 会因 u4() 已推进 p 而多加 4
            p += length

    access = u2()
    this_idx = u2()
    super_idx = u2()
    iface_count = u2()
    p += 2 * iface_count

    fields = []
    field_count = u2()
    for _ in range(field_count):
        acc = u2()
        name = cp[u2()]
        desc = cp[u2()]
        skip_attrs()
        fields.append((acc, name, desc))

    methods = []
    method_count = u2()
    for _ in range(method_count):
        acc = u2()
        name = cp[u2()]
        desc = cp[u2()]
        skip_attrs()
        methods.append((acc, name, desc))

    def class_name(idx):
        if not idx:
            return None
        entry = cp[idx]
        if isinstance(entry, tuple) and entry[0] == 'Class':
            return cp[entry[1]]
        return entry

    return {
        'major': major,
        'minor': minor,
        'access': access,
        'name': class_name(this_idx),
        'super': class_name(super_idx),
        'fields': fields,
        'methods': methods,
    }


def main(argv):
    if len(argv) < 2:
        print(__doc__)
        return 1
    d = parse(argv[1])
    print('class %s extends %s  (class file major %d)' % (d['name'], d['super'], d['major']))
    print('--- fields (%d) ---' % len(d['fields']))
    for acc, n, desc in d['fields']:
        print('  %-40s %s' % (n, desc))
    if '--fields-only' not in argv:
        print('--- methods (%d) ---' % len(d['methods']))
        for acc, n, desc in d['methods']:
            print('  %-40s %s' % (n, desc))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))

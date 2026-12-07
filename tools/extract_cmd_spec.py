#!/usr/bin/env python3
"""从本模组自己的 Java 源码提取 /particlex 的 Brigadier 指令树。

为什么不是正则扫描
------------------
旧版本读的是反编译出来的 1.16.5 源码，那时每个命令是一个独立类、写法扁平，用
"找到 argument(...) 再往后扫 then(...)" 就能凑出来。现在源码是自己的，写法变成
"局部变量自底向上串链"，而且带 `if (tick)` 这种改变树形的控制流。正则在这种写法上
只能靠巧合工作。

所以这里做的是一个受限的 Java 解释器：只认这几个命令文件里出现的语法
（方法定义 / 局部变量 / 赋值 / 一条语句的 if-else / return / 方法调用链 / 三元 / 字符串
/ 数字 / `Class.method()`），把 build() 真正**跑**一遍，得到的树就是 Brigadier 建出来的树。

关键的一条忠实性：`.then(child)` 会把 child **深拷贝**再挂上去。真实 Brigadier 的
`ArgumentBuilder.then()` 立刻 `build()` 快照子树，所以"先挂子节点再把节点挂到父节点上"
和反过来，结果是不一样的——那个顺序坑曾经让 text 命令整整断在第三个参数上。
拷贝语义让这段代码在提取器里同样会出错，而不是被解释器悄悄抹平。

输出
----
`src/command/spec.generated.json`：

    {"root": "particlex", "branches": [
        {"path": ["particlex", "normal"], "args": [
            {"name": "name", "type": {"kind": "particle"}, "executes": false}, ...]}
    ]}

一条 branch 对应一个**最长的字面量路径**；参数链上每个节点的 `executes` 位决定它
是不是可停止点（parser 用它算 required）。这样 JS 侧不需要再从扁平链反推树。
"""

import json
import os
import re
import sys

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_DIR = os.path.join(BASE, 'mod', 'src', 'client', 'java', 'com', 'isgk', 'pc', 'client')
OUT = os.path.join(BASE, 'src', 'command', 'spec.generated.json')

FILES = [
    'command/ParticleLabCommand.java',
    'command/ImageCommands.java',
    'command/TextCommands.java',
    'command/VideoCommands.java',
    'command/arg/EnumArgumentType.java',
]


# ---------------------------------------------------------------------------
# 词法工具：注释遮罩 + 括号配对
# ---------------------------------------------------------------------------

def mask_comments(s):
    """把注释替换成等长空格，字符串与字符字面量原样保留。

    等长很重要：后面所有扫描都用同一个下标空间，能直接把原文切出来。
    """
    out = list(s)
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == '/' and i + 1 < n and s[i + 1] == '/':
            while i < n and s[i] != '\n':
                out[i] = ' '
                i += 1
        elif c == '/' and i + 1 < n and s[i + 1] == '*':
            out[i] = out[i + 1] = ' '
            i += 2
            while i < n and not (s[i] == '*' and i + 1 < n and s[i + 1] == '/'):
                if s[i] != '\n':
                    out[i] = ' '
                i += 1
            if i < n:
                out[i] = ' '
                if i + 1 < n:
                    out[i + 1] = ' '
                i += 2
        elif c == '"':
            # Java 文本块（"""）在这几个文件里没有出现，按普通字符串处理。
            i += 1
            while i < n and s[i] != '"':
                i += 2 if s[i] == '\\' else 1
            i += 1
        elif c == "'":
            i += 1
            while i < n and s[i] != "'":
                i += 2 if s[i] == '\\' else 1
            i += 1
        else:
            i += 1
    return ''.join(out)


PAIRS = {'(': ')', '[': ']', '{': '}', '<': '>'}


def match_bracket(s, i):
    """s[i] 是开括号，返回配对闭括号的下标（越界抛错）。"""
    open_c = s[i]
    close_c = PAIRS[open_c]
    depth = 0
    n = len(s)
    while i < n:
        c = s[i]
        if c == '"':
            i += 1
            while i < n and s[i] != '"':
                i += 2 if s[i] == '\\' else 1
            i += 1
            continue
        if c == "'":
            i += 1
            while i < n and s[i] != "'":
                i += 2 if s[i] == '\\' else 1
            i += 1
            continue
        if c == open_c:
            depth += 1
        elif c == close_c:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError('括号不配对，起点 %d' % i)


def split_top(s, sep=',', angle=False):
    """按顶层分隔符切分（忽略括号与字符串内部）。

    angle=True 时额外把 Java 泛型的尖括号计入深度，只在切形参列表时打开。
    `ArgumentBuilder<S, T> x` 里那个逗号不在圆括号内，不认它就会把一个形参
    切成两个，症状是“没有 N 个形参的重载”。
    """
    parts = []
    depth = 0
    start = 0
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == '"':
            i += 1
            while i < n and s[i] != '"':
                i += 2 if s[i] == '\\' else 1
            i += 1
            continue
        if c == "'":
            i += 1
            while i < n and s[i] != "'":
                i += 2 if s[i] == '\\' else 1
            i += 1
            continue
        if c in '([{':
            depth += 1
        elif c in ')]}':
            depth -= 1
        elif angle and c == '<':
            prev = s[i - 1] if i else ''
            if prev.isalnum() or prev in '_$':
                depth += 1
        elif angle and c == '>':
            prev = s[i - 1] if i else ''
            if prev != '-' and depth > 0:
                depth -= 1
        elif c == sep and depth == 0:
            parts.append(s[start:i])
            start = i + 1
        i += 1
    parts.append(s[start:])
    return parts


def strip_generics(s):
    """去掉顶层尖括号内容，用来从声明左侧取出变量名。"""
    out = []
    depth = 0
    for c in s:
        if c == '<':
            depth += 1
        elif c == '>':
            depth -= 1
        elif depth == 0:
            out.append(c)
    return ''.join(out)


def unescape_java_string(lit):
    body = lit[1:-1]
    out = []
    i = 0
    while i < len(body):
        c = body[i]
        if c != '\\':
            out.append(c)
            i += 1
            continue
        n = body[i + 1]
        if n == 'n':
            out.append('\n')
        elif n == 't':
            out.append('\t')
        elif n == 'r':
            out.append('\r')
        elif n == 'u':
            out.append(chr(int(body[i + 2:i + 6], 16)))
            i += 4
        else:
            out.append(n)
        i += 2
    return ''.join(out)


# ---------------------------------------------------------------------------
# 类与方法索引
# ---------------------------------------------------------------------------

MODIFIERS = {
    'public', 'private', 'protected', 'static', 'final', 'abstract', 'native',
    'synchronized', 'transient', 'volatile', 'default', 'strictfp',
}
NOT_METHODS = {'if', 'for', 'while', 'switch', 'catch', 'synchronized', 'return', 'new'}


class Method:
    def __init__(self, cls, name, params, body, is_static):
        self.cls = cls
        self.name = name
        self.params = params          # [(type, name)]
        self.body = body
        self.is_static = is_static

    def __repr__(self):
        return '<Method %s.%s(%s)>' % (self.cls, self.name, ', '.join(p[1] for p in self.params))


def parse_params(text):
    """`String name, boolean polar, boolean tick` → [(type, name)]。"""
    out = []
    for raw in split_top(text, ',', angle=True):
        p = raw.replace('\n', ' ').strip()
        if not p:
            continue
        p = re.sub(r'\bfinal\b', ' ', p).strip()
        # 去掉泛型后再取最后一个标识符当名字
        flat = strip_generics(p)
        m = re.search(r'([A-Za-z_$][\w$]*)\s*$', flat)
        if not m:
            raise ValueError('看不懂的形参: %r' % raw)
        name = m.group(1)
        typ = flat[:m.start()].strip()
        out.append((typ, name))
    return out


def extract_methods(cls_name, src):
    """扫描类体（花括号深度 1）上的方法签名，抠出方法体。"""
    masked = mask_comments(src)
    methods = {}
    depth = 0
    i, n = 0, len(masked)
    stmt_start = 0
    while i < n:
        c = masked[i]
        if c == '"':
            i += 1
            while i < n and masked[i] != '"':
                i += 2 if masked[i] == '\\' else 1
            i += 1
            continue
        if c == "'":
            i += 1
            while i < n and masked[i] != "'":
                i += 2 if masked[i] == '\\' else 1
            i += 1
            continue
        if c == '{':
            depth += 1
            i += 1
            continue
        if c == '}':
            depth -= 1
            i += 1
            stmt_start = i
            continue
        if c == ';' and depth <= 1:
            stmt_start = i + 1
            i += 1
            continue
        if c == '(' and depth == 1:
            close = match_bracket(masked, i)
            j = close + 1
            while j < n and masked[j] in ' \t\r\n':
                j += 1
            if masked[j:j + 7] == 'throws ':
                while j < n and masked[j] != '{':
                    j += 1
            if j < n and masked[j] == '{':
                head = masked[stmt_start:i]
                m = re.search(r'([A-Za-z_$][\w$]*)\s*$', head)
                if m and m.group(1) not in NOT_METHODS:
                    name = m.group(1)
                    before = head[:m.start()].strip()
                    before = re.sub(r'@\w+(\([^)]*\))?', ' ', before).strip()
                    is_static = 'static' in before.split()
                    # 返回类型 = 去掉修饰符后的剩余部分
                    ret = ' '.join(w for w in before.split() if w not in MODIFIERS)
                    body_close = match_bracket(masked, j)
                    # 方法体取 masked 版本：注释已替换成等长空格，字符串原样保留。
                    # 直接用原文会让 run_block 把 `// ...` 当表达式语句去解析。
                    body = masked[j + 1:body_close]
                    methods.setdefault(name, []).append(
                        Method(cls_name, name, parse_params(src[i + 1:close]), body, is_static))
                    if not ret and name != cls_name:
                        pass
                    i = body_close + 1
                    stmt_start = i
                    continue
            i = close + 1
            continue
        i += 1
    return methods


def load_classes():
    classes = {}
    for rel in FILES:
        path = os.path.join(SRC_DIR, rel)
        with open(path, encoding='utf-8') as f:
            src = f.read()
        cls = os.path.splitext(os.path.basename(rel))[0]
        classes[cls] = extract_methods(cls, src)
    return classes


# ---------------------------------------------------------------------------
# 值模型
# ---------------------------------------------------------------------------

class V:
    """解释器里的值。用 t 区分种类，避免 Python 原生类型撞车。"""

    def __init__(self, t, **kw):
        self.t = t
        self.__dict__.update(kw)

    def __repr__(self):
        return '<V %s %s>' % (self.t, {k: v for k, v in self.__dict__.items() if k != 't'})


def vclass(name):
    return V('class', name=name)


def vnum(x):
    return V('num', v=x)


def vstr(s):
    return V('str', v=s)


def vbool(b):
    return V('bool', v=b)


def vbuilder(kind, name, type_=None):
    return V('builder', kind=kind, name=name, type=type_, executes=False, children=[])


def clone_builder(b):
    c = vbuilder(b.kind, b.name, b.type)
    c.executes = b.executes
    c.children = [clone_builder(x) for x in b.children]
    return c


class InterpError(RuntimeError):
    pass


# ---------------------------------------------------------------------------
# 表达式与语句
# ---------------------------------------------------------------------------

SKIP_ARG_METHODS = {'executes', 'requires', 'suggests', 'fork', 'redirect'}

# 参数类型工厂：(类, 方法) → (kind, 额外字段来源)
TYPE_FACTORIES = {
    ('StringArgumentType', 'string'): 'string',
    ('StringArgumentType', 'word'): 'word',
    # 自定义 AnyWord：非 ASCII 文件名（中文）也能解析，语义与 word 相同（不吞空格）
    ('AnyWord', 'create'): 'word',
    # 自定义 WordArgumentType：engine cloud 的文件名，不吞空格，语义同 word
    ('WordArgumentType', 'word'): 'word',
    ('WordArgumentType', 'cloudFiles'): 'word',
    # greedyString 吃剩下一整段、不带引号（engine expr 就是它），与 string 不是一回事
    ('StringArgumentType', 'greedyString'): 'greedy',
    ('ClientVec3Argument', 'vec3'): 'vec3',
    ('Vec3ArgumentType', 'speed3'): 'speed3',
    ('Vec3ArgumentType', 'range3'): 'range3',
    ('Color4ArgumentType', 'color4'): 'color4',
    ('RotateArgumentType', 'rotate'): 'rotate',
    ('FileArgumentType', 'file'): 'file',
    ('ParticleArgument', 'particle'): 'particle',
    ('EnumArgumentType', 'flip'): 'flip',
    ('EnumArgumentType', 'groupChangeType'): 'groupchange',
    # 原版这几个没有上下限的版本（panel <名字> <值> 用 doubleArg）
    ('DoubleArgumentType', 'doubleArg'): 'double',
    ('IntegerArgumentType', 'integer'): 'integer',
    ('BoolArgumentType', 'bool'): 'bool',
}


STATIC_FIELDS = {}


def load_static_fields():
    """收集 `static final <类型> X = <字面量或另一个常量>` 这类常量。

    没有这一步，`ParticleCap.MAX` 会被当成一个嵌套类名传下去，到了
    `IntArg.of(0, ParticleCap.MAX, ParticleCap.DEFAULT)` 才报「期望数字」，而且是在
    build() 跑到 cap() 时整份崩掉 —— 生成的清单就停在半路，后面的 panel / lease /
    engine 全都不在里面，还看不出来少了。

    值可以是数字字面量、`Class.FIELD` 或同类里的另一个常量名（如
    `SPAWN_MODE = EngineParticles.MODE_BILLBOARD`），所以要多扫几轮直到不再增加。
    """
    decl = re.compile(r'static\s+final\s+(?:int|long|double)\s+([A-Za-z_]\w*)\s*=\s*([^;]+);')
    raw_decls = []
    for root, _dirs, files in os.walk(SRC_DIR):
        for fn in files:
            if not fn.endswith('.java'):
                continue
            cls = fn[:-5]
            with open(os.path.join(root, fn), encoding='utf-8') as f:
                src = mask_comments(f.read())
            for m in decl.finditer(src):
                raw_decls.append((cls, m.group(1), m.group(2).strip()))

    num_re = re.compile(r'-?[0-9][0-9_]*(?:\.[0-9]+)?(?:[eE][-+]?[0-9]+)?([lLdDfF])?')

    def plain(key):
        hit = STATIC_FIELDS.get(key)
        return None if hit is None else hit.v

    def resolve(cls, expr):
        txt = expr.strip().rstrip('lLdDfF')
        m = num_re.fullmatch(expr.strip())
        if m:
            digits = txt.replace('_', '')
            suffix = (m.group(1) or '').lower()
            is_float = '.' in digits or suffix in ('d', 'f')
            return float(digits) if is_float else int(digits)
        hit = plain((cls, expr))
        if hit is not None:
            return hit
        if '.' in expr:
            owner, field = expr.rsplit('.', 1)
            owner = owner.split('.')[-1]
            return plain((owner, field))
        return None

    for _ in range(6):
        added = False
        for cls, name, expr in raw_decls:
            if (cls, name) in STATIC_FIELDS:
                continue
            val = resolve(cls, expr)
            if val is not None:
                STATIC_FIELDS[(cls, name)] = vnum(val)
                added = True
        if not added:
            break
    load_static_getters(raw_decls, resolve)
    return STATIC_FIELDS


STATIC_GETTERS = {}


def load_static_getters(raw_decls, resolve):
    """`public static int profileCount() { return PROFILES; }` 这类一行 getter。

    它们会出现在指令树上当作参数上界（`IntArg.of(0, EngineSprite.profileCount() - 1, …)`），
    取不到数就整份崩掉。只认「直接返回一个常量」的形状，别的一律不猜。
    """
    pat = re.compile(r'public\s+static\s+(?:int|long|double)\s+([A-Za-z_]\w*)\s*\(\s*\)\s*\{\s*return\s+([A-Za-z_][\w.]*)\s*;\s*\}')
    for root, _dirs, files in os.walk(SRC_DIR):
        for fn in files:
            if not fn.endswith('.java'):
                continue
            cls = fn[:-5]
            with open(os.path.join(root, fn), encoding='utf-8') as f:
                src = mask_comments(f.read())
            for m in pat.finditer(src):
                val = resolve(cls, m.group(2))
                if val is not None:
                    STATIC_GETTERS[(cls, m.group(1))] = vnum(val)
    return STATIC_GETTERS


class Interp:
    def __init__(self, classes):
        self.classes = classes
        self.stack = []
        self.current_cls = None

    # -- 表达式 ------------------------------------------------------------

    def eval(self, text, env):
        text = text.strip()
        if not text:
            raise InterpError('空表达式')
        prev = self.current_cls
        if '__cls__' in env:
            self.current_cls = env['__cls__']
        try:
            p = ExprParser(self, text)
            v = p.parse_ternary(env)
            p.skip_ws()
            if not p.eof():
                raise InterpError('表达式尾部多余内容: %r ← %r' % (p.rest(), text[:120]))
            return v
        finally:
            self.current_cls = prev

    # -- 语句 --------------------------------------------------------------

    def skip_ws(self, s, i):
        while i < len(s) and s[i] in ' \t\r\n':
            i += 1
        return i

    def word_at(self, s, i):
        m = re.match(r'[A-Za-z_$][\w$]*', s[i:])
        return m.group(0) if m else ''

    def find_semicolon(self, s, i):
        depth = 0
        n = len(s)
        while i < n:
            c = s[i]
            if c == '"':
                i += 1
                while i < n and s[i] != '"':
                    i += 2 if s[i] == '\\' else 1
                i += 1
                continue
            if c == "'":
                i += 1
                while i < n and s[i] != "'":
                    i += 2 if s[i] == '\\' else 1
                i += 1
                continue
            if c in '([{':
                depth += 1
            elif c in ')]}':
                depth -= 1
            elif c == ';' and depth == 0:
                return i
            i += 1
        raise InterpError('找不到语句结束分号: %r' % s[max(0, i - 80):i])

    def run_block(self, body, env):
        i = 0
        n = len(body)
        while True:
            i = self.skip_ws(body, i)
            if i >= n:
                return None
            if body[i] == ';':
                i += 1
                continue
            if body[i] == '}':
                return None
            kw = self.word_at(body, i)
            if kw == 'if':
                i = self.exec_if(body, i, env)
                continue
            if kw == 'return':
                j = self.find_semicolon(body, i)
                return self.eval(body[i + 6:j], env)
            if kw == 'for':
                i = self.exec_for(body, i, env)
                continue
            if kw == 'while':
                i = self.exec_while(body, i, env)
                continue
            if kw in ('switch', 'try'):
                raise InterpError('命令构建代码里出现了不支持的语句: %s' % kw)
            j = self.find_semicolon(body, i)
            self.exec_simple(body[i:j], env)
            i = j + 1

    def exec_if(self, body, i, env):
        i = self.skip_ws(body, i + 2)
        if body[i] != '(':
            raise InterpError('if 后面不是括号')
        close = match_bracket(body, i)
        cond = self.truth(self.eval(body[i + 1:close], env))
        i = self.skip_ws(body, close + 1)
        if body[i] == '{':
            end = match_bracket(body, i)
            if cond:
                self.run_block(body[i + 1:end], env)
            i = end + 1
        else:
            j = self.find_semicolon(body, i)
            if cond:
                self.exec_simple(body[i:j], env)
            i = j + 1
        j = self.skip_ws(body, i)
        if self.word_at(body, j) == 'else':
            j = self.skip_ws(body, j + 4)
            if body[j] == '{':
                end = match_bracket(body, j)
                if not cond:
                    self.run_block(body[j + 1:end], env)
                return end + 1
            end = self.find_semicolon(body, j)
            if not cond:
                self.exec_simple(body[j:end], env)
            return end + 1
        return i

    # 命令里出现的循环一共两种：`batch` 那种「按条数套娃」（必须跑，跑少了树就缺层）
    # 和 `engine()` 里遍历已建好的树收集名字（不改变树，可以跳过）。
    LOOP_CAP = 128

    def loop_body(self, body, i):
        """i 指向 '{' 或一条单语句的起点，返回（语句体, 下一个位置）。"""
        i = self.skip_ws(body, i)
        if body[i] == '{':
            end = match_bracket(body, i)
            return body[i + 1:end], end + 1
        j = self.find_semicolon(body, i)
        return body[i:j], j + 1

    def exec_for(self, body, i, env):
        paren = self.skip_ws(body, i + 3)
        if body[paren] != '(':
            raise InterpError('for 后面不是括号')
        close = match_bracket(body, paren)
        header = body[paren + 1:close]
        stmt, nxt = self.loop_body(body, close + 1)

        parts = split_top(header, ';')
        if len(parts) == 3:
            init, cond, update = (x.strip() for x in parts)
            if init:
                self.exec_simple(init, env)
            loops = 0
            while not cond or self.truth(self.eval(cond, env)):
                self.run_block(stmt, env)
                if update:
                    self.exec_simple(update, env)
                loops += 1
                if loops > self.LOOP_CAP:
                    raise InterpError('循环超过 %d 次，命令构建代码里不该有这种循环' % self.LOOP_CAP)
            return nxt

        # for-each：`for (T x : expr)`
        if ':' not in header:
            raise InterpError('看不懂的 for 头: %r' % header)
        var, iterable = split_top(header, ':')[0], split_top(header, ':')[1]
        m = re.search(r'([A-Za-z_$][\w$]*)\s*$', strip_generics(var).strip())
        if not m:
            raise InterpError('看不懂的 for-each 变量: %r' % var)
        name = m.group(1)
        items = self.eval(iterable.strip(), env)
        if items.t == 'list':
            for item in items.items:
                env[name] = item
                self.run_block(stmt, env)
        else:
            # 遍历的是 Brigadier 已建好的节点树（只往一个名字表里记），跳过不影响树本身。
            pass
        return nxt

    def exec_while(self, body, i, env):
        paren = self.skip_ws(body, i + 5)
        if body[paren] != '(':
            raise InterpError('while 后面不是括号')
        close = match_bracket(body, paren)
        cond = body[paren + 1:close].strip()
        stmt, nxt = self.loop_body(body, close + 1)
        loops = 0
        while self.truth(self.eval(cond, env)):
            self.run_block(stmt, env)
            loops += 1
            if loops > self.LOOP_CAP:
                raise InterpError('while 超过 %d 次，命令构建代码里不该有这种循环' % self.LOOP_CAP)
        return nxt

    def exec_simple(self, stmt, env):
        stmt = stmt.strip()
        if not stmt:
            return None
        m = re.fullmatch(r'([A-Za-z_$][\w$]*)\s*(\+\+|--)', stmt)
        if m:
            name, op = m.group(1), m.group(2)
            cur = env.get(name)
            if cur is None or cur.t != 'num':
                raise InterpError('对非数字做 %s: %s' % (op, name))
            env[name] = vnum(cur.v + (1 if op == '++' else -1))
            return None
        eq = self.find_assign(stmt)
        if eq >= 0:
            left = stmt[:eq]
            right = stmt[eq + 1:]
            flat = strip_generics(left).strip()
            m = re.search(r'([A-Za-z_$][\w$]*)\s*$', flat)
            if not m:
                raise InterpError('看不懂的赋值左侧: %r' % left)
            name = m.group(1)
            if name == 'this':
                raise InterpError('不支持给 this 赋值')
            env[name] = self.eval(right, env)
            return None
        return self.eval(stmt, env)

    @staticmethod
    def find_assign(stmt):
        """找顶层赋值号（排除 == != <= >= 以及 `->` 里的 >）。"""
        depth = 0
        i, n = 0, len(stmt)
        while i < n:
            c = stmt[i]
            if c == '"':
                i += 1
                while i < n and stmt[i] != '"':
                    i += 2 if stmt[i] == '\\' else 1
                i += 1
                continue
            if c in '([{':
                depth += 1
            elif c in ')]}':
                depth -= 1
            elif c == '=' and depth == 0:
                nxt = stmt[i + 1] if i + 1 < n else ''
                prv = stmt[i - 1] if i > 0 else ''
                if nxt == '=' or prv in '=!<>+-*/%&|^':
                    i += 1
                    continue
                return i
            i += 1
        return -1

    @staticmethod
    def truth(v):
        if v.t != 'bool':
            raise InterpError('条件不是布尔值: %r' % (v,))
        return v.v

    # -- 方法调用 ----------------------------------------------------------

    def call_user(self, cls, name, args, recv=None):
        methods = self.classes.get(cls, {})
        cands = methods.get(name)
        if not cands:
            raise InterpError('找不到方法 %s.%s' % (cls, name))
        for m in cands:
            if len(m.params) != len(args):
                continue
            env = {'__cls__': cls}
            if recv is not None:
                env['__this__'] = recv
                for k, v in recv.fields.items():
                    env[k] = v
            for (typ, pname), val in zip(m.params, args):
                env[pname] = val
            key = '%s.%s' % (cls, name)
            if key in self.stack:
                raise InterpError('递归调用 %s，提取器不支持' % key)
            self.stack.append(key)
            prev_cls = self.current_cls
            self.current_cls = cls
            try:
                return self.run_block(m.body, env)
            finally:
                self.current_cls = prev_cls
                self.stack.pop()
        raise InterpError('%s.%s 没有 %d 个形参的重载' % (cls, name, len(args)))


class ExprParser:
    def __init__(self, interp, text):
        self.it = interp
        self.s = text
        self.i = 0

    def eof(self):
        return self.i >= len(self.s)

    def rest(self):
        return self.s[self.i:]

    def skip_ws(self):
        while self.i < len(self.s) and self.s[self.i] in ' \t\r\n':
            self.i += 1

    def peek(self):
        return self.s[self.i] if self.i < len(self.s) else ''

    def expect(self, ch):
        self.skip_ws()
        if self.peek() != ch:
            raise InterpError('期望 %r，实得 %r（%r）' % (ch, self.rest()[:60], self.s[:80]))
        self.i += 1

    # 三元
    CMP_OPS = ('==', '!=', '>=', '<=', '>', '<')

    def parse_ternary(self, env):
        cond = self.parse_logic(env)
        self.skip_ws()
        if self.peek() == '?':
            self.i += 1
            a = self.parse_ternary(env)
            self.expect(':')
            b = self.parse_ternary(env)
            return a if Interp.truth(cond) else b
        return cond

    def parse_logic(self, env):
        """&& / || / 比较。命令树的参数边界与 for 的循环条件都靠它。"""
        left = self.parse_cmp(env)
        while True:
            self.skip_ws()
            two = self.s[self.i:self.i + 2]
            if two == '&&':
                self.i += 2
                right = self.parse_cmp(env)
                left = vbool(Interp.truth(left) and Interp.truth(right))
                continue
            if two == '||':
                self.i += 2
                right = self.parse_cmp(env)
                left = vbool(Interp.truth(left) or Interp.truth(right))
                continue
            return left

    def parse_cmp(self, env):
        left = self.parse_arith(env)
        self.skip_ws()
        if self.s[self.i:self.i + 10] == 'instanceof':
            self.i += 10
            self.skip_ws()
            m = re.match(r'[A-Za-z_$][\w$.]*', self.s[self.i:])
            if not m:
                raise InterpError('instanceof 后面不是类型名')
            self.i += len(m.group(0))
            self.skip_ws()
            if self.peek() == '<':
                self.i = match_bracket(self.s, self.i) + 1
            want_literal = 'LiteralCommandNode' in m.group(0).split('.')[-1]
            if left.t == 'node':
                return vbool((left.kind == 'literal') == want_literal)
            return vbool(False)
        while True:
            self.skip_ws()
            op = None
            for cand in self.CMP_OPS:
                if self.s[self.i:self.i + len(cand)] == cand:
                    op = cand
                    break
            if op is None:
                return left
            self.i += len(op)
            right = self.parse_arith(env)
            if left.t == 'null' or right.t == 'null':
                # `if (batchArg != null)` 这种判空
                same = left.t == right.t
                left = vbool(same if op == '==' else (not same if op == '!=' else False))
                continue
            a = left.v if left.t in ('num', 'bool') else None
            b = right.v if right.t in ('num', 'bool') else None
            if a is None or b is None:
                return V('opaque', name='cmp')
            left = vbool({'==': a == b, '!=': a != b, '>=': a >= b, '<=': a <= b,
                          '>': a > b, '<': a < b}[op])

    def parse_arith(self, env):
        """加减乘除。树上用到它的地方不多，但都出现在参数边界上
        （`IntArg.of(0, EngineSprite.profileCount() - 1, …)`），算错就是错的树。"""
        v = self.parse_unary(env)
        while True:
            self.skip_ws()
            c = self.peek()
            # 注意：空串 `'' in '+-*/%'` 为真，到词尾必须显式挡住
            if not c or c not in '+-*/%':
                return v
            # `ctx -> ...` 里的箭头不是减号
            if c == '-' and self.s[self.i + 1:self.i + 2] == '>':
                return v
            self.i += 1
            rhs = self.parse_unary(env)
            if c == '+' and v.t in ('str', 'num') and rhs.t in ('str', 'num'):
                # 命令名是拼出来的（`"cmd" + k`），拼错了整条分支的名字就不对
                v = vstr(str(v.v) + str(rhs.v))
                continue
            if v.t != 'num' or rhs.t != 'num':
                # 其它非数字组合：不猜，交给调用方当不透明值
                return V('opaque', name='expr')
            a, b = v.v, rhs.v
            if c == '+':
                v = vnum(a + b)
            elif c == '-':
                v = vnum(a - b)
            elif c == '*':
                v = vnum(a * b)
            elif c == '/':
                v = vnum(a / b if b else 0)
            else:
                v = vnum(a % b if b else 0)

    def parse_unary(self, env):
        self.skip_ws()
        c = self.peek()
        if c == '-':
            self.i += 1
            v = self.parse_unary(env)
            if v.t != 'num':
                raise InterpError('一元负号作用于非数字')
            return vnum(-v.v)
        if c == '+':
            self.i += 1
            return self.parse_unary(env)
        if c == '!' and self.s[self.i:self.i + 2] != '!=':
            self.i += 1
            return vbool(not Interp.truth(self.parse_unary(env)))
        return self.parse_postfix(env)

    def parse_postfix(self, env):
        v = self.parse_primary(env)
        while True:
            self.skip_ws()
            c = self.peek()
            if c == '.':
                self.i += 1
                self.skip_ws()
                m = re.match(r'[A-Za-z_$][\w$]*', self.s[self.i:])
                if not m:
                    raise InterpError('`.` 后面不是标识符: %r' % self.rest()[:40])
                name = m.group(0)
                self.i += len(name)
                self.skip_ws()
                if self.peek() == '(':
                    args = self.parse_args(env, skip=name in SKIP_ARG_METHODS)
                    v = self.dispatch(v, name, args)
                else:
                    v = self.get_attr(v, name)
                continue
            if c == '(':
                # 裸标识符调用（本类的静态方法，如 `.then(normal())`）：
                # 先取名字再求值实参，实参求值里还会递归调用，不能用共享的 _callname。
                pending = v if v.t == 'pending_call' else None
                if pending is None:
                    raise InterpError('非调用对象后面跟了括号: %r' % (v,))
                args = self.parse_args(env)
                # 裸标识符调用可能是本类的静态方法，也可能是 `named(path)` 这种
                # 不带 this 的实例方法——实例方法要能看见 __this__ 才能读字段。
                v = self.it.call_user(self.it.current_cls, pending.name, args,
                                      recv=env.get('__this__'))
                continue
            if self.s[self.i:self.i + 2] == '::':
                self.i += 2
                m = re.match(r'[A-Za-z_$][\w$]*', self.s[self.i:])
                self.i += len(m.group(0)) if m else 0
                return V('methodref')
            break
        return v

    def parse_args(self, env, skip=False):
        self.expect('(')
        start = self.i
        end = match_bracket(self.s, start - 1)
        inner = self.s[start:end]
        self.i = end + 1
        if skip:
            return []
        return [self.it.eval(p, env) for p in split_top(inner, ',') if p.strip()]

    def parse_primary(self, env):
        self.skip_ws()
        if self.eof():
            raise InterpError('表达式意外结束')
        c = self.peek()
        if c == '(':
            start = self.i
            end = match_bracket(self.s, start)
            inner = self.s[start + 1:end]
            self.i = end + 1
            return self.it.eval(inner, env)
        if c == '"':
            j = self.i + 1
            while j < len(self.s) and self.s[j] != '"':
                j += 2 if self.s[j] == '\\' else 1
            lit = self.s[self.i:j + 1]
            self.i = j + 1
            return vstr(unescape_java_string(lit))
        m = re.match(r'-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?[dDfFlL]?', self.s[self.i:])
        if m:
            self.i += len(m.group(0))
            txt = m.group(0).rstrip('dDfFlL')
            return vnum(float(txt) if ('.' in txt or 'e' in txt.lower()) else int(txt))
        m = re.match(r'[A-Za-z_$][\w$]*', self.s[self.i:])
        if not m:
            raise InterpError('看不懂的记号 %r（%r）' % (self.rest()[:40], self.s[:80]))
        name = m.group(0)
        self.i += len(name)
        if name == 'new':
            return self.parse_new(env)
        if name == 'true':
            return vbool(True)
        if name == 'false':
            return vbool(False)
        if name == 'null':
            return V('null')
        if name == 'this':
            return env.get('__this__', V('null'))
        self.skip_ws()
        if self.peek() == '(':
            self._callname = name
            return V('pending_call', name=name)
        if name in env:
            return env[name]
        if name in self.it.classes:
            return vclass(name)
        if name in ('Math', 'Double', 'Integer', 'List', 'File', 'String'):
            return vclass(name)
        # 同一份命令类里的静态常量（SPAWN_COUNT 这类），先查表
        own = STATIC_FIELDS.get((self.it.current_cls, name))
        if own is not None:
            return own
        # 全限定名（com.isgk.…）从包根开始，按类名一路取下去
        if name in ('com', 'net', 'org', 'java'):
            return vclass(name)
        # 未加载但一定是类名（大写开头）的引用，比如 ImageUtil / VideoUtil
        if name[0].isupper():
            return vclass(name)
        # 剩下的基本是类字段（buildContext）、lambda 形参或我们没跟踪的局部量。
        # 它们只会被当作"原样传下去的东西"，不需要取值。
        return V('opaque', name=name)

    def parse_new(self, env):
        self.skip_ws()
        m = re.match(r'[A-Za-z_$][\w$]*', self.s[self.i:])
        if not m:
            raise InterpError('new 后面不是类名')
        cls = m.group(0)
        self.i += len(cls)
        self.skip_ws()
        # 菱形：`new ArrayList<>()`
        if self.peek() == '<':
            end = match_bracket(self.s, self.i)
            self.i = end + 1
            self.skip_ws()
        args = self.parse_args(env) if self.peek() == '(' else []
        if cls in ('ArrayList', 'LinkedList'):
            return V('list', items=[])
        if cls == 'EnumArgumentType':
            return V('enumtype', error=args[0].v, choices=[c.v for c in args[1].items])
        return V('inst', cls=cls, fields={'buildContext': args[0]} if args else {})

    def get_attr(self, v, name):
        if v.t == 'class':
            hit = STATIC_FIELDS.get((v.name, name)) or STATIC_FIELDS.get((v.name.split('.')[-1], name))
            if hit is not None:
                return hit
            if v.name == 'Double' and name == 'MAX_VALUE':
                return vnum(sys.float_info.max)
            if v.name == 'Double' and name == 'MIN_VALUE':
                return vnum(5e-324)
            if v.name == 'Integer' and name == 'MAX_VALUE':
                return vnum(2147483647)
            if v.name == 'Integer' and name == 'MIN_VALUE':
                return vnum(-2147483648)
            # 嵌套类或静态成员：`DefaultedArgumentType.DoubleArg` 这类后续还要取方法，
            # 必须留在可调用的类名形态里，不能退化成普通字段。
            return vclass(v.name + '.' + name)
        if v.t == 'inst':
            if name in v.fields:
                return v.fields[name]
            # 命令类上还有构造器没收进来的字段（Extract 只认识我们显式传的实参），
            # 取不到时当作不透明值继续往下传，交给真正关心它的人决定要不要。
            return V('opaque', name=name)
        raise InterpError('取不到属性 %s.%s' % (v, name))

    def dispatch(self, recv, name, args):
        if recv is not None and recv.t == 'pending_call':
            return self.it.call_user('ParticleLabCommand', recv.name, args)
        if recv is None:
            raise InterpError('内部错误：无接收者的调用 %s' % name)

        if recv.t == 'builder':
            if name == 'then':
                child = args[0]
                if child.t != 'builder':
                    raise InterpError('.then() 收到非 builder: %r' % (child,))
                recv.children.append(clone_builder(child))
                return recv
            if name == 'executes':
                recv.executes = True
                return recv
            if name == 'requires':
                return recv
            if name == 'build':
                # Brigadier 的 build() 只是把 builder 冻结成节点树；这里把同一个 builder
                # 包成 node/tree 以便 `for (… : root.build().getChildren())` 能跑。
                return V('tree', node=recv)
            raise InterpError('builder 上不支持的方法 .%s()' % name)

        if recv.t == 'class':
            cls = recv.name
            # 1.21.4 的 Fabric 把 ClientCommands 改名成 ClientCommandManager
            # （26.3 叫 ClientCommands）。两个名字都认，才能同一份提取器跑两条线。
            if cls in ('ClientCommands', 'ClientCommandManager'):
                if name == 'literal':
                    return vbuilder('literal', args[0].v)
                if name == 'argument':
                    t = args[1]
                    if args[0].t != 'str':
                        raise InterpError('argument 的名字不是字符串: %r' % (args[0],))
                    if t.t == 'enumtype':
                        # EnumArgumentType.<名字>() 直接返回选项表，不在 TYPE_FACTORIES 里
                        return vbuilder('argument', args[0].v,
                                        type_={'kind': 'enum', 'choices': t.choices, 'error': t.error})
                    if t.t != 'type':
                        raise InterpError('argument 的类型不是描述符: %r' % (t,))
                    return vbuilder('argument', args[0].v, type_=t.desc)
                raise InterpError('%s 上不支持 .%s()' % (cls, name))
            if cls == 'DefaultedArgumentType.DoubleArg' and name == 'of':
                return V('type', desc={'kind': 'double',
                                       'min': num(args[0]), 'max': num(args[1]), 'def': num(args[2])})
            if cls == 'DefaultedArgumentType.IntArg' and name == 'of':
                return V('type', desc={'kind': 'integer',
                                       'min': num(args[0]), 'max': num(args[1]), 'def': num(args[2])})
            if cls == 'List' and name == 'of':
                return V('list', items=args)
            got = STATIC_GETTERS.get((cls.split('.')[-1], name))
            if got is not None:
                return got
            key = (cls, name)
            if key in TYPE_FACTORIES:
                kind = TYPE_FACTORIES[key]
                if kind in ('flip', 'groupchange'):
                    # 去 EnumArgumentType 里跑一遍 flip()/groupChangeType()，拿到真实选项表
                    e = self.it.call_user('EnumArgumentType', name, [])
                    return V('type', desc={'kind': kind, 'choices': list(e.choices)})
                return V('type', desc={'kind': kind})
            if cls in self.it.classes:
                return self.it.call_user(cls, name, args)
            raise InterpError('%s.%s() 没有对应实现（类未加载）' % (cls, name))

        if recv.t == 'list':
            if name == 'add':
                recv.items.append(args[0])
                return vbool(True)
            if name == 'isEmpty':
                return vbool(not recv.items)
            if name == 'size':
                return vnum(len(recv.items))
            raise InterpError('List 上不支持 .%s()' % name)

        if recv.t == 'tree':
            if name == 'getChildren':
                return V('list', items=[V('node', name=ch.name, node=ch, kind=ch.kind)
                                        for ch in recv.node.children])
            raise InterpError('节点树上不支持 .%s()' % name)

        if recv.t == 'node':
            if name == 'getName':
                return vstr(recv.name)
            raise InterpError('节点上不支持 .%s()' % name)

        if recv.t == 'str':
            if name == 'equals':
                return vbool(args[0].t == 'str' and args[0].v == recv.v)
            if name == 'equalsIgnoreCase':
                return vbool(args[0].t == 'str' and args[0].v.lower() == recv.v.lower())
            if name == 'isEmpty':
                return vbool(recv.v == '')
            if name == 'length':
                return vnum(len(recv.v))
            raise InterpError('字符串上不支持 .%s()' % name)

        if recv.t == 'inst':
            return self.it.call_user(recv.cls, name, args, recv=recv)

        raise InterpError('%s 上不支持 .%s()' % (recv, name))


def num(v):
    if v.t != 'num':
        raise InterpError('期望数字，实得 %r' % (v,))
    return v.v


# ---------------------------------------------------------------------------
# 序列化：builder 树 → branches
# ---------------------------------------------------------------------------

def collect(node, path, args, out):
    if node.kind == 'literal':
        p = path + [node.name]
        if node.executes:
            out.append((p, args))
        for ch in node.children:
            collect(ch, p, args, out)
        return
    a = {'name': node.name, 'type': node.type, 'executes': node.executes}
    newargs = args + [a]
    if not node.children:
        out.append((path, newargs))
        return
    for ch in node.children:
        collect(ch, path, newargs, out)


def dump_tree(node, depth=0):
    pad = '  ' * depth
    if node.kind == 'literal':
        print('%s%s%s' % (pad, node.name, ' *' if node.executes else ''))
    else:
        print('%s<%s: %s>%s' % (pad, node.name, node.type['kind'], ' *' if node.executes else ''))
    for ch in node.children:
        dump_tree(ch, depth + 1)


def main():
    classes = load_classes()
    load_static_fields()
    it = Interp(classes)
    root = it.call_user('ParticleLabCommand', 'build', [])
    if root is None or root.t != 'builder' or root.kind != 'literal':
        raise SystemExit('build() 没返回字面量根节点：%r' % (root,))

    branches = []
    collect(root, [], [], branches)

    data = {
        'generatedFrom': 'mod/src/client/java/com/isgk/pc/client/{command,arg}',
        'root': root.name,
        'branches': [{'path': p, 'args': a} for p, a in branches],
    }

    if '--dump' in sys.argv:
        dump_tree(root)
        print()
        for p, a in branches:
            print(' '.join(p), '::', ' '.join('%s:%s%s' % (x['name'], x['type']['kind'], '*' if x['executes'] else '')
                                              for x in a))

    text = json.dumps(data, ensure_ascii=False, indent=1) + '\n'
    nargs = sum(len(a) for _, a in branches)

    if '--check' in sys.argv:
        # 只比对、不写盘：给「命令表是不是还跟源码对得上」当一道关。
        try:
            with open(OUT, encoding='utf-8') as f:
                committed = f.read()
        except FileNotFoundError:
            print('命令表不存在：%s（先跑一次 python tools/extract_cmd_spec.py）' % OUT)
            raise SystemExit(1)
        if committed != text:
            print('命令表与源码不一致：%s 需要重新生成（python tools/extract_cmd_spec.py）' % OUT)
            raise SystemExit(1)
        print('命令表与源码一致：%d 条分支 / %d 个参数' % (len(branches), nargs))
        return

    # newline='\n' 是必须的：Windows 文本模式默认把 \n 翻成 \r\n，
    # 而仓库里这份文件按 .gitattributes 统一存 LF —— 不写死的话每跑一次提取器
    # 工作区就脏一次，spec_sync 那道关会变成「每次都得重新 add」。
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)

    print('提取完成：%d 条分支 / %d 个参数 → %s' % (len(branches), nargs, OUT))


if __name__ == '__main__':
    main()

#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""从反编译的 colorBlock 源码里机械提取 particleex 指令树，输出 src/command/spec.generated.json。

为什么要有这个脚本，而不是手写一份指令表：
    手写的指令表会在模组升级时悄悄过期，而且没人会记得去改。让脚本源码里抠出来，
    升级时重跑一次、看 git diff，就知道模组到底改了什么。

它做的是真的语法分析（不是正则扁平扫描）：
    把 register(...) 里的 builder 链当成表达式解析——
        class_2170.method_9247((String)"normal")        → 字面量节点
        class_2170.method_9244((String)"name", <类型>)  → 必选参数节点
        X.then(Y)                                      → Y 是 X 的子节点
        X.executes(...)                                → X 可作为终点
        ((SomeBuilder)X)                               → 强制类型转换，剥掉
        ParameterCommand.getStart(X)                   → 展开 helper
    展开 helper 靠解析它自己的 return 语句，把形参当占位符；调用点按形参类型
    （ArgumentBuilder 的还是 String[]/Command 的）决定「解析成子树」还是「原样代入」。

这样做的必要性：八个 parameter 变体里，rgb 开头的四个**不接受 color 参数**，
扁平扫描分不出来，只能靠真解析。

已知局限（写出来，免得被当成完整真相）：
    1. 只理解这几种 builder 构造形态；遇到别的方法链会抛异常而不是静默跳过。
    2. 不解析 requires(...) 的权限等级（只在 root 上记录 has_requires）。
    3. 不解析 executes 回调里的默认值——默认值已经在参数类型的 typeExpr 里
       （SuggestDoubleArgumentType.doubleArg(min, max, default)），由 JS 侧解析。
"""

import io
import json
import os
import re
import sys

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

SRC = 'E:/Minecraft-Particle/_research/decomp/full/com/isgk/exparticle/command'
OUT = 'E:/Minecraft-Particle/src/command/spec.generated.json'

TARGETS = [
    ('ParticleExCommand.java', 'root'),
    ('particleex/FunctionListCommand.java', 'functionlist'),
    ('particleex/ClearParticleCommand.java', 'clearparticle'),
    ('particleex/ClearCacheCommand.java', 'clearcache'),
    ('particleex/NormalCommand.java', 'normal'),
    ('particleex/ConditionalCommand.java', 'conditional'),
    ('particleex/ParameterCommand.java', 'parameter'),
    ('particleex/ImageCommand.java', 'image'),
    ('particleex/ImageMatrixCommand.java', 'imageMatrix'),
    ('particleex/GroupCommand.java', 'group'),
]


# ---------------------------------------------------------------- 基础工具

def skip_ws(s, i):
    while i < len(s) and s[i] in ' \t\r\n':
        i += 1
    return i


def match_paren(s, i):
    """s[i] 是 '(' 或 '{'，返回配对右括号的下标。跳过字符串字面量里的括号。"""
    depth = 0
    while i < len(s):
        c = s[i]
        if c == '"' or c == "'":
            q = c
            i += 1
            while i < len(s):
                if s[i] == '\\':
                    i += 2
                    continue
                if s[i] == q:
                    break
                i += 1
            i += 1
            continue
        if c in '({' :
            depth += 1
        elif c in ')}':
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError('unbalanced paren')


def find_stmt_end(s, start):
    """返回 start 之后第一个「真正的」语句结束分号位置（跳过字符串与括号里的分号）。

    这里不能简单用 s.index(';')：`new String[]{"null", "\\"x=t;y=t^2\\""}` 里的分号
    在字符串内部，`ParameterCommand` 的第一个裸 `;` 就落在补全建议的字面量里。
    """
    depth, i = 0, start
    while i < len(s):
        c = s[i]
        if c == '"' or c == "'":
            q = c
            i += 1
            while i < len(s):
                if s[i] == '\\':
                    i += 2
                    continue
                if s[i] == q:
                    break
                i += 1
            i += 1
            continue
        if c in '({[':
            depth += 1
        elif c in ')}]':
            depth -= 1
        elif c == ';' and depth == 0:
            return i
        i += 1
    return len(s)


def split_top_commas(s):
    """按顶层逗号切分（忽略括号、字符串与 Java 泛型里的逗号）。

    泛型的处理是有意的窄口径：只有当 `<` 紧跟在标识符后面、且后面是标识符字符或 `?`
    时才计入尖括号深度。这样 `ArgumentBuilder<class_2168, ?>` 不会被切开，而表达式里的
    `a<b` 也不会被误当成泛型（本文件里没有这种写法，但 helper 实参里将来可能有）。
    `->` 里的 `>` 明确跳过。
    """
    parts, depth, angle, start, i = [], 0, 0, 0, 0
    while i < len(s):
        c = s[i]
        if c == '"' or c == "'":
            q = c
            i += 1
            while i < len(s):
                if s[i] == '\\':
                    i += 2
                    continue
                if s[i] == q:
                    break
                i += 1
            i += 1
            continue
        if c == '-' and i + 1 < len(s) and s[i + 1] == '>':
            i += 2
            continue
        if c == '<' and i > 0 and re.match(r'[\w$.]', s[i - 1]) \
                and i + 1 < len(s) and re.match(r'[\w$?.]', s[i + 1]):
            angle += 1
        elif c == '>' and angle > 0:
            angle -= 1
        elif c in '({[':
            depth += 1
        elif c in ')}]':
            depth -= 1
        elif c == ',' and depth == 0 and angle == 0:
            parts.append(s[start:i])
            start = i + 1
        i += 1
    parts.append(s[start:])
    return parts


def unescape_java_string(lit):
    """把 Java 字符串字面量的内容还原成真实文本（只处理反斜杠 + 引号）。"""
    out, i = [], 0
    while i < len(lit):
        if lit[i] == '\\' and i + 1 < len(lit):
            out.append(lit[i + 1])
            i += 2
        else:
            out.append(lit[i])
            i += 1
    return ''.join(out)


INTERESTING = ('class_2170.method_9247', 'class_2170.method_9244')

# Java 的强制类型转换前缀：`(LiteralArgumentBuilder)` 或 `(LiteralArgumentBuilder<class_2168>)`。
# 反编译产物里这两种都出现，而且嵌套成 `((X)x).then(...)`，所以必须先剥掉再解析。
CAST_HEAD = re.compile(r'\(([A-Za-z_][\w.]*(?:<[^()]*>)?)\)')


# ---------------------------------------------------------------- 节点结构

class Node:
    def __init__(self, kind, name=None, type_expr=None):
        self.kind = kind            # 'root' | 'literal' | 'arg' | 'placeholder'
        self.name = name
        self.type_expr = type_expr
        self.executes = False
        self.children = []

    def to_json(self):
        if self.kind == 'placeholder':
            raise ValueError('unexpanded placeholder: %s' % self.name)
        d = {'kind': self.kind, 'name': self.name}
        if self.type_expr is not None:
            d['typeExpr'] = self.type_expr
        d['executes'] = self.executes
        d['children'] = [c.to_json() for c in self.children]
        return d

    def clone(self):
        n = Node(self.kind, self.name, self.type_expr)
        n.executes = self.executes
        n.children = [c.clone() for c in self.children]
        return n


# ---------------------------------------------------------------- 表达式解析

class Parser:
    def __init__(self, text, helpers, arrays):
        self.s = text
        self.helpers = helpers        # name -> {'params': [(name, type)], 'body': str}
        self.arrays = arrays          # 占位符名 -> 原始文本（用于 String[] 参数）

    # -- 入口 --
    def parse_at(self, i):
        """解析 s[i:] 处的一个 builder 表达式，返回 (node, 结束下标)。"""
        i = skip_ws(self.s, i)

        # 强制类型转换：(SomeBuilder)expr / (SomeBuilder<Generic>)expr
        m = CAST_HEAD.match(self.s, i)
        if m and not self.s.startswith('(String)', i):
            inner, j = self.parse_at(m.end())
            return inner, j

        # 括号包裹的整体，外层可能还带后缀
        if self.s[i] == '(':
            close = match_paren(self.s, i)
            inner, _ = self.parse_at(i + 1)
            return self.parse_suffix(inner, close + 1)

        node, i = self.parse_primary(i)
        return self.parse_suffix(node, i)

    # -- 后缀链：.then(...) / .executes(...) --
    def parse_suffix(self, node, i):
        while True:
            i = skip_ws(self.s, i)
            if self.s.startswith('.then(', i):
                arg_start = i + len('.then(')
                child, j = self.parse_at(arg_start)
                j = skip_ws(self.s, j)
                if j >= len(self.s) or self.s[j] != ')':
                    raise ValueError('expected ) closing then at %d' % j)
                node.children.append(child)
                i = j + 1
                continue
            if self.s.startswith('.executes(', i):
                node.executes = True
                i = match_paren(self.s, i + len('.executes')) + 1
                continue
            if self.s.startswith('.requires(', i):
                node.executes = False
                i = match_paren(self.s, i + len('.requires')) + 1
                continue
            return node, i

    # -- 主表达式：字面量 / 参数 / helper 调用 / 占位符 --
    def parse_primary(self, i):
        i = skip_ws(self.s, i)

        # 字面量：class_2170.method_9247((String)"xxx")
        m = re.match(r'class_2170\.method_9247\(\(String\)"((?:[^"\\]|\\.)*)"\)', self.s[i:])
        if m:
            return Node('literal', name=unescape_java_string(m.group(1))), i + m.end()

        # 参数：class_2170.method_9244((String)"xxx", <类型表达式>)
        m = re.match(r'class_2170\.method_9244\(\(String\)"((?:[^"\\]|\\.)*)"\s*,\s*', self.s[i:])
        if m:
            # method_9244 的左括号是 `class_2170.method_9244` 之后第一个 '('
            open_idx = self.s.index('(', i)
            close = match_paren(self.s, open_idx)
            head = self.s[i + m.end():close]
            # 中间可能还有 `(ArgumentType)` 之类的强转前缀，剥掉
            head = re.sub(r'^\([A-Za-z_][\w.<>?, \[\]]*\)\s*', '', head.strip())
            return Node('arg', name=unescape_java_string(m.group(1)), type_expr=' '.join(head.split())), close + 1

        # helper 调用：<Class>.getXxx(args...)
        m = re.match(r'([A-Za-z_]\w*)\.(\w+)\(', self.s[i:])
        if m and m.group(2) in self.helpers:
            open_idx = i + m.end() - 1
            close = match_paren(self.s, open_idx)
            return self.expand_helper(m.group(2), self.s[open_idx + 1:close]), close + 1

        # 裸标识符：形参占位符 / rootCommand
        m = re.match(r'([A-Za-z_]\w*)', self.s[i:])
        if m:
            name = m.group(1)
            if name == 'rootCommand':
                return Node('root'), i + m.end()
            return Node('placeholder', name=name), i + m.end()

        raise ValueError('unrecognised expression at %d: %r' % (i, self.s[i:i + 60]))

    # -- 展开 helper --
    def expand_helper(self, helper_name, args_text):
        helper = self.helpers[helper_name]
        args = split_top_commas(args_text)

        # 先把形参按类型分成「要解析成子树」和「原样代入」两类
        bindings = {}
        for (pname, ptype), raw in zip(helper['params'], args):
            if 'ArgumentBuilder' in ptype:
                sub = Parser(raw, self.helpers, self.arrays)
                node, _ = sub.parse_at(0)
                bindings[pname] = ('node', node)
            elif 'String[]' in ptype:
                bindings[pname] = ('text', raw.strip())
            else:
                bindings[pname] = ('text', raw.strip())

        sub = Parser(helper['body'], {}, {k: v[1] for k, v in bindings.items() if v[0] == 'text'})
        node, _ = sub.parse_at(0)
        out = self.substitute(node, bindings)
        # helper 形参里传进来的 `String[] {...}`（补全建议）原样是文本，
        # 参数类型表达式里引用了它（`SuggestArgumentType.argument(..., suggests)`），
        # 这里把实参补进去，否则生成文件里留下一个无解的名字。
        self.fill_type_exprs(out, {k: v[1] for k, v in bindings.items() if v[0] == 'text'})
        return out

    def substitute(self, node, bindings):
        if node.kind == 'placeholder':
            kind, val = bindings[node.name]
            if kind != 'node':
                raise ValueError('placeholder %s used as a builder but bound to text' % node.name)
            return val.clone()
        out = node.clone()
        new_children = []
        for c in out.children:
            new_children.append(self.substitute(c, bindings))
        out.children = new_children
        return out

    # 参数类型表达式里的占位符替换（例如 SuggestArgumentType.argument(..., suggests)）
    def fill_type_exprs(self, node, bindings):
        if node.type_expr and re.search(r'\b(' + '|'.join(map(re.escape, bindings)) + r')\b', node.type_expr):
            for k, v in bindings.items():
                node.type_expr = re.sub(r'\b%s\b' % re.escape(k), v, node.type_expr)
        for c in node.children:
            self.fill_type_exprs(c, bindings)


# ---------------------------------------------------------------- 文件级解析

def extract_helpers(src, parser_cls):
    """抽出 `private static ... getXxx(参数) { return EXPR; }` 形状的 helper。"""
    helpers = {}
    for m in re.finditer(r'private static [\w<>,? ]+?(\w+)\(([^)]*)\)\s*\{\s*return ', src):
        name, params_text = m.group(1), m.group(2)
        body_start = m.end()
        ret_end = match_paren(src, body_start - 1) if src[body_start - 1] == '(' else None
        # 用分号结束位置定位 return 表达式（这些 helper 都是单条 return）
        semi = body_start
        depth = 0
        while semi < len(src):
            c = src[semi]
            if c in '({[':
                depth += 1
            elif c in ')}]':
                if depth == 0:
                    break
                depth -= 1
            elif c == ';' and depth == 0:
                break
            semi += 1
        body = src[body_start:semi]
        params = []
        if params_text.strip():
            for p in split_top_commas(params_text):
                p = p.strip()
                p = re.sub(r'^final\s+', '', p)
                mm = re.match(r'(.+?)\s+(\w+)$', p)
                if not mm:
                    raise ValueError('bad param: %r' % p)
                params.append((mm.group(2), mm.group(1)))
        helpers[name] = {'params': params, 'body': body}
    return helpers


def flatten(node):
    """把树展开成「必选参数链」，供 JS 侧做规格对照（不含可选分支）。"""
    args = []
    cur = node
    while cur is not None:
        args.append({
            'name': cur.name,
            'typeExpr': cur.type_expr,
            'executes': cur.executes,
        })
        cur = cur.children[0] if len(cur.children) == 1 else None
    return args


def main():
    out = {}
    for fname, key in TARGETS:
        path = os.path.join(SRC, fname)
        src = io.open(path, encoding='utf-8').read()
        helpers = extract_helpers(src, Parser)

        m = re.search(r'public static void register\(([^)]*)\)\s*\{', src)
        if not m:
            raise ValueError('register() not found in ' + fname)
        pname = m.group(1).split()[-1]
        body_start = m.end()
        body_end = match_paren(src, body_start - 1)
        body = src[body_start:body_end]

        # register 体有两种写法：
        #   根类：先 `LiteralArgumentBuilder rootCommand = <expr>;` 再若干 register 调用
        #   子类：一整条 `rootCommand.then(...).then(...);`
        expr = body
        m_assign = re.search(r'LiteralArgumentBuilder\s+\w+\s*=\s*', expr)
        if m_assign:
            expr = expr[m_assign.end():]
            expr = expr[:find_stmt_end(expr, 0)]
        elif 'dispatcher.register(' in expr:
            expr = expr[:expr.index('dispatcher.register(')]
            expr = expr[:find_stmt_end(expr, 0)]
        else:
            expr = expr[:find_stmt_end(expr, 0)]
        expr = expr.strip()
        while expr.startswith(';'):
            expr = expr[1:].strip()
        # 去掉外层多余的括号
        while expr.startswith('(') and match_paren(expr, 0) == len(expr) - 1:
            expr = expr[1:-1].strip()

        p = Parser(expr, helpers, {})
        node, _ = p.parse_at(0)

        literals = [c.name for c in node.children if c.kind == 'literal']
        entries = []
        for child in node.children:
            if child.kind != 'literal':
                raise ValueError('root child is not a literal: %r' % child.kind)
            entries.append({
                'literal': child.name,
                'executes': child.executes,
                'args': flatten_chain(child),
            })
        out[key] = {
            'hasRequires': 'requires(' in body,
            'literals': literals,
            'entries': entries,
        }
        def fmt_arg(a):
            if 'literal' in a:
                return '<%s>%s' % (a['literal'], '' if a['executes'] else '*')
            return a['name'] + ('' if a['executes'] else '*')

        print('%-12s %s' % (key, ', '.join(
            '%s[%s]' % (e['literal'], ','.join(fmt_arg(a) for a in e['args']))
            for e in entries)))

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    io.open(OUT, 'w', encoding='utf-8', newline='\n').write(
        json.dumps(out, ensure_ascii=False, indent=2) + '\n')
    print('\nwrote', OUT)


def flatten_chain(lit_node):
    """一个字面量节点下面可能挂多个参数子节点（then 链），也可能是多个分支。"""
    args = []

    def walk(node):
        if node.kind == 'arg':
            args.append({'name': node.name, 'typeExpr': node.type_expr, 'executes': node.executes})
            for c in node.children:
                walk(c)
        elif node.kind == 'literal':
            # 嵌套字面量（如 group 的 remove/change）作为独立分支处理
            args.append({'literal': node.name, 'executes': node.executes})
            for c in node.children:
                walk(c)
        else:
            raise ValueError('unexpected node %r' % node.kind)

    for c in lit_node.children:
        walk(c)
    return args


if __name__ == '__main__':
    main()

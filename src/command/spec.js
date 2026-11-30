// 指令规格表：把 `spec.generated.json` 升格成运行时可直接用的描述符。
//
// 生成文件由 `tools/extract_cmd_spec.py` 产出，它的来源是**自家模组**的命令源码
// （`mod/src/client/java/com/isgk/pc/client/command/*.java`）。提取器不是正则扫描，
// 而是一个受限 Java 解释器：它真的把 `ParticleLabCommand.build()` 执行一遍，所以
// 局部变量自底向上串链、`if (tick)` 改变树形这些写法都能忠实地反映出来。
//
// 因此这里**没有任何手工维护的指令知识**——有哪些子命令、参数名、参数顺序、默认值、
// 可执行位、枚举选项，全部来自生成文件。模组改了命令，重跑提取器即可，这个文件不用动。
//
// 生成文件结构：
//   { generatedFrom, root, branches: [ { path: [...], args: [ {name, type:{kind,...}, executes} ] } ] }
// 一条 branch = 一个最长字面量路径。参数的类型描述符已经是结构化的，不需要再解析 Java 表达式。

import GEN from './spec.generated.json' with { type: 'json' };

export const ROOT = GEN.root;

/** 把生成文件里的一条分支补齐 required / minArgs / maxArgs。 */
function finalize(branch) {
  const args = branch.args.map((a) => ({ ...a }));
  // Brigadier 的链式 then 里，只有挂了 executes 的节点才是可停止点，之前的全是必填。
  let seenExecutable = false;
  for (const a of args) {
    a.required = !seenExecutable;
    if (a.executes) seenExecutable = true;
  }
  return {
    path: branch.path.slice(),
    args,
    minArgs: args.filter((a) => a.required).length,
    maxArgs: args.length,
    baseExecutes: args.length === 0 || args[args.length - 1].executes === true,
  };
}

export const COMMANDS = GEN.branches.map(finalize);

/** 列出所有子命令路径（调试 / 文档用）。 */
export function allPaths() {
  return COMMANDS.map((c) => c.path.join(' '));
}

/** 按字面量前缀找分支（路径完全相等）。 */
export function candidatesAfterPrefix(prefix) {
  return COMMANDS.filter((c) => {
    if (c.path.length !== prefix.length) return false;
    for (let i = 0; i < prefix.length; i++) if (c.path[i] !== prefix[i]) return false;
    return true;
  });
}

export function branchByPath(path) {
  const list = candidatesAfterPrefix(path);
  if (list.length !== 1) {
    throw new Error(`路径 ${path.join(' ')} 命中 ${list.length} 个分支`);
  }
  return list[0];
}

// ---------------------------------------------------------------------------
// 字面量 trie（parser 用它做最长字面量匹配）
// ---------------------------------------------------------------------------
//
// `particlex group` 本身不是命令，它下面还挂着 remove / change 两条子分支。
// 光用「路径等长比较」分不出该停在哪一层，所以按字面量建树边走边匹配。

export function buildTrie() {
  const root = { children: new Map(), branch: null, branches: [] };
  for (const c of COMMANDS) {
    let n = root;
    for (const lit of c.path) {
      let child = n.children.get(lit);
      if (!child) {
        child = { children: new Map(), branch: null, branches: [] };
        n.children.set(lit, child);
      }
      n = child;
    }
    // 同一个字面量路径可以有多条分支：`particlex cap`（可执行、无参）与
    // `particlex cap <n>`（带一个参数）在 Brigadier 里是「同一节点的 executes + 子参数」。
    // 所以这里都留着，解析时按「能吃掉多少 token」挑一条。
    n.branches.push(c);
    if (!n.branch || c.minArgs < n.branch.minArgs) n.branch = c;
  }
  return root;
}

export const TRIE = buildTrie();

/**
 * 某个前缀之后还能接哪些字面量（给补全用）。
 * 返回 `{ literals: string[], branch: 该层的分支或 null }`。
 */
export function completions(prefix) {
  let n = TRIE.children.get(ROOT);
  for (const lit of prefix) {
    if (!n) break;
    n = n.children.get(lit);
  }
  if (!n) return { literals: [], branch: null };
  return { literals: [...n.children.keys()], branch: n.branch };
}

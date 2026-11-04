# colorBlock 粒子生成器调研报告

调研日期：2026-11-04　工作目录：`E:\Minecraft-Particle`
素材：`_research/`（网页存档、解包 jar、案例数据）

---

## 0. 一句话结论

colorBlock **不是独立软件**，而是「Java 版 Minecraft 粒子特效模组 ExParticle」+「网页版指令生成器」两件东西的组合：
模组负责在游戏里执行数学表达式，网页只负责把表达式拼成指令字符串。模组至今仍可下载，网页生成器仍在线，
但原作者的 GitHub、mcbbs 原帖、在线预览器 `viewer.clbk.top` 都已消失。

---

## 1. 身份与出处

| 项目 | 内容 |
| --- | --- |
| 发行名 | colorBlock（色块） |
| 模组内部 id / name | `exparticle` / **ExParticle**（`fabric.mod.json`） |
| 原包名 | `com.isgk.colorblock`（Forge 1.12.2 版）→ `com.isgk.exparticle`（Fabric 1.16.5 版） |
| 作者 | `Is_GK`（B 站 **Minecraft_OCEAN**，space.bilibili.com/693976733） |
| 许可 | CC0-1.0（jar 内声明） |
| 最早原型 | GitHub `IslenautsGK/ColorBlock`，创建并停更于 **2019-11-26**，★12 |
| 已死链接 | `github.com/Islenauts_GK/ExParticle`（404）、`mcbbs.net/thread-917845`（域名已无法解析）、`viewer.clbk.top`（无 A 记录）、`colorblock.neocities.org`（旧站，仍在线但功能陈旧） |
| 现役站点 | **https://mc.ecylt.top/**（"MC 指令生成器 \| OCEAN"，三入口：指令生成器 / 教程 / 资源） |

模组自述（教程页原文）：
> colorBlock（色块）是 Java版 Minecraft 的粒子特效制作模组，它允许玩家通过命令方块自定义的各种数学函数，
> 同时可以让一些抽象难懂的函数可视化，使其变得更加生动有趣。具备直角坐标、极坐标、条件打印、图像打印等功能。

中文百科 mcmod.cn 没有收录它（搜 "colorblock" 只出 Modernxl 模组里的彩色方块），这是网上搜不到的主因。

---

## 2. 还能不能下载

**能，全部实测 HTTP 200 可直接下载**（下载页要靠 JS 渲染，直连 HTTP 拿不到链接）。

| 文件 | 地址 | 大小 |
| --- | --- | --- |
| 1.16.5 Fabric | `https://mc.ecylt.top/pages/resource/demos/download/file/mods/colorBlock-1.16.5%20fabric.jar` | 142 871 B |
| 1.12.2 Forge | `https://mc.ecylt.top/pages/resource/demos/download/file/mods/colorBlock-1.12.2%20forge.jar` | 217 049 B |
| 教程数据包模板 | `https://mc.ecylt.top/pages/tutorial/files/pack.zip` | 132 477 B |

注意两点：
- 站点对无 UA 的请求返回 **403**，脚本下载要带浏览器 UA；浏览器正常。
- 下载页同时提供 5 个光影（BSL、Complementary、SEUS DAZZLING、墨染桜粉、SEUS v11）与 replaymod 链接。

**现代续作**（同一血脉，推荐给新版本玩家）：
- `hackermdch/ExParticle` — Modrinth project id `9G1SNME0`，1.21.1 **NeoForge**，LGPL-3.0，
  版本 1.0.0 → 1.5.2，最新 `exparticle-1.5.2.jar` 306 903 B，累计下载 2389。指令前缀改 `/particlex`，子命令改小写连字符。
- `Hi-Jiajun/ExParticle-Fabric` — 1.21.10 非官方 Fabric 移植（2026-09）。
- `ATCrock/flashEXparticle` — 描述写 "colorblock 1165 pro"，无代码。

---

## 3. 粒子效果做什么（案例库）

指令生成器页分两个顶层页签：「colorblock 粒子」与「傅里叶级数」。
粒子库内置 **70 种** Java 版粒子（`ambient_entity_effect` 药水 → `witch` 等，带中文名），
模式六项：`origin` 原版 / `normal` 随机 / `parameter` 直角坐标 / `polarparameter` 极坐标 / `conditional` 条件 / `image` 图像打印，
版本仅 `1.16.5` 与 `1.12.2`。

官网「资源 → 案例」共 **18 条**成型作品 + 1 组「地狱之眼」三段式连招（开场×4 / 持续×4 / 收场=`clearparticle`），
作者为 OCEAN、Junior_Mo、故知。代表案例：

| 名称 | 模式 | 表达式核心 |
| --- | --- | --- |
| 正方体 | conditional | `(abs(y)==0.5&!(abs(z)<0.5))\|(abs(x)==0.5&(!(abs(z)<0.5)\|!(abs(y)<0.5)))` |
| 立体球 | polarparameter | `s1=t;s2=t/50;dis=t/10` |
| 锐角星型 | parameter | `a=5;u=floor(t/78.5)/25;v=t%157/25;x=a*(cos(u)*cos(v))^3;…;z=a*sin(v)^3` |
| 心形曲线 | polarparameter | `dis=t/5;s1=t/7;s2`（s2 不赋值，靠默认量） |
| 桃心 | parameter | `x=(16*pow(sin(t),3))/7;y=(13*cos(t)-5*cos(2*t)-2*cos(3*t)-cos(4*t))/7` |
| 七芒星 | parameter | `x=(0.07*sin(0.04*t+0.225)+-0.1*sin(-0.03*t+0.225))*50;…` |
| 螺旋 | parameter | `y=t/4;x=sin(t);z=cos(t)` |
| 金葵绽放 | polarparameter | `dis=(random()+2)/10` + 速度表达式 `i=0.8*0.7^t;(vx,vy,vz)=(x*i,y*i,z*i)` |
| 菊型球 | rgbapolarparameter | `s1,s2,dis=t*0.2,t*PI/3.1415926,5;cr,cg,cb=sin(t/7)/4+0.75,…` |

其它：旋转的球体、粒子缠绕、围圈、竖立的圆、散开的圆(循环)、粒子升华、V 字形、触手状、星星。
（案例数据里有两处站点自身笔误：`dis=tan(t*6)+5)` 多一个右括号、`(vx,,vz)` 少写 vy。）

---

## 4. 生成原理

### 4.1 使用层：一条指令 = 一个参数化曲线

指令骨架（1.16.5）：

```
/particleex [tick]<pattern> <粒子> <x y z> <r g b a> <vx vy vz> <begin> <end> "<表达式>" <step> <动画> <寿命> "<速度表达式>" <计算间隔> <组>
```

- `t` 是曲线自变量，从 `begin` 扫到 `end`，每步加 `step`，每步生成一个粒子 —— **所谓"曲线"其实是沿参数采样出的一串点**。
- 三种坐标系把 `t` 映射成位置：
  - `parameter`（直角）：直接给 `x,y,z`。
  - `polarparameter`（极坐标）：给 `dis`（极径）、`s1`（水平角）、`s2`（垂直角），模组内部转直角 `x=dis·cos(s2)·cos(s1); y=dis·sin(s2); z=dis·cos(s2)·sin(s1)`。
  - `conditional`（条件）：用布尔表达式筛空间点，六元组 `x,y,z,s1,s2,dis` 全可用，配 `rx,ry,rz` 定生成体范围。
- **`tick` 前缀 = 生长动画**：不加 `tick` 时整条曲线一次性生成；加了之后每个游戏刻推进 `step`，粒子数写在寿命参数位（20 tick = 1 秒）。
- **`rgba` 前缀 = 距离渐变**：`rgbatickparameter` 里表达式可写 `cr/cg/cb`，改变每一段**距离**路径的颜色。
- 速度表达式单独一组：`vx,vy,vz` 是速度分量，也能写 `cr/cg/cb` —— 那是改变每一段**时间**路径的颜色。
- 颜色是归一化值：游戏里 `[0,255]` 对应指令里 `[0,1]`（`R/255`）。且**颜色随光影变化**（官方自己举例：`1 1 1 1` 在 BSL v7.1.02.2 下显示为金黄色）。

### 4.2 表达式语言

- 自变量：`parameter` → `x,y,z`；`polarparameter` → `s1,s2,dis`；`conditional` → 六者全有；速度表达式 → `vx,vy,vz`。
- 运算符：逻辑 `& | !`，关系 `> < >= <= ==`，算术 `+ - * / ^ %`，赋值 `=`（可逗号多重赋值 `x,y,cr,cb=…`）。
- **支持矩阵**：`,,` 是换行分隔符，如旋转模板 `(vx,,vy,,vz)=(-sin(a),0,-cos(a),,0,1,0,,cos(a),0,-sin(a))*(x*2*sin(a),,0.1,,z*2*sin(a))`，底层是 `MatrixUtil.matMul`。这是它能做 3D 旋转的原因。
- 函数白名单即 Java `Math` 的方法：`sin cos tan asin acos atan toRadians toDegrees exp log log10 sqrt cbrt IEEEremainder ceil floor rint atan2 pow round random abs max min ulp signum sinh cosh tanh hypot expm1 log1p copySign getExponent nextAfter nextUp nextDown scalb powerOfTwoD` 等（游戏内 `/particleex functionlist` 可查）。生成器网页的函数表只列了 10 个，是文档简化。
- 版本差异：1.12.2 用驼峰粒子名（`endRod`）、多一个"亮度"参数、**表达式不加引号**；1.16.5 用下划线（`end_rod`）、要加引号。

### 4.3 图像模式

- 路径指向 `mod 同级目录 particleImages/` 下的文件名（含后缀），参数：比例 `[0,1]`、x/y/z 轴旋转、**DPB**（一格方块宽容纳的粒子数）、翻转（无/水平/垂直）。
- 实现是 `ImageUtil.readImage(String, double scale, boolean)`：`Map<File, Map<Double,BufferedImage>>` 双层缓存，按 `VALUE_INTERPOLATION_BILINEAR` 缩放后逐像素采样成点阵。
- 换图后必须 `/particleex clearcache`，否则读缓存。

### 4.4 模组实现层（读字节码得到，这是真正有意思的部分）

**它不是解释器，是运行时编译器。**

1. 指令进来后，`CodeGen.codeGenBlock(String)` 用 **ASM** 动态生成一个内部类 `com/isgk/exparticle/util/CodeGen$<name>`，方法签名 `invoke(ParticleStruct):int`，
   再通过 `ClassLoader.defineClass` 注入 JVM。每条表达式在**运行时被编译成真正的 JVM 字节码**，之后每个粒子、每 tick 都是原生方法调用。
2. 表达式前端是标准三段式：`Lexer`（带 `Lexer$Snapshot` 支持回溯）→ `Parser` → AST（`AssignExp / BinopExp / UnopExp / FunctionCallExp / NameExp / NameMatrixExp / MatrixExp / FloatExp / IntegerExp` …）→ `Optimize` 做常量折叠（`optimizeArithBinaryOp` / `optimizeLogicalAnd` / `optimizeLogicalOr`）。
3. 数据结构 `ParticleStruct` 是全部可变量的容器：`x,y,z`（当前位置）、`vx,vy,vz`、`dx,dy,dz`（相对生成中心）、`dis/ddis`、`s1/ds1`（水平角 `atan2(dz,dx)`）、`s2/ds2`（垂直角 `atan2(dy,hypot(dx,dz))`）、`t`、`cr,cg,cb,alpha`、`destory`。
4. 生成循环 `TickParticleTask.run()`：
   ```
   while (i < cpt && t <= end) {
       data.t = t;
       exe.invoke();                  // 跑编译好的字节码
       if (polar) { x=dis*cos(s2)*cos(s1); y=dis*sin(s2); z=dis*cos(s2)*sin(s1); }
       生成粒子;
       t += step;
   }
   ```
5. **运动是模组完全接管的**。`ParticleMixin`（Mixin 注入 `class_703` 即 `Particle`）新增 `exe/step/centerX-Y-Z/customMove/stop/moveT`；
   `customTick()` 的顺序是：先快照静息态 `x,y,z,vx,vy,vz` → 调原版 `method_3070()`(tick) → **把状态恢复回快照** → 跑 `customMove()`。
   也就是原版重力和阻力算完直接丢弃，位置完全由速度表达式决定。
   `customMove()` 每 tick 更新 `x/y/z/dis/s1/s2`、`t=moveT; moveT += step`，然后 `exe.invoke()` 算出下一帧速度。
   所以**"寿命"里粒子一直在飞，速度函数每 tick 被重新求值一次** —— 这是它能做湍流、旋转、绽放的原因。
6. 注入点：`ParticleManagerMixin` 用 `@Redirect` 把 `tickParticle` 里的 `Particle.tick()` 换成 `IParticle.customTick()`；
   再用 `@ModifyArg` 把 `EvictingQueue.create(n)` 的容量改成 `ConfigData.maxParticleCount`（否则原版会淘汰掉大量粒子）；
   `IParticleMixin` 用 `@Accessor` 暴露 `field_3874/3854/3871`(x,y,z)、`3852/3869/3850`(vx,vy,vz)、`3861/3842/3859/3841`(r,g,b,a)。
7. 配置 `config/exparticle.json`（Gson），含 `maxParticleCount`。清除/缓存走 fabric networking 发包（`NetworkIdentifiers` + `ClientNetworkHandler`，读 `class_2540`）。
8. 网页生成器**没有物理仿真**，只是一段字符串拼接：读表单 → 填默认值 → 拼成 `/particleex …`。真正的计算全在游戏里。

现代版 `hackermdch/ExParticle` 保留了 `CodeGen/Lexer/Parser/Optimize/MatrixUtil/ParticleStruct` 全套，
新增 `Expression$TernaryExp`（三元运算）、用户自定义函数 `/particlex functions`、全局变量、视频模式（需自装 JavaCV 到 `gamedir/javacv`）。

---

## 5. 上手清单

1. JRE 8 → PCL2 装 1.16.5 + Fabric + Fabric API（要光影再加 OptiFabric）。
2. 启动器 Java 选项指到 JRE 8。
3. jar 丢 `mods/`。
4. `/give @s command_block`，命令方块里粘贴生成器出的指令。
5. 常用子命令：`clearparticle`（清粒子）、`clearcache`（清图像缓存）、`functionlist`（函数表）。

速记：`/particleex parameter minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 -10.0 10.0 "x=t;y=t^2" 0.1 0 "vy=0.1" 1.0 null`

---

## 6. 来源

- 现役站点 / 生成器：<https://mc.ecylt.top/>
- 教程全文：<https://mc.ecylt.top/pages/tutorial/index.html>
- 案例库数据：<https://mc.ecylt.top/pages/resource/demos/examples/js/data.js>
- 旧站：<https://colorblock.neocities.org/>
- 原作者仓库（已停更 2019）：<https://github.com/IslenautsGK/ColorBlock>
- 现代续作：<https://github.com/hackermdch/ExParticle> / <https://modrinth.com/mod/exparticle>
- B 站：<https://space.bilibili.com/693976733>（BV1984y1s79M 教程一、BV1Ue4y137o7 教程二、BV1Mv4y1n7rL 生成器介绍、BV17P49zeERE 预览器、BV1F64y1J7pF 常见问题）

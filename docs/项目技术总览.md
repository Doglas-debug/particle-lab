# colorBlock / ExParticle 粒子工具链

把「一条粒子指令」变成屏幕上的东西，两条路：

1. **网页预览器**：在浏览器里输入指令，立刻看到几何形状。不用开游戏。
2. **Minecraft 26.3 模组** `particle-lab`：在游戏里真的生成粒子，效果与上游 ExParticle 对齐。

上游原项目 [colorBlock](https://mc.ecylt.top/)（1.16.5，2019 年停更）与它的现代续作 [hackermdch/ExParticle](https://github.com/hackermdch/ExParticle)（1.21.1 NeoForge）都跟不上 MC 发版。本仓库的做法是**把指令语法层与表达式语义层吃透，然后自己实现一个跟得上版本的客户端模组**。

---

## 只想拿来用？下这个

**[下载分享包 v0.1.0](https://github.com/Doglas-debug/particle-lab/releases/latest)**（约 4 MB，解压即用）

| 想要什么 | 双击哪个 |
|---|---|
| 游戏里真的出粒子 | `安装模组.bat`（自动找 `.minecraft`、列出你装过的版本让你选） |
| 浏览器里画粒子，不装任何东西 | `粒子编辑器.html` |
| 网页点一下、粒子出现在游戏里 | `启动编辑器.bat`（游戏要开着并进了世界） |

要求：Minecraft **26.3** + Fabric Loader **0.20.1+** + Java **25**。只支持 Fabric。
详细说明见包内 `使用说明.txt`，或本文档下面的「快速开始」。

---

## 三样东西，别搞混

| | 是什么 | 现在到哪一步 |
|---|---|---|
| **网页预览器** `web/` | 纯前端，输入指令 → 点云渲染 + 时间轴 | 指令表与游戏模组同步（38 条分支全认）；仿真覆盖全部铺点模式，`video` 只铺第一帧 |
| **游戏模组** `mod/` | Fabric 客户端模组，`/particlex` 全套命令 | **完成**。上游 21 条命令树全部实现，实机验证通过；命令树共 38 条分支 |
| **JS 表达式引擎** `src/engine/` | 模组 ASM 编译器的 JS 移植 | 完成。与 Java 版十万条随机对拍零失败 |

两者共享同一套表达式语义和同一份指令表（网页端的表由 `mod/` 的源码提取），差别只在**渲染时机**：网页端 `video` 只铺第一帧，逐帧改色要进游戏看（见下「网页端：解析全通，仿真覆盖一部分」）。

---

## 快速开始

### 网页预览

**两个页面，两个入口**（在同一个服务上，端口 8712 复用）：

| 页面 | 双击 | 直接访问 |
|---|---|---|
| **旧引擎编辑器**（`web/`，指令字符串 → 点云） | `start-web.bat` | `http://127.0.0.1:8712/` |
| **新引擎预览器**（`preview/`，力场 + 生命周期） | `start-preview.bat` | `http://127.0.0.1:8712/preview/index.html` |

两个 .bat 都会「服务已经在跑就复用、没跑就起一个再开浏览器」，关掉黑窗口即停止。
`start-preview.bat` 起服务时会等服务真的 listen 之后再开浏览器（`tools/open-when-ready.mjs`），
否则先打开的那一页会看到 `ECONNREFUSED` 错误页且不会自动重试。

命令行三种都行（等价）：

```bash
npm start                  # 推荐，最短
node tools/serve.mjs       # 直接跑脚本
node tools/serve.mjs 9000  # 换端口
```

**不要双击 `web/index.html`**：预览页是用 ES module 写的，`file://` 下的模块导入会被浏览器按跨域拒绝，控制台只报 `blocked by CORS policy`，看着像路径写错了。必须有这个本地服务器。

三个 tab：**造型**（18 个形状，按语义族折叠成六组 + 运动/朝向滑杆，不会写表达式也能做出画面，见 [docs/造型库.md](docs/造型库.md)）、**配方**（3 个场景配方 + 18 条官方案例 + 3 组连招）、**场景**（多图层时间轴）。案例点开即渲染；下面是输入框，可以直接粘自己的指令（老的 `particleex …` 也能粘，会自动升级字面量）。左键拖拽旋转、右键平移、滚轮缩放。

```bash
npm test                   # 十二道检查全跑
npm test -- --quick        # 跳过两个差分关
npm run diff               # 只跑表达式差分
```

**这两条都不快**：全量 5 分 09 秒、`--quick` 4 分 34 秒（造型库那一关自己就 267 秒）。
原因与超时设置见下面「改代码的完整循环」一节。

### 游戏内模组

jar 已经装好了：`D:\PCL\.minecraft\versions\26.3-Fabric 0.20.1\mods\particle-lab-0.1.0.jar`。用 PCL 启动该实例，进世界后聊天栏直接敲 `/particlex`。

**想要现成效果，粘这几条**（都实机验证过）：

```mcfunction
# 满天火焰，200 个，无限寿命
/particlex normal minecraft:flame ~ ~3 ~ 1 1 1 1 0 0 0 3 3 3 200 -1

# 半径 3 的圆环
/particlex parameter minecraft:flame ~ ~1 ~ 1 1 1 1 0 0 0 -10 10 "x=3*cos(t);y=0;z=3*sin(t)" 0.1 -1

# 极坐标：上下交叉的两个锥面
/particlex polar-parameter minecraft:end_rod ~ ~2 ~ 1 1 1 1 0 0 0 -3.14 3.14 "dis=3;s1=t;s2=t*3" 0.02 -1

# tick 分批生成的螺旋（每 tick 20 个点，逐帧铺开）
/particlex tick-parameter minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 -10 10 "x=2*cos(t);y=t*0.3;z=2*sin(t)" 0.05 20 -1

# 颜色也由表达式给：红色尖锥
/particlex rgba-parameter minecraft:end_rod ~ ~2 ~ 0 0 0 -10 10 "x=t;y=0;z=0;cr=1;cg=0;cb=0;alpha=1" 0.2 -1

# 条件模式：只要球壳（半径 2~3 之间那层）
/particlex conditional minecraft:end_rod ~ ~2 ~ 1 1 1 1 0 0 0 3 3 3 "x*x+y*y+z*z>4&x*x+y*y+z*z<9" 0.3 -1

# 图像：把 test8.png 变成粒子（图放在 particleImages/ 下）
/particlex image minecraft:end_rod ~ ~3 ~ test8.png 0.5

# 文字
/particlex text minecraft:end_rod ~ ~3 ~ "Hi" 2 "null" 6 0 0 0 -1 "null" 1.0 txtG

# 视频：test32.mp4（必须给 -1，否则首帧之后粒子就死光了）
/particlex video minecraft:end_rod ~ ~3 ~ test32.mp4 0.4 0 0 0 not 10 0 0 0 -1 "null" 1.0 vidG
```

**清场与查看**：

```mcfunction
/particlex clear-particle          # 删掉所有本模组生成的粒子
/particlex stats count             # 引擎里多少粒子、本模组托管多少
/particlex stats dump 组名          # 逐条列出某个组的粒子（位置/速度/寿命/颜色）
/particlex cap 30000              # 把每渲染组上限从 16384 抬到 30000（cap 0 恢复默认，上限 131072）
/particlex functions               # 可用的数学函数与自定义函数
```

**测帧率**（每个场景 90 帧预热 + 240 帧采样，自动清场并规避 AFK 限帧）：

```mcfunction
/particlex bench sweep             # 跑完整矩阵（20 个场景，约 1~2 分钟，结果进聊天栏）
/particlex bench one 16384         # 单独测一个规模，无表达式
/particlex bench one 16384 900 3   # 16384 颗 + 900 字符纯数学表达式
/particlex bench one 16384 0 4     # 16384 颗 + 真实造型表达式（Sphere 全开）
/particlex bench sample            # 只量当前帧时间，不铺粒子也不清粒子（量自研引擎用）

# 自研引擎（P2″）：自己的 ParticleGroup，破 16384 上限；渲染复用原版 quad 通道，所以光影下有光照
/particlex engine spawn 2000 0 1.0 0   # 颗数 / 朝向 0 正对相机 1 竖立 2 平躺 / 大小倍率 / 光照 0 跟随世界 1 全亮
/particlex engine info                 # 当前在场颗数与图集 key
/particlex engine clear                # 清掉自研引擎的粒子
/particlex engine channel 1            # 诊断开关：切到 P2' 自建通道（光影下会消失，用来看清差别）
/particlex bench expr              # 纯 CPU 微基准：表达式批量化切分器的真实收益
/particlex bench stop              # 中途停止
```

第三方客户端可以直接读结构化结果：`GET http://127.0.0.1:25580/bench`。
kind 取值：`0`/`1` = 常数赋值、`2` = 纯四则、`3` = 含三角函数、`4` = 真实造型。

**放自己的图 / 视频**，丢进这两个目录，命令行里只写文件名：

```
D:\PCL\.minecraft\versions\26.3-Fabric 0.20.1\particleImages\
D:\PCL\.minecraft\versions\26.3-Fabric 0.20.1\particleVideos\
```

---

## 改代码的完整循环

改完 Java 代码，一条命令构建 + 部署 + 进游戏（约 60 秒进世界）：

```bash
cd /e/Minecraft-Particle/mod && \
  GRADLE_USER_HOME=E:/Minecraft-Particle/_tools/gradle-home \
  JAVA_HOME=D:/Java/jdk-25 \
  ./gradlew build --no-daemon -q -Dorg.gradle.java.home="D:/Java/jdk-25"

cd /e/Minecraft-Particle && python tools/restart_mc.py
```

**给游戏发指令不用碰窗口焦点**（走文件投递，比模拟按键可靠得多）：

```bash
MSYS_NO_PATHCONV=1 python tools/mcrun.py "/particlex stats count"
MSYS_NO_PATHCONV=1 python tools/mcrun.py "/particlex clear-particle" "/particlex image minecraft:end_rod ~ ~3 ~ test8.png 0.5"
```

`MSYS_NO_PATHCONV=1` 不能省 —— 否则 bash 会把 `/particlex` 当成路径改写成 `E:/dsh_store/.../particlex`。

**验证靠数字不靠截图**：`stats dump <组>` 会打印粒子数、坐标、颜色（rgba 四位小数）。这是本项目的标准判据，比"看画面里有没有东西"可靠。

**提交前跑测试，注意它不快**：

```bash
node test/run_all.mjs            # 11 项，实测 5 分 09 秒
node test/run_all.mjs --quick    # 9 项（跳过两关差分），实测 4 分 34 秒
```

`--quick` 不是「几秒钟」——省下来的只有两关差分（18s + 0.9s），
因为**造型库那一关自己就要 280 秒**（18 个形状 × 各自的 min/max 滑杆边界 × 多组 tick 仿真）。
所以给它留 ≥ 360 秒，或者干脆丢后台作业；默认 120 秒超时一定被杀。
只想验语法的话单独跑对应的那个文件，别走 `run_all`。

---

## 目录地图

```
src/engine/       表达式引擎（Lexer / Parser / Optimize / 类型系统 / CodeGen 的 JS 移植
                  + Math 99 条、ExFunctions 17 条方法表，约 2700 行）
src/command/      指令双向转换（Brigadier 词法 + parser + printer）
src/sim/          仿真器（粒子状态机 / Java Random / 粒子类型寿命表
                  + 图片·文字·视频三个像素源）
src/scene/        场景文档（Scene 图层+事件）、场景播放器、mcfunction 导出
web/              编辑器（WebGL 点云 + 造型面板 + 图层树 + 时间轴，14 个文件 7836 行）
test/             十二道检查：解析、仿真、custom 模式、造型库、场景时间轴、
                  场景存档、ExFunctions 差分、WebGL 投影矩阵、页面骨架、表达式差分、十万条随机
particleImages/   图片素材（仓库自带 heart16.png / test8.png）
particleVideos/   视频素材（仓库自带 test32.mp4，24fps / 96 帧 / 32×32）
ref/              Java 参考实现（对拍基准，独立于 src/）
tools/            构建、启动、发指令、截图比对、规格提取
mod/              26.3 Fabric 模组（56 个 java 文件，约 9768 行，4 个 mixin）
_research/        反编译产物、jar、映射表（54 MB，不入版本库的大件已 gitignore）
docs/             十二份文档，见下
engine/           自研粒子引擎的设计档案（八份，见「文档」末段）
```

`mod/` 内部：

```
mod/src/main/java/com/isgk/pc/
    expr/                                 表达式引擎 Java 版（与上游同构，26.3 适配）
    particle/ParticleSpec.java            一条指令的全部参数（跨端传输的就是它）
    particle/ParticleSpecCodec.java       手写序列化，字段顺序固定（142 行）
    network/ParticleSpecPayload.java      「玩家放的粒子」这个包
    network/ParticleLabNet.java           服务端转发（ModInitializer）
    network/CommandBridge.java + …Payload particlexs：服务端把字符串转发给玩家客户端
mod/src/client/java/com/isgk/pc/client/
    command/ParticleRunner.java           所有生成逻辑（1027 行）
    command/ParticleLabCommand.java       命令树主入口（940 行，38 条分支）
    command/ImageCommands.java            image 四条命令
    command/VideoCommands.java            video 四条命令
    command/TextCommands.java + TextRenderer.java
    command/ImageUtil.java / VideoUtil.java / VideoParticleConsumer.java
    command/arg/                          6 个参数类型（Vec3 / Color4 / Enum / File / Rotate / Defaulted）
    http/DebugServer.java + ChatLog.java  127.0.0.1:25580 调试通道的六个端点
    http/NetSelfTest.java                 编解码往返自检
    CommandBridgeClient.java              收到桥接指令后用自己的指令表执行
    ParticleLabClientNet.java             客户端收发（执行期短路，防回环）
    ParticleCap.java / DebugPipe.java / IParticle.java / IColorAccess.java
    mixin/ParticleMixin.java              接管 Particle.tick，跑自定义表达式
    mixin/ParticleGroupMixin.java         tickParticle 的 @Redirect + cap 拦截
    mixin/SingleQuadParticleMixin.java    颜色与 size 的读写通道
    mixin/ChatComponentMixin.java         聊天栏入口
```

---

## 命令速查

### 生成模式

| 命令 | 形状由谁决定 | 特点 |
|---|---|---|
| `normal` | 随机高斯散布 | 一团，不是形状 |
| `conditional` | 表达式返回非零的点才生成 | 用不等式挖形状 |
| `parameter` | 表达式直接写 `x/y/z` | `t` 从 `begin` 走到 `end` |
| `polar-parameter` | 表达式写 `dis/s1/s2` | 极坐标，适合旋转体 |
| `tick-parameter` | 同 parameter | 每 tick 只生成 `cpt` 个，逐帧铺开 |
| `rgba-*` 系列 | 同 parameter | 颜色也由表达式给，不要命令行颜色参数 |
| `custom-normal` / `custom-parameter` / `custom-conditional` | 表达式 + `attr` 表达式 | `attr` 能动 size/light/gravity/friction/颜色/速度/寿命 |
| `image` / `image-matrix` | 图片像素 | `image-matrix` 用矩阵而不是旋转角 |
| `custom-image*` | 图片 + `attr` | 同 image，但属性由表达式控制 |
| `text` | 文字栅格化 | 像素来源是 `java.awt` |
| `video` / `video-matrix` | 视频首帧 | 之后逐帧改色 |
| `custom-video*` | 视频 + `attr` | 同上，属性由表达式控制 |

### 组与变量

组名在指令的最后一位，网页端「外观」参数组里有输入框（默认 `shape`）。

```mcfunction
/particlex group remove <组> [表达式 [坐标]]       # 按条件删，不带表达式删全部
/particlex group change parameter <组> <表达式> [条件 [坐标]]      # 用表达式改位置/速度/颜色
/particlex group change speedexpression <组> <表达式> [条件 [坐标]] # 换掉运动表达式

/particlex global-variable define int v 42
/particlex global-variable define double v 3.14
/particlex global-variable define quat q "(1,2,3,4)"    # 括号不能省
/particlex global-variable peek v
/particlex global-variable undefine v

/particlex user-function define square "a" "a*a"
/particlex user-function list
/particlex user-function undefine square
```

组名有三条规则（Brigadier 的 `StringArgumentType` 决定的，不是本项目的约定）：

| 写法 | 能不能裸写 | 一个粒子进几个组 |
| --- | --- | --- |
| `engine_core` / `engine.core` / `engine-core` | 能 | 一个 |
| `core\|glow` | **不能**，要写 `"core\|glow"` | 两个，`group remove core` 或 `glow` 都能清到它 |
| `engine:core` | **不能**，冒号被当命名空间分隔符 | 一个 |

裸写白名单是 `[0-9A-Za-z_\-\.+]`；其它字符一律要双引号。网页端的输入框会自动补，
右侧小字显示实际写进指令的形态。

**建筑装饰的用法**：部件挂独立组名（`engine_core` / `engine_vent` / `dyson_ring`），
要一键清整栋建筑就让它同时属于一个公共组（`engine_core|engine_all`），然后
`group remove engine_all`。**别用 `clear-particle` 清装饰**——它连原版雨雪火焰一起清
（`ParticleRunner.clearAll()` 还会调 `particleEngine.clearParticles()`）。

### 参数顺序（最容易写错的地方）

`parameter` 的参数顺序是**先表达式、后 step**，与直觉相反：

```
parameter <粒子> <坐标> <颜色4> <速度3> <begin> <end> "<表达式>" [step] [age] [速度表达式] [速度步长] [组]
```

`normal`：

```
normal <粒子> <坐标> <颜色4> <速度3> <范围3> [数量] [寿命] [速度表达式] [速度步长] [组]
```

`conditional`：

```
conditional <粒子> <坐标> <颜色4> <速度3> <范围3> "<表达式>" [步长] [寿命] ... 
```

`image`：

```
image <粒子> <坐标> <文件名> [scaling] [xRotate] [yRotate] [zRotate] [flip] [dpb] [速度3] [寿命] [速度表达式] [速度步长] [组]
```

`video` 与 `image` 同形（把旋转四件套/矩阵换掉而已）。`video` 的 `速度` 是**三个 double 必须都给**，只写两个会报 `Expected integer`。

---

## 命令方块跑长指令：`particlexs`

**聊天栏装不下长指令**，这是硬限制不是 bug：`ChatScreen` 里 `EditBox.setMaxLength(256)`。
造型面板生成的指令通常 150–250 字符，加上参数就超了，粘进去会被截断。

而 `/particlex` 是**客户端指令**（`ClientCommandRegistrationCallback` 注册），命令方块在服务端执行，
服务端指令表里没有它 —— 直接往命令方块里写 `particlex ...` 是不动的（实测：同一个方块里
`say` 有输出、`particlex` 一点反应都没有）。

所以加了一条服务端桥：

```
particlexs run <玩家> <指令...>
```

它**不解析**后面那串指令，只把它转发给目标玩家的客户端，由客户端用自己那份指令表执行。
解析语义只有一个实现，不可能两边不一致。

```
# 手动触发
/particlexs run @p particlex normal minecraft:end_rod ~ ~1 ~ 1 1 1 1 0 0 0 0.5 0.5 0.5 100 40 "null" 1.0 null

# 命令方块里（方块上限 32500 字符，比聊天框宽 127 倍）
particlexs run @p particlex polar-parameter minecraft:end_rod ~ ~1 ~ ...
```

**三个必需知道的点**：

1. **坐标按目标玩家解析**。指令里的 `~ ~1 ~` 执行时在客户端、以玩家位置为原点，
   不是命令方块的位置。想让粒子出现在方块处就写绝对坐标。
2. **桥执行期间客户端不广播**（`ParticleLabClientNet.isExecuting()`）。否则
   `particlexs run @a` 会每人各自再广播一次，每人看到 N 份重叠粒子。
   实测桥执行后 `sent` 保持 0，那是正确的。
3. **上限 32500 是命令方块的上限**，不是传输上限。从聊天栏或 HTTP `/cmd` 发时，
   指令会被打包进 `ServerboundChatCommandPacket`，它的 `writeUtf` 上限是 **32767 字符**，
   **超了不是报错、是客户端编码失败直接断线**（实测 `String too big (was 33101 characters,
   max 32767)` → 掉回标题界面）。`/cmd` 与 `serve.mjs` 都已在入口挡在 32700，
   返回 `{"accepted":0,"rejected":1}` 或 413，不会把玩家踢出去。

---

## 网页一键推送到游戏

页面上命令框右侧有「发送到游戏」与「对比」两颗按钮。前者把命令框里那条指令发给正在运行的游戏，
后者读回 `/dump` 把游戏里的粒子数与 RMS 半径跟预览比一遍。

**为什么必须走 `tools/serve.mjs` 的同源反代**（`/api/*` → `127.0.0.1:25580`）：三种直连写法实测全废。
`mode:'cors'` 报 `Failed to fetch`（DebugServer 不返 CORS 头）；带 json 头的 POST 触发 OPTIONS 预检，
而 `dispatch` 没有 OPTIONS 分支，落到 404；`mode:'no-cors'` 能投进去但响应是 opaque，
读不到 `accepted`、读不到 `/stats` 和 `/dump`。

反代的 `/api/cmd` **强制要求 `Content-Type: application/json`**：json 头让请求必须走预检，
而本服务不应答预检、浏览器直接拒发，于是「任意本地网页都能往游戏里投指令」这个洞被堵上
（`text/plain` 这类 simple request 不触发预检，挡不住）。读端点只放行
`health/stats/dump/chat/cap/nettest`。

---

## 网页端：解析全通，仿真覆盖一部分

`src/command/spec.generated.json` **不再手写、也不再从反编译产物里抠**，而是由 `tools/extract_cmd_spec.py` 直接读 `mod/src/` 生成。它不是一个正则扫描器，而是一个跑 `ParticleLabCommand.build()` 的受限 Java 解释器——详见 [docs/指令规格提取.md](docs/指令规格提取.md)。

所以**网页端的指令表和游戏里完全一致**：38 条分支、297 个参数，含 `custom-*`、`text`、`video`、`global-variable`、`user-function`、`stats`。改了模组的命令树，重跑一次提取器即可同步：

```
PYTHONIOENCODING=utf-8 python tools/extract_cmd_spec.py
node test/spec_smoke.mjs      # 38 条分支逐条拼样例命令，必须都能解析+打印
```

**但「解析认得」不等于「能画出来」**。仿真层 `src/sim/simulator.js` 的铺点覆盖：

| 模式 | 网页端 |
|---|---|
| `normal` / `conditional` | 完整 |
| 8 条 `*-parameter` | 完整（含 tick 的 `cpt`） |
| `custom-parameter` 四条 | 完整（`size`/`light`/`gravity`/`friction` 生效） |
| `custom-normal` / `custom-conditional` | 完整 |
| `image` / `image-matrix` | 完整（读项目根的 `particleImages/`） |
| `custom-image` / `custom-image-matrix` | 完整 |
| `text` | 完整（用浏览器 canvas 栅格化，字体是系统无衬线，**不是 MC 像素字体**） |
| `video` 四条 | **只铺第一帧**。逐帧改色与「按 tick 推进」是两套时钟，塞进仿真会让重播失真；要看动态得进游戏 |
| `group` / `functions` / `clear-*` | 只认不画（控制指令，单指令预览没有作用对象） |
| `global-variable` / `user-function` / `stats` | 只解析，游戏里才有意义 |

图片和视频要放在**项目根**的 `particleImages/` 与 `particleVideos/` 下（仓库里各带一份测试素材：`heart16.png`、`test8.png`、`test32.mp4`）。`video` 走 `<video>` 标签解码，**能不能播取决于浏览器**：MP4(H.264) 通吃，WebM 看浏览器，游戏模组那边用的是 jcodec，只认 MP4/MOV(H.264)/MJPEG/PNG 序列。

**老指令可以直接粘**。案例库是 1.16.5 时代的原始存档（`particleex polarparameter …`），`src/command/legacy.js` 在进 parser 之前把根名和字面量升级成新名（`particleex → particlex`、`polarparameter → polar-parameter` 等 11 条 + 根名）。原文不改，改的是读取时的映射——业务代码只认 `spec.generated.json` 里的新名字。

### 造型模式（第一个 tab）

不会写表达式的人的入口。**18 个现成形状**，按语义族折叠成六组：基础（圆形、正多边形、正弦曲线、V 形折线）、旋转体（球面、球壳、圆柱面、环面、螺旋线）、立体（立方体、三棱锥）、花与叶（心形、玫瑰线）、场与混沌（波纹面、混沌球）、星系与光（银河卷入、银河旋臂、光的旋臂）。每个配 2~9 个滑杆（半径、点数、圈数、厚度…；球面另有**分布方式**下拉（螺旋 / 斐波那契 / 经纬网 / 随机）与**填充**下拉（表面 / 实心一团 / 实心中心更密 / 空心外圈更密）；环面另有**分布方式**：铺满表面 / 绕成一根线；立方体另有**面/棱/面+棱**），加一组通用参数（粒子种类、颜色、**着色、生长速度**、不透明度、寿命、**组名**）和**运动与自转组**（每 tick 自转、边缘静止、换向幅度、换向快慢、胀缩幅度、弹性刚度、上下摆幅、摆动快慢、整体上浮、整体平移 X/Z、径向散开、爆发幅度、爆发节奏、流光、流动快慢，共 18 项；另有五个跟着别的开关才出现的：**正弦波幅**一开就有**波长、波速、传播方向、位移方向**，**爆发幅度**一开就有**散开变淡**）、**一个自转轴下拉**（跟随形状 / 固定 Y / 固定 X / 固定 Z）以及**朝向参数**。

朝向有两套写法，二选一：推荐 **立起来° / 朝向°**（`stand` 把盘面绕 x 轴立起 0~180°，`facing` 再绕世界 y 转，想竖着像传送门就 `stand=90`）；老的 **倾斜 X°/Y°/Z°** 三个欧拉角仍然保留，但 `stand`/`facing` 一旦非 0 就完全接管（`orientOf()` 一处判据，不需要猜哪套在生效）。老写法有个几何退化要提醒：平躺时 `tiltY` 绕的是盘面法线，**看起来完全没反应**——那是必然不是 bug。

运动效果不需要另学生成机制：带 `speedExpression` 的粒子每 tick 自己算位移，所以静止形状生成一次就永久存在，动起来只是多算几个变量。摆动用的是「一阶跟随 + `(y-dy)` 相对位移」而不是 `vy=A*sin(t*w)`——后者是速度的正弦、位置是它的积分，幅度一大会整团飘走；用相对位移才是刚体上下摆（详见 [docs/造型库.md](docs/造型库.md) §四点五）。

**滑杆拖动只更新命令框文字，松手才重新仿真**——3000 点一次要铺 3001 个粒子，拖动中每帧重跑会卡，也看不清中间态。命令框始终显示当前生成的完整指令，想接手改直接改。

命令框下方还有一块可折叠的**指令说明**：把它拆成「子命令 + 每个参数」逐段翻译成人话，并列出这一条指令里每个参数的实际取值。展开时才渲染，半截指令只说「还没写完」不报错。

九处非显然的写法决定（都会导致可见故障，理由在 `web/shapes.js` 注释里）：所有形状把 `t` 归一化到 `[0,1]` 好让 `step` 能写成 `1/count`；**自转用「旋转后位置减原位置」当位移**（`n=sqrt(1+a*a);c=1/n-1;s=a/n;vx=x*c-z*s;vz=x*s+z*c`，每 tick 严格旋转 `atan(a)` 弧度、半径守恒，`test/shapes_test.mjs` 有 600 tick 回归测试）；**立方体与三棱锥改用整数下标直接算面/行/列**（原来靠 `conditional` 扫 41³ 与 121³ 格点，现在一次铺点；立方体的 R 必须向上取整，否则点数多于格数时必有重合点——实测向下取整 16 对完全重合）；**立方写成 `s*s*s`/`pow()` 不给 `^`**（常量折叠时 `^` 是整数循环乘，语义不同）；**多层铺点必须由整数下标除法取整，不能拿浮点小数去乘层数**（`f=frac(q)` 乘 R 会让每面点全落在 R 条线上，用户报过「立方体只剩一个框和一条线」）；**边缘静止要把衰减乘在角速度上而不是位移上**（乘在位移上是两点间的线性插值，插值点落在弦上，形状会往中心塌——实测球面半径从 3.925 掉到 3.001）；**极坐标子命令只认 `dis/s1/s2`**，转向时必须先还原成直角、转完再反算回极坐标，直接改 `x/y/z` 不生效；**归一化方向向量不能靠 `max(长度, 0.001)` 兜底**（三分量同时接近 0 时模长只剩 0.02，Rodrigues 就不再是旋转，实测半径 600 tick 漂 0.4988%，改成给每个分量加固定偏置后 0.0000%）；**摆动在开混沌时必须换成纯平移的差分式** `vy=A*(sin(t*w)-sin((t-1)*w))`（反馈式读 `(y-dy)`，混沌时这个量里混进了旋转与胀缩的位移，拿它做反馈会把整团拉歪——实测偏移 sd 从 0.00 涨到 0.51~0.97）；**采样纬度要用 `asin(2h-1)` 而不是 `acos(1-2h)`**（后者值域 `[0,π]`、`sin` 恒非负，整球只剩上半球）。

**混沌**是「确定性但看不出规律」：三条互相调制的正弦驱动一根在球面上乱走的旋转轴，每 tick 用 Rodrigues 精确旋转，再叠一层借用出生半径当基准的弹性胀缩。同一条指令每次播放完全一样，但不是简单的匀速自转。

**自转轴**默认「跟随形状」：平躺时和以前一样绕竖轴转，`tiltX=90` 把盘竖起来之后就自动变成绕盘面法线转（像传送门），斜着立起来就是斜轴转。改成「固定 Y」则保留旧行为——竖起来的盘会横着滚、粒子被甩出盘面。

它**不是某个形状的专属**：四个滑杆（换向幅度、换向快慢、胀缩幅度、弹性刚度）住在通用组里，18 个形状拉起来都会翻滚，默认全 0 所以以前的指令一个字都不变。**混沌球**只是把这四个默认打开，并压成椭球（`squash=0.65`）——球是旋转对称的，绕任何轴转都长一样，看不出在动。

**光的旋臂**是唯一一个「形状不靠位置、靠亮度」的：整个盘面均匀撒点，两条对数螺旋臂靠每 tick 改每颗粒子的 `alpha` 与 `size` 画出来。臂的图案按一个速度刚体转、星点按另一个速度差速公转，所以**星点会流过亮带**——穿进去变亮、穿出去变暗。筛点法（银河旋臂那样）永远给不出这个效果，因为那里的粒子本身就是图案，只能整体转。

它的速度表达式是**内部一次拼好的**（亮度段走 `speedExtra` 追加），所以「散开 / 爆发 / 散开变淡」在指令里各只出现一次。这一点曾经坏过：旧写法自己先调一次 `speedExpression` 再当 `speedOverride` 传回去，而那条路径会把通用段再叠一遍——`vx=vx+...` 是每 tick 累加，同一个推力给两次就是正反馈，实测半径 2400 tick 从 14 涨到 330。判据是在指令文本里数 `dx/gr*`、`bw=` 各出现几次，`layout_test` 有一条真跑 1200 tick 看半径是否收敛。

它有两条滑杆专门管「看起来是不是一团」：**星尘底噪**（臂外的点有多亮，0 是干净的一层纸、0.1 以上是一团糊）和**体积感**（亮带的相位在「形状自己的坐标」与「世界坐标」之间混合，0 是臂牢牢贴着盘面、1 是散成一团有厚度的光雾）。这两样都不影响几何，只影响观感，所以留给你调。

**流光**把光臂那套「亮带扫过去」做成了通用能力：两个滑杆（流光、流动快慢），18 个形状里 17 个能用。它不改任何几何，只在速度表达式末尾追加几句每 tick 重算 `alpha` 与 `size` 的代码——`customMove` 每 tick 会把这两个字段回写给粒子（`src/sim/simulator.js:219`），所以亮度可以随时重算。

能不能流光取决于**空间上该怎么分**。速度表达式是独立编译单元，看不见位置表达式里的中间变量，只能从 `x/y/z/dx/dy/dz` 反推，所以真正的判据是**相邻粒子要不要一起变亮**。

第一版全部用「沿某个方向走一圈就是 2π」的一维相位（球面用经度 `atan2(z,x)`），投影出来必然是一条环带——用户的反馈是「和旋臂一模一样，等于是圆环在自转」。这个判断有可量化的判据：取每个粒子的最近邻居，算它们 **alpha 时间序列**的相关系数（记作*空间相干度*）。球面经度相位 **0.93**（铁证），换成三向 sine 干涉后 **0.04**。环与斑块的区别本质上是「邻居是否同步变化」，任何单帧几何指标（亮部协方差、连通块数、角度覆盖率都试过）都分不开它们。

由此分三类：球/壳/环面/圆柱/心形改用**三向干涉**打散成斑块；立方体/棱锥/波纹面/混沌本来就是斑块，保留斜波与等高线；V 形与银河点距太小（0.021 / 0.040），相位频率要按最近邻间距反比放大，且**高过采样率会混叠**（V 形 k=380 又回到 0.74）。表在 `web/shapes.js` 的 `FLOW_PHASE`，18 个形状里 17 个排在一处（波纹面走 `conditional`，那支没有 rgba 变体，只能单色）。

### 着色、生长、散开、爆发与正弦波（五组通用滑杆）

**着色**三档：单色（默认，与以前逐字节相同）/ 渐变（两个颜色沿铺点进度插值）/ 彩虹（色相轮沿铺点进度走 `tintSpread` 圈）。非单色时子命令会从 `parameter` 换成 `rgba-parameter`（极坐标换成 `rgba-polar-parameter`），颜色改写进表达式、原来的 `r g b alpha` 四个参数整段省掉——**这是模组的硬约束，不是设计选择**：`rgba-*` 四兄弟没有 `color` 参数，而普通 `parameter` 完全不读 `cr/cg/cb`（`src/sim/simulator.js` 的 `_emitOne` 里 `if (this.rgba) color = [data.cr, ...]; else color = this.color;`）。实测普通 `parameter` 里写 `cr=0.3+0.7*t` 跑 200 颗，颜色只有 1 种。

**流动速度**非 0 时，色相/亮带会沿表面推着走。这段必须写在 `speedExpression` 里——**生成阶段的自定义变量不跨阶段**（实测生成式里写 `ph=t*6.283`，速度式里读回来是常量），速度阶段只能读协议字段，所以相位用位置 `x/y/z` 推。**不能用 `ds1`**：它是出生方位角 `atan2(z,x)`，在 `z=0` 的平面形状上只有 0 与 π 两个值，V 形折线会退化成两段纯色。

渐变流动时仍然只在两个端色之间插值（亮带推着走），不会变成彩虹——用户选的是青→粉，流动后还是青与粉。

**首尾相接**（勾选框，默认开）只对渐变有意义。渐变沿铺点进度插值，线性插值从第一端走到第二端就停，闭合形状（球、环、心形）上色带会留一道硬边——实测首尾色差 1.15。勾上之后改成 `mix2=0.5-0.5*cos(t*6.283185)`，两端都是第一端色，实测首尾色差 0.0002。**cos 必须用 2π 不是 π**：写成 π 时两端是 0 与 1，正好停在第二端，等于没闭环（这个错我第一版就犯了）。彩虹的圈数会自动取整（`tintSpread` 写 1.5 会被当成 2）——色轮本来就是周期性的，非整数只多一道接缝，实测 1 圈首尾差 0.019、1.5 圈 1.22。

**径向散开**（格/tick）把每颗粒子沿它的出生方向匀速往外推。**爆发幅度 + 爆发节奏**是同一个方向上的正弦力：`bw = 幅度·频率/2 / gr · sin(t·频率)`，积分出来是「散开 → 聚拢 → 再散开」，周期 `2π/频率` tick。实测球面 r=3、burst=10、频率 0.07（约 90 tick ≈ 4.5 秒一轮）：平均半径 4.2→8.7→14.1→17.7→17.8→14.4→9.2→4.4→2.5 再散开，半径标准差恒 0.00（形状一点没走样）。这就是「恒星爆发但能聚拢回原样」的做法，不需要任何调度。

**散开范围 + 胀缩节奏**：单向散开没有上界，跑久了整团会飘到很远（实测 1500 tick 平均半径从 12.6 涨到 110）。把「散开范围」拉到 1.5 以上，散开就从单向变成**有界胀缩**——目标半径在出生半径与 `出生半径 × 范围` 之间用余弦往返，粒子按一阶跟随去追它。范围 1.8 + 节奏 0.05 实测半径在 12~29 之间来回、`cv` 恒 0.23（形状不走样）。**这条路径上有三个坑**：

- **跟随力必须沿当前半径方向 `x/cr2`，不能沿出生方向 `dx/gr`**。后者在自转下会被切线分量带动，与自转耦合共振：实测 900 tick 从 12.6 涨到 3.6e19。沿当前径向与自转正交，所以两者可以同时开（实测有/无自转的半径序列完全一致）。
- **三阶跟随没有用**。试过 k1/k2/k3 组合，能跟住但相位滞后比一阶更大（峰从 t≈63 推到 t≈75），而滞后越大越容易「追过头」。一阶就够。
- **硬截断与到点销毁都不行**。超上限就把位置拉回球面，整团会塌成一层壳（所有粒子挤在同一个半径）；用 `destory` 到点销毁是永久死亡、不重生，实测 3497 颗全灭。

**星尘底噪的上限是亮度问题，不是几何问题**：光的旋臂里臂外那些点的基础亮度是 `haze × (0.65~1.15)`，所以 `haze` 上限 0.14 换算成 alpha 只有 9%~16%、中位 12.6%，再叠一层变淡就掉到 1% 级——用户原话「底噪在我看来基本亮度为零」是准确的。现在上限提到 0.6（顶格 39%~69%），默认值仍是 0.06，老指令不变。**散开变淡改按爆发进度算**（`pr=1-(0.5-0.5*cos(t*w))`），不再用半径比：半径比在散开无界时会把整团含底噪一起压到下限，而且它与光的旋臂亮度段各写一次 `alpha`，后者覆盖前者（修复了半天等于没生效，判据是打印生成的速度式看第 36 句）。

**方向必须取出生偏移 `dx/dy/dz`，不能取当前位置 `x/|x|`**（例外见上：有界跟随必须用当前方向）。当前位置更直观，但 `vx` 每 tick 被回写成上一 tick 的速度（速度是累加的），位置又由速度积分——构成正反馈，实测爆发 400 tick 半径从 3 涨到 1982。出生方向是常数向量，积分出来是稳定的 −sin 振荡。`gr` 加了个 0.0001 下限：形状正中心那颗粒子偏移是 0，除它会得到 NaN 而直接死掉。

已知局限：**自转与爆发同开会变形**（出生方向在自转下不再等于当前径向）。实测半径标准差 `spin=0` 时 ±0.00、`0.002` ±0.44、`0.005` ±1.48、`0.01` ±2.57、`0.03` ±3.04、`0.05` ±4.89——自转 ≤0.005 基本保形。想同时要「转」和「呼吸」应该用**胀缩幅度**（`breath`，按出生半径等比缩放，与自转正交、实测保形），而不是爆发。

**球面想做「一团」而不是「一层壳」**：球面的参数里有**填充**下拉，四档。
`表面`是原来的等距铺点；`实心一团`把半径乘以 `pow(h,1/3)`（h 是逐颗的哈希随机数）——
球体积正比于 r³，要让点在体积里均匀分布就得让半径的分布走三次方根，实测（R=4、400 点）
半径中位数从 4.00 降到 3.14、内半区（r<2）占 14%；`实心（中心更密）`用 `sqrt(h)`（中位 2.78、
内半 28%，像星云核心）；`空心（外圈更密）`用 `0.7+0.3h`（中位 3.38，全在外圈附近但不贴面）。

**随机数用位置哈希不用 `random()`**：`random()` 每颗不同，但**两次构造结果不一样**——缩略图
每次刷新都会变样，也没法写断言。哈希写成 `a=sin(t*127.1+3.7)*43758.5453; a=a-floor(a)`，
同一个 t 永远得到同一个值。**哈希的变量必须是 `t`，不能是 `k`**：`k` 只在斐波那契那一支
由 `seqIndex()` 定义过，网格/随机/螺旋三支根本没有这个变量，而表达式引擎对未定义变量
不报错、直接当 0 用——那样生成出来的指令会「看起来正常，实际全挤在半径 0」。

**正弦波**是相位场，不是刚体旋转（这是它和自转的根本区别）：每颗按自己的位置算相位
`wp = (2π/波长)·axis − t·波速`，位移沿 `位移方向` 走，用的是**差分式**
`wv = (幅度/2)·(sin(wp) − sin(wp − 波速))` 再 `v_dir = v_dir + wv`。
必须差分不能赋值：赋值式每 tick 被覆盖，粒子只原地抖、不会把波传出去。
系数取 `幅度/2` 是标定出来的——写 `幅度` 时实测半幅正好是设定值的 2 倍（设定 1.5 量到 3.0），
改 `幅度/2` 后波长 4/6/8/10 × 波速 0.08/0.1/0.12/0.2 全部精确 100%、波幅 0.5/1/2/4 一一对上。
`传播方向`（沿 X/Y/Z）决定相位往哪边走，`位移方向`（沿 X/上下/沿 Z）决定粒子往哪边动，
两者分开才能在同一个球面上做出横波、纵波、以及沿 Y 传播的竖直晃动。
波幅默认 0，所以不动它时指令里连 `wp=` 都不会出现。

**生长速度**非 0 时子命令换成 `tick-*` 家族（每 tick 生成 `cpt` 颗），图案一点点长出来。面板上是「每秒几颗」，换算 `cpt = max(1, round(每秒 / 20))`——游戏 20 tick/秒。实测球面 200 颗/秒长满 2001 颗需要 199 tick ≈ 9.9 秒。**倾斜与生长可以共存**（倾斜改写写在生成表达式里，tick 家族每 tick 新生成的粒子同样跑一遍）。

这里踩过最贵的一个坑：`post`（倾斜段）自己以 `;` 结尾，直接拼着色行会得到 `...;;cr=...`——**连续两个分号让整条表达式失效，粒子一颗都不生成，而且不抛异常**（`sim.lastError` 是 undefined，颗数就是 0）。所以拼接处统一 `filter` 掉空句再 `join(';')`，并 `replace(/;;+/g, ';')` 兜底。`test/layout_test.mjs` 与 162 条「形状 × 选项」矩阵回归都盯着这件事。

另外两层叠加：**光带**跑相位、**闪烁**跑出生位置哈希 `dx/dy/dz` 的时间函数，暗部基线随 `glow` 抬到 `0.15+0.34*glow`，所以整团一直在（可见 100%）却仍有 0.54 的亮度层次——这就是「能看出是个球、同时有流光划过」。闪烁层不能用平面波：在立方体/棱锥这种规则网格上会跟格点拍出莫尔纹（实测邻居相关 -0.32），换成出生位置哈希后所有形状统一在 0.00~0.03。

光臂自己不吃这两个滑杆——它已经有臂宽 / 星尘底噪 / 图案转速三个更贴身的参数，通用流光会覆盖它算出来的 alpha，面板上它的这两个滑杆**置灰**并写明原因。

三个踩过的坑写在注释里：参数名必须叫 `glow` 不能叫 `flow`（波纹面自己已经有一个 `flow` = 水面流动速度，同名会被它的 `params` 覆盖，于是「关掉流光」反而把水停下）；流动快慢的量纲是**弧度/tick**不是「每秒几圈」（第一版按圈写，默认值换算出来是 5 圈/秒，浏览器里看到的是整团在闪而不是在流）；闪烁层必须用出生位置哈希不用平面波（规则网格上会拍莫尔纹）。

**渲染走 WebGL**：点云用 `gl.POINTS` 画在单独一层画布上（`web/webgl_points.js`），背景网格与坐标轴仍是 canvas 2D、分别压在点云下面和上面。分层不是为了性能，是为了遮挡顺序——网格是地平面要在点云下面，坐标轴是标注要盖在点云上面，一个画布放不下。实测两万点：canvas 2D 每帧 15~54ms（19~65fps），WebGL 0.48ms；四万点 38.19ms → 0.84ms。拿不到 WebGL 上下文时自动回落到 canvas 2D，行为与加这条通道之前完全一致。投影矩阵有一道专门的回归关（`test/webgl_mvp_test.mjs`，`run_all` 第 9 关）：矩阵写错时不会报错、不会变空，只会把 3D 悄悄压成平面，只能靠与 CPU 侧同一条公式对拍才发现。

详见 [docs/造型库.md](docs/造型库.md)。

### 场景配方（第二个 tab 的第一段）

三个成品场景，点一次「铺进场景」就把整组图层摆进时间轴——不用调任何参数就能看见效果。数据在 `web/scenes.json`，由 `tools/gen_scenes.mjs` 生成（**改参数改脚本再重跑，别手改 json**，否则下次重新生成就覆盖了）。

| 配方 | 图层 | 它演示什么 |
|---|---|---|
| 聚变核心 | 核心 / 光晕 / 外爆 | 球面 `fill=dense` 的实心核 + 空心壳呼吸 + 周期外爆 |
| 行星发动机 | 下环 / 中环 / 上喷 | 三道圆环沿 y 排开各自反转（`spinAxis=y`），喷口带 `rise` |
| 波纹幕 | 面 / 线 | 正弦波面 + 一条相位流动的曲线，最朴素的两件东西 |

**三个配方全部在 tick 0**，这是与「连招」最本质的区别：连招是四条按 10 tick 依次上场，配方是同时存在的几个部件。错开就变成先后播放，看到的是第一个部件单独出现。`test/layout_test.mjs` 有一条断言专门盯着这件事（把 `RECIPE_GAP` 塞回 `applySceneRecipe` 会立刻报错，实测反向验证过）。

聚变核心的三个数字是量出来的，不是估的（R=2.6 量级下）：

- 核心最远 1.50、中位 1.06，**半径 <1 的有 536 颗**——球心是实的，能看穿过去
- 光晕 2.73~3.50（`breath=0.08`）
- 外爆 2.00~**4.57**（`burst=2.8`）。第一版用的 1.8，峰只有 3.65，正好糊在光晕里看不出层次；2.8 让峰比光晕外沿多出约一格

**铺完要自己落盘**：`sceneUI.onChange()` 是 `onSceneChanged`，它在非场景模式下直接 return（那时不该重启播放器），所以 `applySceneRecipe` 自己调 `saveScene`。不这么写的话，在配方页铺完、切到场景页一看还在，刷新就没了——这条是实测踩出来的。

图层配色也自己带：`addLayer` 按新层序号从 `LAYER_COLORS` 取色，配方指定的颜色要在 addLayer 之后覆盖回 `layer.color`。时间轴上的层色条是唯一能一眼看出「这条指令是哪一层的」的线索，配色对不上就白标了。

### 场景模式（第三个 tab）

单指令是「一条命令 → 一坨粒子」，场景是「多图层 + 时间轴 → 一段编排」。数据模型在 `src/scene/scene.js`：

```
Scene { version, layers: [ { id, name, color, muted, events: [ { tick, command } ] } ] }
```

两条刻意的收敛，都写进了文件头注释：**没有独立的 `timeline[]` 数组**（事件直接挂在图层下——模组唯一的时间维度就是「这条指令在第几 tick 执行」，拆两张表要维护外键还会出空壳图层）；**事件存的是一条指令原文**，不是结构化的五字段（真值就是指令，存原文比维护两份可能不同步的数据可靠）。

播放器 `src/scene/player.js` 让**多个 Simulation 同时活着**，每 tick 各推进一步，粒子列表合并。三个必须知道的行为：

- `clear-particle` 清的是**所有图层**（模组里它清的是全局，不是只清自己那层）
- 静音图层不参与播放，但仍留在时间轴上
- 点时间轴空白 = 从 0 重跑到那个 tick（粒子状态无法从某一帧直接算出：每颗都带着自己的 `moveT` 与 RNG 派生种子）

工具栏十个按钮：`+ 图层` / `造型…` / 把当前指令加到选中图层 / 替换选中事件 / 删掉选中事件 / 事件挪到播放头 / 导出场景 JSON / 导出 mcfunction / 导入场景 / 清空场景。

**场景里改指令不用切到造型 tab**：点 `造型…` 就地展开造型面板（左栏同时让位给形状列表），选好形状后滑杆一松手就替换选中事件并预览，不用来回复制指令。手写也行——**在时间轴上点一条事件，然后直接改命令框**，250ms 防抖后自动替换并重播（Ctrl+回车立刻替换）。

两条防止误伤的判断：①只有**选中了事件**才会替换，没选中时改字不会做任何事；②改到一半的**半截指令不写进事件**（先 `parseCommand` 试解析，解析不了就保持原样），否则打字的中间状态会把原来那条好指令毁掉、还会立刻落盘。

**改动自动存进 `localStorage`，刷新页面会恢复**（`web/scene_store.js`）。只存一份、不做工程列表；空场景是删键而不是写空壳；配额满或存档损坏时报错但不自动删除——细节见 `docs/场景编辑器.md` §4.0。

**导出 mcfunction 是给真实地图用的**：一个图层一个 `.mcfunction`，按 tick 插 `# tick N` 注释，每条指令带前导 `/`。把它们挂进数据包的 `tick.json`，就能在服务器上按帧回放——这是「场景」相对「单指令预览」唯一有实用价值的下游。

---

## 游戏模组能做什么，做不到什么

**能做到**：

- 任意 PNG / JPG / BMP / GIF 单帧 → 粒子群，透明像素自动跳过
- 任意角度旋转（只支持 90° 的整数倍）、水平/垂直翻转、矩阵变换（`E3` 或手写 3×4）
- 任意文字 → 粒子群
- 视频 → 粒子群，之后逐帧改色
- 表达式控制位置、颜色、大小、光照、重力、摩擦、寿命、速度

**做不到 / 有代价**：

| 限制 | 原因 |
|---|---|
| 视频只认 MP4/MOV(H.264)、MJPEG、PNG 序列 | 用 jcodec 而不是 JavaCV，不认 WebM/VP9/AV1 |
| `text` 是系统无衬线字体，不是 MC 像素字体 | 26.3 把整条字体渲染管线换掉了，上游那条路已不存在 |
| 图像旋转只支持 90° 整数倍 | 上游的 `RotateArgumentType` 就是这么定的 |

---

## 已知限制

1. **`&&` / `||` 不能用**，要写单个 `&` / `|`。写 `&&` 报 `need matrix, function call, assign expression, var, number`。
2. **`quat` 必须写成 `(1,2,3,4)` 带括号**，不带括号抛 `IllegalArgumentException`。
3. **`destory` 已改名 `destroy`**。这是 26.3 相对 1.16.5 的真实变化，对拍脚本因此剔除所有 `destory` 用例。
4. **视频必须显式给寿命 `-1`**。机制是「首帧铺满粒子，之后每帧只改色」，粒子按原版寿命 4–44 tick 就死了。
5. **不写组名就查不回来**。`stats dump` 只能按组查；`clear-particle` 是清全部。
6. **聊天栏装不下长指令**（256 字符硬上限，不是 bug）。超了就掉字。两条出路：网页「发送到游戏」按钮走 HTTP 通道，或者 `particlexs run @p <指令>` 让命令方块转发（命令方块上限 32500 字符）。详见上面「命令方块跑长指令」一节。
7. **粒子上限是引擎硬约束，而且超了是静默丢弃**。`ParticleGroup.MAX_PARTICLES = 16384`、`RESERVOIR_START = 12288`、`RESERVOIR_SIZE = 4096`，接受概率是 `f²`（`f = (16384-size)/4096`）——12288 以下全接受，到 16384 时归零，中间按平方衰减。**关键是 `ParticleEngine.createParticle` 即使被 `add` 拒绝也照样返回非 null**（拒绝发生在之后 `tick()` 排空队列时，而且不通知任何人），所以本模组的 `addToGroup` 仍会把它记进组里 —— **`stats dump` 数出来的可能比屏幕上看到的多**。超过 16384 后应该以画面为准。

**这一条已经有出口了**：`/particlex engine` 下的自研引擎组用 `@Override public boolean add(Particle)` 整体覆盖掉了这套闸门，`EG 100000` 能全部入场。原版 `cap` 仍是 16384 —— 也就是说**只有自研引擎的粒子不受这个限制，走原版 `createParticle` 的照旧受限**。

---

## 性能

**没有专门做过性能优化**。以下是现有的结构性事实，不是调优结果：

**已经有的机制**：

- 表达式**编译成字节码**而不是每 tick 解释（`MethodHandles.defineHiddenClass`）。变量类型在首次赋值时定型，运行期零解析开销
- 表达式编译结果有缓存（键是表达式原文），同一条指令生成一万个粒子只编译一次
- 图像有缓存（键是「文件 + scaling」两元组），换 scaling 才重新缩放
- `tick` 模式天然限流：每 client tick 最多生成 `cpt` 个
- `conditional` 有 20 万格点上限，超了明确提示而不是卡死
- 视频解码在独立单线程，且每帧等主线程跑完才解下一帧（`CompletableFuture` + 10 秒超时），避免积压

**没做的**：

- 粒子的对象池 / 复用
- LOD 或远处粒子降采样
- 批量渲染优化（用的是 MC 原版渲染路径）
- 多线程生成（生成必须在主线程，因为要碰 `ParticleEngine`）
- 视锥剔除的额外处理

**实测数据（网页端，1094×532）**：

推进仿真的耗时——这里量的是**求值**，与渲染无关（2026-11-16 复核，200 tick × 3 次取最快）：

| 场景 | 粒子 | 表达式长度 | 每 tick |
| --- | --- | --- | --- |
| 球面（静止） | 2001 | 148 字符 | 0.06ms |
| 立方体（静止） | 9616 | 402 字符 | 0.28ms |
| 三棱锥（静止） | 4001 | 583 字符 | 0.10ms |
| 球面 + 转 | 2001 | 205 字符 | 2.64ms |
| 球面 + 胀缩 | 2001 | 346 字符 | 5.53ms |
| 球面 + 胀缩 + 混沌 | 2001 | 805 字符 | 15.69ms |
| 球面 + 转 + 胀缩 + 摆 + 升 | 2001 | 538 字符 | 9.23ms |
| 球面 + 混沌 + 胀缩 + 摆 | 2001 | 902 字符 | 17.09ms |
| 波纹面 + 胀缩 | 4898 | 958 字符 | 31.78ms |

初始化（铺点）耗时——只跑一次，与 tick 无关（2026-11-17 复核，3 次取最快）：

| 形状 | 点数 | 初始化 | 形状 | 点数 | 初始化 |
| --- | --- | --- | --- | --- | --- |
| 球面 | 2001 | 16.5ms | 立方体 | 9616 | 11.7ms |
| 球壳 | 3004 | 6.5ms | 三棱锥 | 4001 | 7.4ms |
| 圆柱面 | 2001 | 5.2ms | 波纹面 | 4898 | 55.1ms |
| 环面 | 3004 | 5.6ms | 银河旋臂 | 6994 | 29.4ms |
| 螺旋线 | 2001 | 4.3ms | 混沌球 | 2001 | 13.2ms |
| 立体心形 | 1201 | 4.7ms | 光的旋臂 | 2598 | 24.3ms |
| 杯状玫瑰 | 2001 | 3.7ms | V 形折线 | 401 | 1.3ms |

**`parameter` 一族约 1~4µs/点，只剩 `wave` 还是 `conditional`**（51×51 网格扫描，55.1ms）。银河旋臂原来也是这一类（121³ = 177 万候选点只留 6890 颗、186ms），2026-11-17 改成参数化直铺后 29.4ms。立方体、三棱锥、球壳、圆柱面、环面、螺旋线都走过同一条路：**能用整数下标直接算出来的位置，就不要靠扫格点再筛**。

**瓶颈不是粒子数，是每颗粒子每 tick 的表达式字符数。** 球面开一个胀缩，粒子数一个没变，每 tick 从 0.06ms 涨到 5.53ms（90 倍）；立方体 9616 颗因为表达式是纯整数下标运算（没有三角函数、没有逐粒子迭代），反而只要 0.28ms。这个反直觉的对照是整条性能判断的锚点。

平移（`drift`/`rise`/`bobAmp`）会让表达式多出 `tx/ty/tz` + `lx/ly/lz` 这组局部坐标语句——这是 2026-11-16 修「平移与旋转/胀缩打架」时加的（见 [docs/造型库.md](docs/造型库.md) §三），代价约 6 条语句。只开旋转不开平移时一条都不加。

成本的具体位置：表达式编译成闭包树（`src/engine/codegen.js`），每个 invoke 要 `new Array(局部变量数).fill(0)` 再逐节点读写。实测 75 个局部变量的块是 **8.09µs/invoke**；等价地把 40 次 `Math.sin`+`Math.sqrt` 跑一遍只要 0.57µs，所以**开销在局部变量而不是数学库**。已实测否掉的三条路：`invokeMath` 查表（省 0.06ms/tick，无意义）、局部变量换属性名（慢 8.5 倍，V8 对数组槽更友好）、复用 `__locals` 数组（无收益，分配不是瓶颈）。

**第四条路已经落地：整段表达式编成原生 JS。** `src/engine/fastgen.js` 把 AST 直接生成 JS 源码、用 `new Function` 编成一个函数，`CompiledBlock.invoke` 优先走它，编不出来就回落闭包树（闭包树一行没动，纯增量）。实测（2000 tick）：

| 场景 | 表达式长度 | 闭包树 | 快路径 | 加速 |
| --- | --- | --- | --- | --- |
| 球面（默认）·位置 | 94 | 5.06ms | 1.14ms | 4.4× |
| 球面+胀缩·速度 | 202 | 7.02ms | 0.75ms | 9.3× |
| 球面+转+胀缩+摆+升·速度 | 394 | 8.94ms | 1.18ms | 7.6× |
| 波纹面+胀缩·速度 | 632 | 11.93ms | 1.68ms | 7.1× |
| 混沌+胀缩+摆·速度 | 761 | 17.75ms | 2.21ms | 8.0× |

**表达式越长收益越大**（4.4× → 9.3×），而用户抱怨「卡」的全是胀缩、混沌这类 200~760 字符的长表达式。真实形状的 110 条表达式**现在 100% 走快路径**；随机用例里约 5% 回落（矩阵、解构赋值、`Quaterniond` 三类结构）。语义必须与闭包树逐位一致：int 除法/取模走带除零检查的 `$d`/`$m`、int 乘用 `Math.imul`、`double→int` 只走 `toInt`、Math 方法仍用 `java_math.js` 的实现。对拍：`_tools/tmp/diff_fast.mjs --random 40000` → 值一致 14226 / 异常一致 2428 / 不一致 0。

两个坑记在 [docs/造型库.md](docs/造型库.md) §四点八：宿主变量必须加 `$` 前缀（第一版用 `s` 当参数名，撞上用户写的 `s=a/n`，球面自转直接编译失败）；语句位置的赋值必须写成逗号表达式 `(a=1,b=2,value)`，分号塞进括号不是合法 JS。

已经落地的三条：**整段编译成原生 JS**（见上一段）、**几何读局部坐标**（`translationOf()` 生成 `tx/ty/tz`，几何运算只读 `lx/ly/lz`，否则平移量混进世界坐标会把整团拉塌——修前 `breath+drift` 跑 1000 tick 半径从 5.00 掉到 0.00）；**混沌轴与胀缩解耦**——换向幅度为 0 时跳过 13 条轴语句，只用平面旋转 4 条；胀缩表达式从 13 条 250 字符压到 8 条 202 字符（合并 `rr`/`ri`、无自转时不写三行恒等式）。球面仅胀缩 16.63 → 约 5.5ms/tick，波纹面 54.10 → 约 28~32ms/tick，行为逐位相同。

渲染侧的实测与 WebGL 通道见 [docs/造型库.md](docs/造型库.md) §四点七。

**游戏端帧率已测（2026-11-20）**，用新增的 `/particlex bench sweep`（`GET /bench` 读结构化结果）。实测环境 26.3 + Fabric API 0.165.2 + Iris 1.11.7 + ComplementaryReimagined，超平坦，无垂直同步：

| 场景 | tick | 帧 | fps |
|---|---|---|---|
| 16384 颗（落地 14352），无表达式 | 1.58ms | 4.97ms | 201 |
| 同上，光影关 | 1.96ms | 4.18ms | 239 |
| 16384 颗 + 真实最重造型（sphere 全开，1149 字符 / 20 次三角） | 4.69ms | 4.65ms | 182~232 |
| 131072 cap（落地 114723），无表达式 | 10.02ms | 21.56ms | 46 |

**结论：16384 上限并不是性能瓶颈**——满容量仍有 200 fps。真正的浪费在表达式求值：每条语句 0.20 ns/颗，但**每次 `sin`/`cos` 6.11 ns/颗（30 倍）**，而真实造型里 **57% 的函数调用只依赖时间 `t`、跟粒子无关**，每颗粒子都在重复算。完整方法与数据见 [engine/06-路线与验证.md](engine/06-路线与验证.md) §1.4。

硬边界（这些是确定的）：单组 16384 上限（`/particlex cap` 可调）、视频首帧 20000 像素上限、`conditional` 20 万格点上限。

---

## 文档

| 文档 | 内容 |
|---|---|
| [docs/colorBlock-调研报告.md](docs/colorBlock-调研报告.md) | 上游项目考古：谁做的、还能不能下载、架构什么样 |
| [docs/编辑器架构.md](docs/编辑器架构.md) | 四层架构设计（能力层/语义层/文档层/交互层），版本自适应的思路 |
| [docs/P0-交付说明.md](docs/P0-交付说明.md) | 网页预览器的验收记录与三个设计决定 |
| [docs/26.3-模组交付说明.md](docs/26.3-模组交付说明.md) | 游戏模组的实现范围、与上游的差异、实机验证结果、构建环境的坑 |
| [docs/指令规格提取.md](docs/指令规格提取.md) | 为什么指令表由一个 Java 解释器生成，以及它忠实于哪条语义 |
| [docs/场景编辑器.md](docs/场景编辑器.md) | 场景文档的数据模型、播放器语义、时间轴交互与 mcfunction 导出 |
| [docs/造型库.md](docs/造型库.md) | 面向不会写表达式的人的形状 + 滑杆入口，以及四处非显然的写法决定 |
| [docs/实机调试通道.md](docs/实机调试通道.md) | 模组内置的 HTTP 调试通道：六个端点、截图为什么不能在主线程等、它抓到的参数丢失 bug |
| [docs/游戏内使用指令.md](docs/游戏内使用指令.md) | 生成的指令怎么真的跑起来：聊天栏/命令方块/数据包 function/网页推送四条入口与三种长度上限 |
| [docs/交接文档.md](docs/交接文档.md) | **换人/换会话先看这份**：怎么跑起来、二十六个不能忘的技术事实、还没做的事、环境现状 |
| [docs/界面重设计与基础元素-待办.md](docs/界面重设计与基础元素-待办.md) | 下一轮界面重设计的待办：现状实测、官方案例能吸收的八条思路、新增圆形/多边形/正弦的实测表达式 |

另有一套**并行的第三条通道**：[engine/README.md](engine/README.md)——自研粒子引擎的设计与实验记录
（为什么现有实现有天花板、26.3 给了什么、新引擎长什么样、按什么顺序做、哪些已经跑起来了）。

它不改动 `web/`、`src/engine/`，也不改动 `mod/` 里任何一行现有代码：新增的
`mod/src/client/java/com/isgk/pc/client/engine/` 四个文件只用 Fabric 与 26.3 的公开接口
（`ParticleGroupRegistry` / `ParticleGroup.add` / `ParticleGroupRenderState.submit` /
`submitQuadParticleGroup`），现有四个 mixin 与 38 条指令一个都没碰。入口：

```mcfunction
/particlex engine spawn 20000 0    # 铺 20000 颗（超过原版 16384 上限），mode 0=正对相机
/particlex engine info             # 报告当前自研粒子的组、计数与图集 key
/particlex engine clear            # 清掉
/particlex engine channel 1        # 诊断开关：切到自建通道（光影下会消失）
```

实测：**容量天花板已经不在了**——`EG 100000` 全部入场，`stats` 里原版 `cap` 仍是 16384。

渲染走的是**原版 quad 通道**（`QuadParticleRenderState` + `submitQuadParticleGroup`），
不是自己写顶点。原因不是偷懒，是实测结论：Iris 用手写的 `coreShaderMap` 决定每条管线用哪个
光影程序，不在表里的管线**什么也不画**。同一批 2000 颗粒子，光影开着时原版通道正常且有光照，
同一帧切到自建通道就几乎完全消失（`/particlex engine channel 1` 可复现，细节见
[engine/04-渲染通道.md](engine/04-渲染通道.md) §3.6）。**顶点着色器展开与光影光照互斥。**

代价与收益：十万颗在光影下 26.1~26.9ms（30~34fps），约 216 ns/颗 —— 里面含光影自己的
shadow/gbuffer/泛光；关光影走自建通道时是 16.32ms（61fps）、约 79 ns/颗。

自研引擎相对原版粒子类拿到的四样东西（都不动现有 mixin）：**容量**（`add` 被覆盖）、
**任意朝向**（填完整四元数，不再受 `FacingCameraMode` 两档限制）、**自定义图集与 UV 矩形**、
**参数级自发光**（`getLightCoords` 按粒子返回）。**还没接的**是表达式——它目前只有自转。

另一块是**表达式批量化**（`/particlex bench expr`）：真实造型的表达式里有一半子表达式只依赖 `t`，
对同一次 tick 的每颗粒子是同一个数。切分器（`mod/src/main/java/com/isgk/pc/expr/ExpressionSplitter.java`）
在编译期把 AST 切成两段，批级一次求值、槽位广播给全部粒子：微基准实测 **206.8 → 118.8 ns/颗（省 42.6%）**，
且与原式逐字段一致；这一块不动 `CodeGen`，只给 `ParticleStruct` 加了 16 个槽位字段。

**但它没有设为默认路径**：游戏内交错对比（4000 颗，开/关各五次）tick 中位数 1.79 vs 1.76 ms，
差 1.7%，落在噪声里。原因是微基准里所有调用复用同一个 struct（槽位写在同一块缓存行），
而真实场景里每颗粒子各有 struct。开关留着、默认关着，详情见 `engine/06` §1.5.5。

---

## 环境依赖

| 用途 | 需要什么 |
|---|---|
| 网页预览 / JS 测试 | Node 20+（无 npm 依赖，不需要 `npm install`） |
| 构建模组 | JDK **25**（必须，loom 会拒绝更低的版本），且**必须在项目目录之外**（放工作区内会让 loom 把 zip 判定为只读） |
| 运行模组 | Minecraft 26.3 + Fabric Loader 0.20.1 + Fabric API 0.165.2+26.3 |

本机固定路径：`D:\Java\jdk-25`、`_tools/gradle-home`（`GRADLE_USER_HOME`，预置 gradle 9.8.2）。这套是可重建的，`_tools/` 1.1 GB 已 gitignore。

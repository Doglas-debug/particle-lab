# Particle Lab · Minecraft 粒子特效模组

在游戏里按 **M** 打开面板，拉滑杆就能变出形状；也可以敲指令，或者把指令塞进命令方块，
让它跟着红石一直转。

支持 **Minecraft 26.3 / Fabric**，纯客户端生效 —— 服务器不用装，单机、联机、别人的服务器里都能用。

> **图片还没收**：这一版先把位置留好，截图等专门抽时间补。要补哪些、放哪儿，见
> [`docs/images/README.md`](docs/images/README.md)。

---

## 这是什么

一句话：**把「一条粒子指令」变成屏幕上真能动的东西，并且让它好调。**

原版 `/particle` 只能撒点，形状、运动、颜色全得自己算。这个模组做了两件事：

- **一套能写表达式的粒子引擎**：位置、速度、颜色、寿命都能用 `sin`、`cos`、`t` 这些算出来，
  于是「心形」「螺旋」「四维超立方」都只是几行公式。
- **一个游戏内面板**：不用记参数，拉滑杆看效果，满意了点一下把指令复制走。

面板里的每一项都能对应到一条指令 —— 所以「先用面板调，再把指令贴进命令方块」是通的，
不会出现面板能做、指令做不到的情况。

<!-- 图片占位：docs/images/hero.png —— 游戏内效果 + 面板 -->

---

## 两种用法，挑一个

| 你想要 | 需要装什么 |
|---|---|
| **只在游戏里玩** | 只装模组。面板、指令、命令方块全都在模组里 |
| **还想在浏览器里画** | 模组 + 网页编辑器（同一套指令，网页上先看效果，再一键发给游戏） |

只装模组就够了 —— 面板是完整的编辑器，不是阉割版。

---

## 装

1. 装 **Fabric Loader 0.20.1+**（游戏版本 26.3），Java **25**。
2. 把 `particle-lab-0.2.4.jar` 和 `fabric-api-*.jar` 丢进 `.minecraft/mods/`。
3. 启动游戏，进世界，按 **M**。

分享包里带了 `安装模组.bat`，双击它会自动找 `.minecraft`、列出你装过的版本让你选，
省掉第 2 步。下载地址在 [Releases](https://github.com/Doglas-debug/particle-lab/releases/latest)。

<!-- 图片占位：docs/images/install.png —— 安装脚本列版本的那一屏 -->

装完进世界，聊天栏敲 `/particlex`，会列出所有子命令。

---

## 游戏内面板

按 **M** 打开（M 被别的模组占了会自动换成 J / U / Y / Z）。
也可以用指令 `/particlex panel` —— 面板键只在游戏里能用，指令在任何地方都能用。

<!-- 图片占位：docs/images/panel-shape.png —— 造型页 -->

面板分**两行九页** —— 上面一排五个是自研引擎（`/particlex engine`）的调参页，
下面一排是 ColorBlock 老通道和库、存取：

| 页 | 干什么 |
|---|---|
| **造型** | 选形状（球壳 / 环带 / 螺旋 / 星云 / 心形 / 星形 / 图元），拉半径、大小、颗数 |
| **力场** | 重力、阻力、风、波、涡流、引力 —— 让粒子动起来 |
| **外观** | 亮度、色相、饱和度、透明度、白化、拖尾、贴图、显示距离 |
| **表达式** | 直接写速度公式，比如 `vx=0.35` 或 `y=sin(t*0.1)*3` |
| **效果** | 九套现成配方，点一下直接出一整套（环绕 / 银河 / 喷泉 / 呼吸 / 隧道 / 文字 / 图片墙 / 下雨 / 扫过） |
| **轨迹** | 老通道的时间轴：位置 = f(t)，写进方块按红石触发 |
| **媒体** | 铺图片 / 铺文字 / 视频点阵 |
| **存取** | 导出成命令方块指令、存预设、复制粘贴参数、应用到方块 |
| **库** | 十八种几何形状（球面 / 圆柱 / 环面 / 螺旋 / 心形 / 玫瑰线 / 立方 / 四棱锥 / 波纹面 / 星系…），每种带自己的参数滑杆 |

底部六颗按钮：**铺 / 重铺**、**清空本组**、**大窗**（铺满整个屏幕，一页放得下）、
**淡化**（底色三档变透明，能透过面板看粒子）、**滑杆 / 填数**（同一参数换输入方式）、**关面板**。

### 把效果钉在世界里：粒子生成器

面板好用，但一关就没了 —— 它只是把粒子铺在空气里。想让某个位置上一直有，
就放一块**粒子生成器**（`particle-lab:particle_block`）：

1. **拿到它**：创造模式「功能方块」页，或 `/give @s particle-lab:particle_block`，
   或在工作台里用**紫水晶碎片 + 萤石粉**合成。
2. **放在想让粒子出现的地方** —— 原点就是这块方块，不用再算坐标。
3. **空手右键它**，面板直接在它上面打开。
4. 调完，点存取页最上面的 **「应用到此方块」**。1 秒后粒子出现。

<!-- 图片占位：docs/images/panel-block.png —— 右键方块后打开的面板 + 应用按钮 -->

三件要知道的事：

- **参数存在世界里**：方块实体存的就是那串 `particlex engine batch "..." "..."`，
  重开游戏还在，不跟着面板走。
- **每 20 tick 重发一次租约**：服务端把参数发给 64 格内的玩家，客户端没变只续期、改了才重铺。
  所以同一个方块不会一层层叠加，也不需要命令方块。
- **走远或拆掉就消失**：3 秒收不到租约，客户端自己清组。走回来、重新进范围，效果自己回来。

一个方块一个效果，租约名按坐标来，放两块不会串。

### 一个必须先知道的事：有的滑杆立刻生效，有的要重铺

| 类型 | 有哪些 | 什么时候生效 |
|---|---|---|
| **立刻** | 亮度、色相、饱和度、自转速度、呼吸幅度、力场各项 | 拖到哪儿，场上粒子当场就变 |
| **下次生成** | 颗数、粒子大小、贴图、模式、光照 | 改完要点一次「铺 / 重铺」 |

这不是没做好 —— 位置和大小是**生成那一刻就烤进每颗粒子**的，改完只能重新铺一遍才看得到。
力场是每 tick 作用的，所以能立刻改。

### 图元里那三个奇怪的名字

「图元」一栏有 15 个：圆环、三角、五边、正弦、立方、四面、环面、球体、波面、晶体、
心形、星形，加上 **超立方**（tesseract）、**十六胞**（cell16）、**廿四胞**（cell24）。

后三个是四维形体在三维里的投影，会自己转 —— 看着像一堆线在互相穿过，那是正常的。

<!-- 图片占位：docs/images/panel-prims.png —— 图元那一排 + 一个四维形体 -->

### 导出成命令方块

存取页最上面两颗按钮把「坐标原点」钉住：

- **原点=准星方块** —— 看着哪个方块就用哪个方块的中心（往上补一格）。
  命令方块挂在墙上、人站在两步之外时，按玩家算出来的中心永远不是方块那儿。
- **原点=玩家** —— 按你站的位置和朝向算。

然后两颗复制按钮：

| 按钮 | 给哪种方块 |
|---|---|
| **复制指令 · 脉冲方块** | 红石触发一次的脉冲方块 |
| **复制指令 · 循环方块（一直动）** | 保持开启的循环方块 |

**别混用**：循环方块里放脉冲那条，每 tick 重跑一遍，上一批还没清完又铺一批 ——
表现就是同样的形状一层层叠上去。

---

## 敲指令

指令分两族，别搞混：

| 前缀 | 是什么 |
|---|---|
| `/particlex ...` | 原版粒子通道：`normal` / `parameter` / `conditional` / `image` / `text` / `video` 等 |
| `/particlex engine ...` | 自带引擎：形状更多、能加力场、能写表达式 |

下面都只说引擎那族。

### 生成

```
/particlex engine spawn              视线前方一团光点（200 颗）
/particlex engine prim heart 700 3   立体心形
/particlex engine gallery            六种形状排成一堵墙，各占一组
/particlex engine clear              清掉当前分组
```

`prim` 的 15 种：`circle triangle pentagon sine cube tetra torus ball wave crystal
heart3d star3d tesseract cell16 cell24`。

### 让它动

```
/particlex engine spin 30            自转（度/秒）
/particlex engine gravity 0.3        重力
/particlex engine vortex 0.8 6 40    涡流：内圈快、外圈慢
/particlex engine breathe 12         呼吸
/particlex engine collide 1          落地碰撞
/particlex engine forces clear       一次清掉所有力场
```

### 调外观

```
/particlex engine color 300 140      换色（色相 / 饱和度）
/particlex engine lum 150            亮度
/particlex engine life 400 40 120 0.1 smooth   寿命：淡入、淡出、末端尺寸、曲线
/particlex engine range 64 128       远处不画（性能）
```

### 管理

```
/particlex engine info               在场多少颗、当前分组
/particlex engine bbox               包围盒（调形状最有用）
/particlex engine group a            切分组
/particlex engine clear all          全清
```

全部子命令和参数以 `/particlex engine` 的补全为准，完整表在
[`docs/引擎粒子指令手册.md`](docs/引擎粒子指令手册.md)。

---

## 几条能直接抄的配方

每条都是整行，粘进聊天栏就行（聊天栏 256 字符以内）。

**会呼吸的光墙**

```
/particlex engine prim wave 4000 2
/particlex engine breathe 12
/particlex engine color 190 130
```

**悬浮的紫金心，慢慢自转**

```
/particlex engine color 300 140
/particlex engine spin 8
/particlex engine prim heart3d 900 4
```

**银河：星云 + 差速涡流 + 中心引力**

```
/particlex engine nebula 2600 2
/particlex engine vortex 0.8 6 40
/particlex engine attract 0.25 2
```

**一堆粒子倒下来砸在地上**

```
/particlex engine prim ball 1200 1.5
/particlex engine collide 1 0.45 0.8 0.5
/particlex engine zone 24
/particlex engine gravity 0.30
/particlex engine drag 0.985
```

顺序有讲究：**先 `zone` 再 `gravity`**。反过来粒子已经在自由落体，再开作用域也拦不住已有的速度。

**只在远处发光的一圈**

```
/particlex engine prim torus 1500 2
/particlex engine atten 40
/particlex engine lum 150
/particlex engine spin 10
```

**定时升起又落下的光柱**

```
/particlex engine prim sine 800 2
/particlex engine life 400 40 120 0.1 smooth
/particlex engine gravity 0.05
```

<!-- 图片占位：docs/images/recipe-galaxy.png —— 银河那张配方跑出来的效果 -->

---

## 放进命令方块

`/particlex` 是**客户端**指令，命令方块在服务端执行 —— 直接往方块里写 `particlex ...`
一点反应都没有，也不报错。中间要过一条桥：

```
particlexs run  <目标玩家>  <客户端指令...>
```

**脉冲方块（红石触发一次）用 `run`：**

```
/setblock ~ ~ ~ command_block{auto:1b,Command:"particlexs run @p particlex engine prim heart3d 900 4"} replace
```

**循环方块（保持开启）用 `keep`，不要用 `run`：**

```
/particlexs keep @a[distance=..64] heart  particlex engine batch "origin -37 166 -70" "ring 150 2" "spin 30"
```

`run` 每 tick 把整串指令重跑一遍，而指令里几乎必然带 `clear`，于是粒子每 tick 被清空重铺 ——
颗数看着是对的，但每一颗都停在第 0 帧：呼吸不动、自转不转、重力不下落。
`keep` 的语义是「同一份内容只执行一次，之后每次收到只是续期」，内容改了才重铺。

`keep` 还有两条：**3 秒没收到就收手**（清掉这组粒子、丢掉租约，方块被拆掉后靠它收场），
**租约名就是组名**（客户端加前缀 `lease-`，不会和你手敲的粒子混）。

`@a[distance=..64]` 控制范围：只有 64 格内的玩家会收到，走远自然消失。
`particlexs` 要权限等级 2（命令方块的默认权限正好是 2）。

面板的「复制指令 · 循环方块」生成的就是这种，参数已经按 `engine batch` 拼好，直接贴。

做成数据包函数也行，注意**函数文件里不能有前导斜杠**：

```mcfunction
# data/<命名空间>/function/effect.mcfunction
particlexs run @p particlex engine clear
particlexs run @p particlex engine prim heart3d 900 4
particlexs run @p particlex engine spin 10
```

---

## 别人看得到吗

**看不到，除非他也装了这个模组。** 粒子是每个客户端本地生成的，服务器不用装，
但也没有「一个人生成、全服观看」的机制。

想给别人看，把指令发给他，让他自己敲一遍。

---

## 还想在浏览器里画

网页编辑器是同一套指令的可视化编辑器：左边选造型和配方，中间拖拽旋转，
右边实时生成指令，还能一键发给正在运行的游戏。

它和模组是**两套东西**，互不依赖：

- 只想在游戏里玩 → 装模组就够了，网页这一段可以跳过。
- 想在浏览器里先调、再推给游戏 → 用分享包里的 `启动编辑器.bat`。

网页版只覆盖原版粒子通道（`/particlex normal` 等），
引擎那族（`/particlex engine`）目前只能在游戏里调。

源码和开发说明见 [`docs/项目技术总览.md`](docs/项目技术总览.md)。

---

## 常见问题

**按 M 没反应**
面板键被别的模组占了会自动改绑，试试 J / U / Y / Z；或者直接敲 `/particlex panel`。
只有进了世界才能开，标题界面不行。

**改了滑杆没变化**
颗数、大小、贴图、模式这几项要重铺才生效，点底部的「铺 / 重铺」。

**粒子只在原地不动**
看看是不是在循环方块里用了 `run`，换成 `keep`。

**聊天栏粘不进长指令**
聊天栏硬上限 256 字符，不是截断 bug。改用命令方块（32500 字符）或者拆成几条。

**`/particlex` 说没有这个命令**
装的版本不对，或者启动的不是 Fabric 版本。

**`clear` 没清干净**
`clear` 只清当前分组，`engine clear all` 才是全清。

**图片 / 视频怎么用**
在游戏工作目录下建两个文件夹，指令里只写文件名：

```
<游戏目录>\particleImages\     图片
<游戏目录>\particleVideos\     视频（H.264 的 mp4）
```

解码库模组自带，不用另装。

---

## 文档

| 想看什么 | 去哪 |
|---|---|
| 每条引擎指令的完整参数 | [`docs/引擎粒子指令手册.md`](docs/引擎粒子指令手册.md) |
| 游戏里怎么用、有哪些坑 | [`docs/引擎粒子-游戏内使用指南.md`](docs/引擎粒子-游戏内使用指南.md) |
| 原版粒子通道（`normal` / `parameter` / `image` …） | [`docs/游戏内使用指令.md`](docs/游戏内使用指令.md) |
| 18 个造型怎么调 | [`docs/造型库.md`](docs/造型库.md) |
| 网页编辑器与命令方块推送 | [`docs/项目技术总览.md`](docs/项目技术总览.md) |
| 改代码、跑测试、目录结构 | [`docs/项目技术总览.md`](docs/项目技术总览.md) |
| **改另一个版本之前先看这个** | [`docs/跨版本功能对照.md`](docs/跨版本功能对照.md) |
| 这个项目反复出过哪些问题、为什么 | [`docs/复盘-反复出现的问题.md`](docs/复盘-反复出现的问题.md) |

---

## 许可

MIT。指令语法对齐 [colorBlock](https://mc.ecylt.top/) 与它的现代续作
[hackermdch/ExParticle](https://github.com/hackermdch/ExParticle)。

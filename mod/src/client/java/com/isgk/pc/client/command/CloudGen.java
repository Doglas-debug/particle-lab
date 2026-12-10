package com.isgk.pc.client.command;

import com.isgk.pc.client.ClientMessages;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * 游戏内从一张图生成点云：起一个本机的 python 跑 {@code tools/img2cloud.py}。
 *
 * <h2>为什么是「调外部脚本」而不是把深度模型塞进模组</h2>
 * 模型（da2-small）95MB，加上 torch 与 transformers，压缩包也过不了几百 MB；
 * 而这条链路只在开发机上用得住 —— 发布出去的模组没有 python、也没有模型目录。
 * 所以它是一条<b>开发期便利通道</b>：读本机配置，跑得起来就跑，跑不起来明确报「去配哪里」，
 * 绝不假装能用。
 *
 * <h2>配置</h2>
 * {@code config/particle-lab/cloudgen.properties}，首次生成点云时自动写出来：
 * <pre>
 *   python=            # 留空用 PATH 上的 python
 *   script=            # img2cloud.py 的绝对路径
 *   model=             # 深度模型目录；留空用脚本自己的默认值
 *   points=8000        # 目标点数（命令行/面板不传时用这个）
 *   height=24          # 总高度（格），对应 --depth-range
 *   timeout=240        # 秒
 * </pre>
 *
 * <h2>线程</h2>
 * 生成要几秒到几十秒（第一次还要加载 torch），必须放后台。主线程只在最后收一次
 * 结果、刷一次面板 —— 与视频解码那条通道同样的做法。
 */
public final class CloudGen {
    /** 与 {@code img2cloud.py --mode} 一一对应；面板上的芯片也用这份顺序。 */
    public static final String[] MODES = {"edge", "layer", "relief", "silhouette"};
    public static final String[] MODE_LABELS = {"边缘线", "分层精简", "连续浮雕", "剪影挤出"};
    /** 点数与高度不给时的默认值，与下面 {@link #defaults()} 里写进配置的一致。 */
    public static final int DEFAULT_POINTS = 8000;
    public static final double DEFAULT_HEIGHT = 24.0;
    /** 子进程输出最多留这么多字节：只用来回一句结果与写日志，不必全留。 */
    private static final int LOG_LIMIT = 64 * 1024;

    private static volatile boolean running;

    private CloudGen() {
    }

    public static boolean isRunning() {
        return running;
    }

    /**
     * 起一个后台生成任务。立刻返回，结果通过聊天栏与 {@code onSuccess} 回。
     *
     * @param image     图片文件名（在 {@code particleImages} 下）或绝对路径
     * @param mode      {@link #MODES} 里的一项
     * @param points    目标点数；{@code <= 0} 用配置里的 {@code points}
     * @param height    总高度（格），对应 {@code --depth-range}；{@code <= 0} 用配置里的 {@code height}
     * @param onSuccess 成功后在主线程回调，参数是写出来的点云文件名（不含目录）
     * @return 是否真的起了后台任务（{@code false} 时已经用聊天栏说过原因）
     */
    public static boolean start(String image, String mode, int points, double height,
                                Consumer<String> onSuccess) {
        if (running) {
            ClientMessages.warn("上一次生成还没结束，等它跑完（进度看聊天栏）。");
            return false;
        }
        String name = image == null ? "" : image.trim();
        if (name.isEmpty()) {
            ClientMessages.warn("要先选一张图片。");
            return false;
        }
        File source = new File(ImageUtil.IMAGE_DIR, name);
        if (!source.isFile()) {
            // 也允许直接给绝对路径：命令行 cloudgen 用起来方便
            source = new File(name);
        }
        if (!source.isFile()) {
            ClientMessages.warn("找不到图片：" + name + "（放 " + ImageUtil.IMAGE_DIR.getPath() + " 下）");
            return false;
        }

        Properties config = loadConfig();
        String python = config.getProperty("python", "").trim();
        if (python.isEmpty()) {
            python = "python";
        }
        String script = resolveScript(config);
        if (script == null) {
            ClientMessages.warn("找不到 img2cloud.py。在 " + configPath()
                    + " 里写 script=<绝对路径>。");
            return false;
        }
        int timeout = parseInt(config.getProperty("timeout", ""), 240);
        // 命令行/面板没点名就用配置里的默认值：点数与高度都是「不常改、改了要一致」的量，
        // 摆在参数里会让每条命令都带两个魔法数字。
        int targetPoints = points > 0 ? points : parseInt(config.getProperty("points", ""), DEFAULT_POINTS);
        double depthRange = height > 0 ? height : parseDouble(config.getProperty("height", ""), DEFAULT_HEIGHT);
        String output = uniqueOutput(stem(name));

        List<String> command = new ArrayList<>();
        command.add(python);
        command.add(script);
        command.add(source.getPath());
        command.add("-o");
        command.add(new File(CloudUtil.CLOUD_DIR, output).getAbsolutePath());
        command.add("--mode");
        command.add(mode);
        command.add("--points");
        command.add(String.valueOf(targetPoints));
        command.add("--depth-range");
        command.add(String.valueOf(depthRange));
        String model = config.getProperty("model", "").trim();
        if (!model.isEmpty() && new File(model).isDirectory()) {
            command.add("--model");
            command.add(model);
        }

        running = true;
        ClientMessages.info("开始生成点云：" + name + " → " + output + "（" + mode + "，约 "
                + targetPoints + " 点，最多等 " + timeout + " 秒）");
        Thread worker = new Thread(() -> run(command, timeout, output, onSuccess),
                "particle-lab-cloudgen");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    private static void run(List<String> command, int timeout, String output,
                            Consumer<String> onSuccess) {
        boolean ok = false;
        String report;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(true);
            builder.directory(FabricLoader.getInstance().getGameDir().toFile());
            // python 往管道里写字时用系统编码（本机 cp936），不点名 UTF-8 就会变成乱码进聊天栏
            builder.environment().put("PYTHONIOENCODING", "utf-8");
            Process process = builder.start();
            // 必须边跑边读：管道缓冲约 4KB，脚本出错时 traceback 能超过它，
            // 等进程退出再读会让子进程卡在写满的管道上 —— 症状是「超时」而不是报错。
            String[] captured = new String[1];
            Thread drain = new Thread(() -> captured[0] = readCapped(process.getInputStream()),
                    "particle-lab-cloudgen-log");
            drain.setDaemon(true);
            drain.start();
            if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                drain.join(2000);
                report = "生成超时（" + timeout + " 秒）——模型第一次加载会慢，"
                        + "调大 " + configPath() + " 里的 timeout。";
            } else {
                drain.join(2000);
                String text = captured[0] == null ? "" : captured[0];
                appendLog(text);
                int code = process.exitValue();
                if (code == 0) {
                    ok = new File(CloudUtil.CLOUD_DIR, output).isFile();
                    report = ok ? "点云已生成：" + output + "（" + summarize(text) + "）"
                            : "脚本说跑完了，但没写出 " + output + "。";
                } else {
                    report = "生成失败（退出码 " + code + "）：" + tail(text, 3);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            report = "生成被中断。";
        } catch (IOException e) {
            report = "起不了 python（" + e.getMessage() + "）：在 " + configPath()
                    + " 里把 python 写成解释器的绝对路径。";
        }
        boolean success = ok;
        String message = report;
        Minecraft.getInstance().execute(() -> {
            running = false;
            if (success) {
                ClientMessages.info(message);
                if (onSuccess != null) {
                    onSuccess.accept(output);
                }
            } else {
                ClientMessages.warn(message);
            }
        });
    }

    /** 读子进程输出：留最前面的 64KB，其余照样读掉丢弃（不读会把子进程堵住）。 */
    private static String readCapped(InputStream in) {
        ByteArrayOutputStream kept = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        try (in) {
            int n;
            while ((n = in.read(chunk)) > 0) {
                if (kept.size() < LOG_LIMIT) {
                    kept.write(chunk, 0, Math.min(n, LOG_LIMIT - kept.size()));
                }
            }
        } catch (IOException ignored) {
            // 被 destroyForcibly() 掐掉时读端会抛；此时结论已经定了（超时）
        }
        return kept.toString(StandardCharsets.UTF_8);
    }

    /** 输出目录里不重名：{@code 图名.txt} 已存在就 {@code 图名_2.txt}。 */
    private static String uniqueOutput(String stem) {
        String name = stem + ".txt";
        for (int n = 2; n < 1000 && new File(CloudUtil.CLOUD_DIR, name).exists(); n++) {
            name = stem + "_" + n + ".txt";
        }
        return name;
    }

    private static String stem(String image) {
        String base = new File(image).getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        // 路径分隔符与空白在文件名里是合法的，但会让命令行不好复制，换成下划线
        base = base.replaceAll("[\\\\/\\s]+", "_");
        return base.isEmpty() ? "cloud" : base;
    }

    private static String resolveScript(Properties config) {
        String raw = config.getProperty("script", "").trim();
        if (!raw.isEmpty()) {
            return new File(raw).isFile() ? raw : null;
        }
        File guess = new File("tools/img2cloud.py");
        return guess.isFile() ? guess.getAbsolutePath() : null;
    }

    private static String summarize(String text) {
        // 末行形如「写 xxx.txt：8000 点，外接 12.3×8.0×2.1 格」
        for (int i = text.length() - 1; i >= 0; i--) {
            if (text.charAt(i) == '\n' && text.substring(i + 1).trim().isEmpty()) {
                continue;
            }
            if (text.charAt(i) == '\n') {
                return text.substring(i + 1).trim();
            }
        }
        return text.trim();
    }

    private static String tail(String text, int lines) {
        String[] all = text.trim().split("\n");
        int from = Math.max(0, all.length - lines);
        StringBuilder out = new StringBuilder();
        for (int i = from; i < all.length; i++) {
            if (out.length() > 0) {
                out.append(" | ");
            }
            out.append(all[i].trim());
        }
        return out.length() == 0 ? "（没有输出）" : out.toString();
    }

    private static void appendLog(String text) {
        try {
            Path dir = FabricLoader.getInstance().getConfigDir().resolve("particle-lab");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("cloudgen.log"), text + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // 日志是附加物，写不进去不影响已经生成的点云
        }
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("particle-lab")
                .resolve("cloudgen.properties");
    }

    private static Properties loadConfig() {
        Properties props = new Properties();
        Path file = configPath();
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                ClientMessages.warn("读不了 " + file + "，用默认值：" + e.getMessage());
                return defaults();
            }
            return props;
        }
        Properties created = defaults();
        try {
            Files.createDirectories(file.getParent());
            try (var out = Files.newOutputStream(file)) {
                created.store(out, "游戏内调 python 生成点云（tools/img2cloud.py）。"
                        + "换台机器就把 script / model 改成自己的路径。");
            }
        } catch (IOException e) {
            ClientMessages.warn("写不了默认配置 " + file + "：" + e.getMessage());
        }
        return created;
    }

    private static Properties defaults() {
        Properties props = new Properties();
        props.setProperty("python", "");
        // 本机开发路径：文件不存在时 start() 会明确报错并指出改哪里，不会静默失败
        props.setProperty("script", "E:/Minecraft-Particle/tools/img2cloud.py");
        props.setProperty("model", "E:/Minecraft-Particle/_tools/models/da2-small");
        props.setProperty("points", String.valueOf(DEFAULT_POINTS));
        props.setProperty("height", String.valueOf((int) DEFAULT_HEIGHT));
        props.setProperty("timeout", "240");
        return props;
    }

    private static double parseDouble(String value, double fallback) {
        try {
            double parsed = Double.parseDouble(value.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}

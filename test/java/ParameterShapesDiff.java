import com.isgk.pc.client.shapes.ParameterShapes;
import com.isgk.pc.client.shapes.ParameterShapes.Param;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * {@code test/diff_cb_shapes.mjs} 的 Java 一侧：把造型库拼出来的指令交给脚本，和 JS 那边逐字比。
 *
 * <p>不进 gradle 工程，由脚本用 javac 现编（连同 {@code ParameterShapes} 那三个文件），
 * 所以这里只能用纯 JDK，不能 import 任何游戏类。
 *
 * <p>两种用法：
 * <pre>
 *   java ParameterShapesDiff --describe   打印参数表后退出
 *   java ParameterShapesDiff              每行读一个用例，每行回一条结果
 * </pre>
 *
 * <p>用例一行：{@code 形状id \t 键=值 \t 键=值 …}；值长得像数就是数，否则按字符串（选项、粒子名、颜色）。
 * 回一行：{@code OK \t 指令} 或 {@code ERR \t 异常类: 消息}。
 *
 * <p>参数表一行一种：
 * <pre>
 *   S  形状id  形状名
 *   P  形状id  键  N  min  max  step  默认值          数值滑杆
 *   P  形状id  键  C  选项1,选项2,…  默认值           选项芯片
 *   C  形状id  键  默认值                            通用参数在这个形状上的默认值
 * </pre>
 * 通用参数自己的那一行形状id 写 {@code -}。
 */
public class ParameterShapesDiff {
    private static final Pattern NUMBER = Pattern.compile("-?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?");

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        if (args.length > 0 && args[0].equals("--describe")) {
            describe(out);
            return;
        }
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            try {
                int shape = ParameterShapes.indexOf(parts[0]);
                if (shape < 0) {
                    throw new IllegalArgumentException("没有这个形状：" + parts[0]);
                }
                ParameterShapes.Values values = new ParameterShapes.Values();
                // 组名在 Java 那边是 build 的入参、不在 Values 里；用例行里写成 group=…，这里取出来
                String group = null;
                for (int k = 1; k < parts.length; k++) {
                    int eq = parts[k].indexOf('=');
                    String key = parts[k].substring(0, eq);
                    String value = parts[k].substring(eq + 1);
                    if (key.equals("group")) {
                        group = value;
                    } else if (NUMBER.matcher(value).matches()) {
                        values.setNum(key, Double.parseDouble(value));
                    } else {
                        values.setStr(key, value);
                    }
                }
                ParameterShapes.Result result = ParameterShapes.build(shape, values, "~ ~ ~", group);
                out.println("OK\t" + result.command());
            } catch (RuntimeException e) {
                out.println("ERR\t" + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
    }

    private static void describe(PrintStream out) {
        for (int shape = 0; shape < ParameterShapes.COUNT; shape++) {
            out.println("S\t" + ParameterShapes.id(shape) + "\t" + ParameterShapes.name(shape));
            for (Param param : ParameterShapes.params(shape)) {
                out.println(paramLine(ParameterShapes.id(shape), param));
            }
            for (Param param : ParameterShapes.commonParams()) {
                if (!param.isChoice()) {
                    out.println("C\t" + ParameterShapes.id(shape) + "\t" + param.key() + "\t"
                            + ParameterShapes.commonDefault(shape, param.key()));
                }
            }
        }
        for (Param param : ParameterShapes.commonParams()) {
            out.println(paramLine("-", param));
        }
        // 运动参数也是「每个形状都能调」的通用项，网页侧那 21 根滑杆就是它。
        // 漏掉这一半的话，对拍只覆盖外观、不覆盖运动 —— 而运动是后来才搬过来的，
        // 正是最需要盯的那一半。
        for (Param param : ParameterShapes.motionParams()) {
            out.println(paramLine("-", param));
        }
    }

    private static String paramLine(String id, Param param) {
        if (param.isChoice()) {
            return "P\t" + id + "\t" + param.key() + "\tC\t" + String.join(",", param.choices()) + "\t"
                    + param.choiceValue((int) param.value());
        }
        return "P\t" + id + "\t" + param.key() + "\tN\t" + param.min() + "\t" + param.max() + "\t" + param.step()
                + "\t" + param.value();
    }
}

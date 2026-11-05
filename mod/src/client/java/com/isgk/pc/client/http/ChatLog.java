package com.isgk.pc.client.http;

import java.util.ArrayList;
import java.util.List;

/**
 * 最近的聊天栏内容，带单调递增的序号。
 *
 * <p><b>为什么要在模组里存一份，而不是继续读 latest.log：</b>
 * 原来验证一条指令要看"聊天栏说了什么"，只能去尾部读游戏日志文件。那条路有三个问题：
 * 一是要按字节偏移记住上次读到哪，多处并发读就错位；二是日志落盘有缓冲延迟，
 * 读早了拿不到、读晚了混进别的行；三是日志里还有大量与验证无关的行要过滤。
 * 这里在消息进入聊天栏的同一处截获，序号单调，读的人只要带上 {@code since} 就只拿到新增的。
 *
 * <p>截获点选的是 {@code ChatComponent.logChatMessage} —— 那是原版把消息写进日志的同一个方法，
 * 所以这里的内容与"玩家在聊天栏看到的"逐字一致（含 {@code /particlex stats} 的回显）。
 */
public final class ChatLog {
    /** 只保留最近这么多行。验证场景下够用，也不会因为挂机刷屏把内存吃光。 */
    private static final int CAPACITY = 2000;

    private static final Object LOCK = new Object();
    private static final String[] LINES = new String[CAPACITY];

    /** 已经写进环里的总条数（从 0 开始，永不回退）。序号＝写这条时的计数。 */
    private static long written;

    /** 环被覆盖后，最老一条还在的序号。读的人若 {@code since} 小于它，说明中间丢了。 */
    private static long oldest;

    private ChatLog() {
    }

    public static void add(String line) {
        if (line == null) {
            return;
        }
        synchronized (LOCK) {
            LINES[(int) (written % CAPACITY)] = line;
            written++;
            if (written - oldest > CAPACITY) {
                oldest = written - CAPACITY;
            }
        }
    }

    /** 当前最新序号（下一条消息的序号就是它）。 */
    public static long cursor() {
        synchronized (LOCK) {
            return written;
        }
    }

    /**
     * 取序号 ≥ {@code since} 的行。
     *
     * @return 结果按序号升序；若请求的起点已被覆盖，最前面会先给出 {@code (dropped N)} 之类的说明
     *     由调用方自行判断
     */
    public static List<String> since(long since) {
        synchronized (LOCK) {
            long from = Math.max(since, oldest);
            // 起点超过末尾（客户端拿着旧序号问未来）时 written - from 是负数，
            // 直接拿来当初始容量会抛 Illegal Capacity: -1 —— 这里必须先夹到 0。
            int size = (int) Math.max(0L, Math.min(written - from, CAPACITY));
            List<String> out = new ArrayList<>(size);
            if (since < oldest) {
                out.add("[particle-lab] 中间有 " + (oldest - since) + " 行已被覆盖");
            }
            for (long i = from; i < written; i++) {
                out.add(LINES[(int) (i % CAPACITY)]);
            }
            return out;
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            for (int i = 0; i < CAPACITY; i++) {
                LINES[i] = null;
            }
            oldest = written;
        }
    }
}

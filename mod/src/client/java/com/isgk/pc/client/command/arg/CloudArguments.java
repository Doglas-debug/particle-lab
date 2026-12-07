package com.isgk.pc.client.command.arg;

import com.isgk.pc.client.command.CloudUtil;
import java.util.Arrays;
import java.util.Collection;

/**
 * 点云文件名的补全数据源。
 *
 * <p>单独抽出来是为了让 {@link WordArgumentType#cloudFiles()} 保持零参 —— 命令规格提取器
 * 只会求值「类.方法()」这种最简形态，参数里塞 lambda 它解析不了。
 */
public final class CloudArguments {
    private CloudArguments() {
    }

    public static Collection<String> names() {
        return Arrays.asList(CloudUtil.getClouds());
    }
}

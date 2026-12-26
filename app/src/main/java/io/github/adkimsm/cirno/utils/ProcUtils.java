package io.github.adkimsm.cirno.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;

import io.github.adkimsm.cirno.log.Log;

public class ProcUtils {
    public static final long UNKNOWN_START_TIME = -1L;

    private ProcUtils() {}

    public static boolean isAlive(int pid) {
        return pid > 0 && new File("/proc/" + pid).exists();
    }

    public static long readStartTime(int pid) {
        if (pid <= 0)
            return UNKNOWN_START_TIME;

        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/stat"))) {
            return parseStartTime(reader.readLine());
        } catch (IOException | SecurityException ignored) {
            return UNKNOWN_START_TIME;
        }
    }

    static long parseStartTime(String statLine) {
        if (statLine == null || statLine.isEmpty())
            return UNKNOWN_START_TIME;

        // 进程名被圆括号包裹且可能含空格/右括号，从最后一个 ')' 后解析数字字段：
        // 第 3 字段(state)为 index 0，第 22 字段(starttime)为 index 19。
        int close = statLine.lastIndexOf(')');
        if (close < 0 || close + 2 >= statLine.length())
            return UNKNOWN_START_TIME;

        String[] rest = statLine.substring(close + 2).trim().split("\\s+");
        if (rest.length <= 19)
            return UNKNOWN_START_TIME;

        try {
            long value = Long.parseLong(rest[19]);
            return value >= 0L ? value : UNKNOWN_START_TIME;
        } catch (NumberFormatException ignored) {
            return UNKNOWN_START_TIME;
        }
    }

    public static boolean matchesInstance(int pid, long recordedStartTime) {
        return sameInstance(recordedStartTime, readStartTime(pid));
    }

    static boolean sameInstance(long recorded, long observed) {
        return recorded >= 0L && recorded == observed;
    }

    public static String readCgroupV2Path(int pid) {
        if (pid <= 0)
            return null;
        return parseCgroupV2Path(RWUtils.readText("/proc/" + pid + "/cgroup"));
    }

    static String parseCgroupV2Path(String cgroupContent) {
        if (cgroupContent == null || cgroupContent.isEmpty())
            return null;

        for (String line : cgroupContent.split("\n")) {
            String[] parts = line.split(":", 3);
            if (parts.length == 3 && "0".equals(parts[0].trim()) && parts[1].trim().isEmpty()) {
                String path = parts[2].trim();
                if (path.startsWith("/"))
                    return path;
            }
        }
        return null;
    }

    public static String readWchan(int pid) {
        if (pid <= 0)
            return null;

        File file = new File("/proc/" + pid + "/wchan");
        if (!file.exists() || !file.canRead())
            return null;

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? null : line.trim();
        } catch (IOException e) {
            Log.w("Failed to read wchan for pid " + pid, e);
            return "";
        }
    }
}

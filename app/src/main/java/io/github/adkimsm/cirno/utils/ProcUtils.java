package io.github.adkimsm.cirno.utils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.StringReader;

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

    public static boolean isProcessDeadOrZombie(int pid) {
        if (pid <= 0)
            return true;

        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/stat"))) {
            char state = parseStatState(reader.readLine());
            return state == '\0' || state == 'Z' || state == 'X' || state == 'x';
        } catch (IOException | SecurityException ignored) {
            return true;
        }
    }

    static char parseStatState(String statLine) {
        if (statLine == null || statLine.isEmpty())
            return '\0';

        int close = statLine.lastIndexOf(')');
        if (close < 0)
            return '\0';

        int idx = close + 1;
        while (idx < statLine.length() && Character.isWhitespace(statLine.charAt(idx))) {
            idx++;
        }
        return idx < statLine.length() ? statLine.charAt(idx) : '\0';
    }

    public static int[] readUidAndPpid(int pid) {
        if (pid <= 0)
            return null;

        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/status"))) {
            return parseStatusUidAndPpid(reader);
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    static int[] parseStatusUidAndPpid(String statusContent) {
        if (statusContent == null || statusContent.isEmpty())
            return null;

        try (BufferedReader reader = new BufferedReader(new StringReader(statusContent))) {
            return parseStatusUidAndPpid(reader);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static int[] parseStatusUidAndPpid(BufferedReader reader) throws IOException {
        int uid = -1;
        int ppid = -1;
        String line;
        while ((line = reader.readLine()) != null) {
            if (uid < 0 && line.startsWith("Uid:")) {
                uid = parseFirstIntAfterColon(line);
            } else if (ppid < 0 && line.startsWith("PPid:")) {
                ppid = parseFirstIntAfterColon(line);
            }
            if (uid >= 0 && ppid >= 0) {
                return new int[]{uid, ppid};
            }
        }
        return null;
    }

    private static int parseFirstIntAfterColon(String line) {
        int colon = line.indexOf(':');
        if (colon < 0 || colon + 1 >= line.length())
            return -1;
        String rest = line.substring(colon + 1).trim();
        if (rest.isEmpty())
            return -1;
        int end = 0;
        while (end < rest.length() && !Character.isWhitespace(rest.charAt(end))) {
            end++;
        }
        try {
            int value = Integer.parseInt(rest.substring(0, end));
            return value >= 0 ? value : -1;
        } catch (NumberFormatException ignored) {
            return -1;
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

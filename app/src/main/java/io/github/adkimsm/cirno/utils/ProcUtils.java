package io.github.adkimsm.cirno.utils;

public class ProcUtils {
    public static final long UNKNOWN_START_TIME = -1L;

    private ProcUtils() {}

    public static boolean isAlive(int pid) {
        return pid > 0 && RWUtils.pathExists("/proc/" + pid);
    }

    public static long readStartTime(int pid) {
        if (pid <= 0)
            return UNKNOWN_START_TIME;
        return parseStartTime(RWUtils.readSmallFile("/proc/" + pid + "/stat"));
    }

    static long parseStartTime(String statLine) {
        if (statLine == null || statLine.isEmpty())
            return UNKNOWN_START_TIME;

        // 进程名被圆括号包裹且可能含空格/右括号，从最后一个 ')' 后扫描数字字段：
        // 第 3 字段(state)为 index 0，第 22 字段(starttime)为 index 19。
        int close = statLine.lastIndexOf(')');
        int len = statLine.length();
        if (close < 0 || close + 2 >= len)
            return UNKNOWN_START_TIME;

        int idx = close + 1;
        int fieldIndex = 0;
        while (idx < len) {
            while (idx < len && statLine.charAt(idx) <= ' ') {
                idx++;
            }
            if (idx >= len) {
                return UNKNOWN_START_TIME;
            }
            int tokenStart = idx;
            while (idx < len && statLine.charAt(idx) > ' ') {
                idx++;
            }
            if (fieldIndex == 19) {
                return parseNonNegativeLong(statLine, tokenStart, idx);
            }
            fieldIndex++;
        }
        return UNKNOWN_START_TIME;
    }

    private static long parseNonNegativeLong(String text, int start, int end) {
        if (start >= end) {
            return UNKNOWN_START_TIME;
        }
        long value = 0L;
        for (int i = start; i < end; i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') {
                return UNKNOWN_START_TIME;
            }
            int digit = ch - '0';
            if (value > (Long.MAX_VALUE - digit) / 10L) {
                return UNKNOWN_START_TIME;
            }
            value = value * 10L + digit;
        }
        return value;
    }

    public static boolean isProcessDeadOrZombie(int pid) {
        if (pid <= 0)
            return true;

        char state = parseStatState(RWUtils.readSmallFile("/proc/" + pid + "/stat"));
        return state == '\0' || state == 'Z' || state == 'X' || state == 'x';
    }

    static char parseStatState(String statLine) {
        if (statLine == null || statLine.isEmpty())
            return '\0';

        int close = statLine.lastIndexOf(')');
        if (close < 0)
            return '\0';

        int idx = close + 1;
        int len = statLine.length();
        while (idx < len && Character.isWhitespace(statLine.charAt(idx))) {
            idx++;
        }
        return idx < len ? statLine.charAt(idx) : '\0';
    }

    public static int[] readUidAndPpid(int pid) {
        if (pid <= 0)
            return null;
        return parseStatusUidAndPpid(RWUtils.readSmallFile("/proc/" + pid + "/status"));
    }

    static int[] parseStatusUidAndPpid(String statusContent) {
        if (statusContent == null || statusContent.isEmpty())
            return null;

        int uid = -1;
        int ppid = -1;
        int len = statusContent.length();
        int lineStart = 0;
        while (lineStart < len) {
            int lineEnd = statusContent.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            int lineLen = lineEnd - lineStart;
            if (uid < 0 && lineLen >= 4 && statusContent.regionMatches(lineStart, "Uid:", 0, 4)) {
                uid = parseFirstNonNegativeInt(statusContent, lineStart + 4, lineEnd);
            } else if (ppid < 0 && lineLen >= 5 && statusContent.regionMatches(lineStart, "PPid:", 0, 5)) {
                ppid = parseFirstNonNegativeInt(statusContent, lineStart + 5, lineEnd);
            }
            if (uid >= 0 && ppid >= 0) {
                return new int[]{uid, ppid};
            }
            lineStart = lineEnd + 1;
        }
        return null;
    }

    private static int parseFirstNonNegativeInt(String text, int start, int end) {
        int idx = start;
        while (idx < end && text.charAt(idx) <= ' ') {
            idx++;
        }
        if (idx >= end) {
            return -1;
        }
        int value = 0;
        int digits = 0;
        while (idx < end) {
            char ch = text.charAt(idx);
            if (ch <= ' ') {
                break;
            }
            if (ch < '0' || ch > '9') {
                return -1;
            }
            int digit = ch - '0';
            if (value > (Integer.MAX_VALUE - digit) / 10) {
                return -1;
            }
            value = value * 10 + digit;
            digits++;
            idx++;
        }
        return digits > 0 ? value : -1;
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
        return parseCgroupV2Path(RWUtils.readSmallFile("/proc/" + pid + "/cgroup"));
    }

    static String parseCgroupV2Path(String cgroupContent) {
        if (cgroupContent == null || cgroupContent.isEmpty())
            return null;

        int len = cgroupContent.length();
        int lineStart = 0;
        while (lineStart < len) {
            int lineEnd = cgroupContent.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            int firstColon = indexOfChar(cgroupContent, ':', lineStart, lineEnd);
            if (firstColon > lineStart) {
                int secondColon = indexOfChar(cgroupContent, ':', firstColon + 1, lineEnd);
                if (secondColon > firstColon
                        && equalsTrimmed(cgroupContent, lineStart, firstColon, '0')
                        && isAllWhitespace(cgroupContent, firstColon + 1, secondColon)) {
                    String path = trimSlice(cgroupContent, secondColon + 1, lineEnd);
                    if (path.startsWith("/")) {
                        return path;
                    }
                }
            }
            lineStart = lineEnd + 1;
        }
        return null;
    }

    private static int indexOfChar(String text, char target, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == target) {
                return i;
            }
        }
        return -1;
    }

    private static boolean equalsTrimmed(String text, int start, int end, char expected) {
        int s = start;
        int e = end;
        while (s < e && text.charAt(s) <= ' ') s++;
        while (e > s && text.charAt(e - 1) <= ' ') e--;
        return e - s == 1 && text.charAt(s) == expected;
    }

    private static boolean isAllWhitespace(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) > ' ') {
                return false;
            }
        }
        return true;
    }

    private static String trimSlice(String text, int start, int end) {
        int s = start;
        int e = end;
        while (s < e && text.charAt(s) <= ' ') s++;
        while (e > s && text.charAt(e - 1) <= ' ') e--;
        return s >= e ? "" : text.substring(s, e);
    }

    public static String readWchan(int pid) {
        if (pid <= 0)
            return null;

        String text = RWUtils.readText("/proc/" + pid + "/wchan");
        if (text == null)
            return null;
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl).trim();
    }
}

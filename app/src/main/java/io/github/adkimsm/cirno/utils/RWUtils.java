package io.github.adkimsm.cirno.utils;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import com.topjohnwu.superuser.io.SuFile;
import com.topjohnwu.superuser.io.SuFileInputStream;
import com.topjohnwu.superuser.io.SuFileOutputStream;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.adkimsm.cirno.entity.AppRecord;
import io.github.adkimsm.cirno.log.Log;
import io.github.adkimsm.cirno.services.AppService;

public class RWUtils {
    private static final int SMALL_IO_BUFFER_SIZE = 1024;
    private static final ThreadLocal<byte[]> IO_BUFFER = ThreadLocal.withInitial(() -> new byte[SMALL_IO_BUFFER_SIZE]);
    private static final byte[] BYTES_ZERO = new byte[]{'0'};
    private static final byte[] BYTES_ONE = new byte[]{'1'};
    private static final boolean OS_IO_AVAILABLE = probeOsAvailable();

    private static boolean probeOsAvailable() {
        try {
            return Os.getpid() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean pathExists(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        if (OS_IO_AVAILABLE) {
            try {
                return Os.access(path, OsConstants.F_OK);
            } catch (ErrnoException ignored) {
                return false;
            }
        }
        return new File(path).exists();
    }

    public static String readConfig(SuFile file) {
        try {
            return IOUtils.toString(() -> SuFileInputStream.open(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.e("Read Config", e);
        }

        return null;
    }

    public static String readConfig(String name) {
        try {
            return String.join("\n", FileUtils.readLines(new File(name), StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e("Read Config", e);
        }

        return null;
    }

    public static void writeStringToFile(File file, String value) throws IOException {
        writeStringToFile(file, value + "\n", false);
    }

    public static void writeStringToFile(File file, String value, boolean append) throws IOException {
        FileUtils.write(file, value + "\n", StandardCharsets.UTF_8, append);
    }

    public static void writeStringToFileSU(SuFile file, String value, boolean append) throws IOException {
        // 旧实现 new PrintWriter(stream, append) 的第二个参数其实是 autoFlush 而非 append，
        // 且 PrintWriter 会吞掉所有 IOException，SU 写失败时上层仍然以为保存成功
        try (java.io.OutputStream outputStream = SuFileOutputStream.open(file, append)) {
            outputStream.write(value.getBytes(StandardCharsets.UTF_8));
            outputStream.flush();
        }
    }

    static String readSmallFile(String path) {
        if (path == null) {
            return null;
        }
        return OS_IO_AVAILABLE ? readSmallFileOs(path) : readSmallFileJava(path);
    }

    private static String readSmallFileOs(String path) {
        FileDescriptor fd = null;
        try {
            fd = Os.open(path, OsConstants.O_RDONLY, 0);
            byte[] buf = IO_BUFFER.get();
            int total = 0;
            while (total < buf.length) {
                int n = Os.read(fd, buf, total, buf.length - total);
                if (n <= 0) {
                    return new String(buf, 0, total, StandardCharsets.UTF_8);
                }
                total += n;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(total * 2);
            baos.write(buf, 0, total);
            int n;
            while ((n = Os.read(fd, buf, 0, buf.length)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toString(StandardCharsets.UTF_8.name());
        } catch (ErrnoException | IOException | SecurityException ignored) {
            return null;
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                }
            }
        }
    }

    private static String readSmallFileJava(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = IO_BUFFER.get();
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n < 0) {
                    return new String(buf, 0, total, StandardCharsets.UTF_8);
                }
                total += n;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(total * 2);
            baos.write(buf, 0, total);
            int n;
            while ((n = in.read(buf, 0, buf.length)) >= 0) {
                if (n > 0) {
                    baos.write(buf, 0, n);
                }
            }
            return baos.toString(StandardCharsets.UTF_8.name());
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    public static String readText(String path) {
        String content = readSmallFile(path);
        return content == null ? null : content.trim();
    }

    public static boolean writeFrozen(String path, int value) {
        return writeFrozen(path, value, true);
    }

    private static final Pattern UID_PATTERN = Pattern.compile("uid_(\\d+)");

    public static boolean writeFrozen(String path, int value, boolean logFailure) {
        byte[] payload = value == 0 ? BYTES_ZERO
                : (value == 1 ? BYTES_ONE : Integer.toString(value).getBytes(StandardCharsets.UTF_8));
        if (OS_IO_AVAILABLE) {
            return writeFrozenOs(path, value, payload, logFailure);
        }
        return writeFrozenJava(path, value, payload, logFailure);
    }

    private static boolean writeFrozenOs(String path, int value, byte[] payload, boolean logFailure) {
        FileDescriptor fd = null;
        try {
            fd = Os.open(path, OsConstants.O_WRONLY, 0);
            int written = 0;
            while (written < payload.length) {
                int n = Os.write(fd, payload, written, payload.length - written);
                if (n <= 0) {
                    throw new IOException("short write");
                }
                written += n;
            }
            return true;
        } catch (ErrnoException e) {
            if (!logFailure) {
                return false;
            }
            boolean processGone = e.errno == OsConstants.ESRCH || e.errno == OsConstants.ENOENT;
            logWriteFrozenFailure(path, value, processGone, e);
            return false;
        } catch (IOException | SecurityException e) {
            if (!logFailure) {
                return false;
            }
            String message = e.getMessage();
            boolean processGone = message != null && (message.contains("ESRCH") || message.contains("No such process"));
            logWriteFrozenFailure(path, value, processGone, e);
            return false;
        } finally {
            if (fd != null) {
                try {
                    Os.close(fd);
                } catch (ErrnoException ignored) {
                }
            }
        }
    }

    private static boolean writeFrozenJava(String path, int value, byte[] payload, boolean logFailure) {
        try (FileOutputStream outputStream = new FileOutputStream(path)) {
            outputStream.write(payload);
            outputStream.flush();
            return true;
        } catch (IOException | SecurityException e) {
            if (!logFailure)
                return false;

            String message = e.getMessage();
            boolean processGone = message != null && (message.contains("ESRCH") || message.contains("No such process"));
            logWriteFrozenFailure(path, value, processGone, e);
            return false;
        }
    }

    private static void logWriteFrozenFailure(String path, int value, boolean processGone, Throwable e) {
        String label = "";
        Matcher m = UID_PATTERN.matcher(path);
        if (m.find()) {
            int uid = Integer.parseInt(m.group(1));
            List<AppRecord> records = AppService.getByUid(uid);
            if (!records.isEmpty()) {
                label = " [" + records.get(0).getPackageNameWithUser() + "]";
            }
        }
        if (processGone) {
            Log.w(path + " | 进程已不存在，跳过冻结状态写入" + label + ", value=" + value, e);
            return;
        }
        Log.w(path + " | 写入冻结状态失败" + label + ", 请检查cgroup v2支持、路径或权限", e);
    }
}

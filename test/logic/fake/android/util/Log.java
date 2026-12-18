package android.util;

/** 仅用于 JVM 逻辑测试的最小 Log 假实现。 */
public final class Log {
    private Log() {
    }

    public static String getStackTraceString(Throwable t) {
        return t == null ? "" : t.toString();
    }
}
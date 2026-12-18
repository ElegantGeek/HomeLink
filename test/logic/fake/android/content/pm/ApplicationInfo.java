package android.content.pm;

/** 仅用于 JVM 逻辑测试的最小 ApplicationInfo 假实现。 */
public class ApplicationInfo {
    public static final int FLAG_SYSTEM = 1 << 0;
    public int flags;
}
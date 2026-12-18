package de.robv.android.xposed;

/** 编译期桩：运行时由 LSPosed / LSPatch 提供真实实现。 */
public final class XposedBridge {
    private XposedBridge() {
    }

    public static void log(String text) {
    }

    public static void log(Throwable t) {
    }
}
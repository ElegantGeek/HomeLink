package de.robv.android.xposed;

import java.util.ArrayList;
import java.util.List;

/** JVM 逻辑测试用的可观测 XposedBridge。 */
public final class XposedBridge {
    public static final List<String> LOGS = new ArrayList<>();

    private XposedBridge() {
    }

    public static void log(String text) {
        LOGS.add(text);
    }

    public static void log(Throwable t) {
        LOGS.add(String.valueOf(t));
    }
}
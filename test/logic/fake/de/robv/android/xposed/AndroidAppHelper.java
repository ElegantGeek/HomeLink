package de.robv.android.xposed;

import android.app.Application;

/** JVM 逻辑测试用的 AndroidAppHelper：可配置 currentApplication() 返回值。 */
public final class AndroidAppHelper {
    public static Application currentApp;

    private AndroidAppHelper() {
    }

    public static Application currentApplication() {
        return currentApp;
    }
}
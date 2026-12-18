package de.robv.android.xposed.callbacks;

/** JVM 逻辑测试用的 LoadPackageParam。 */
public class XC_LoadPackage {
    public static class LoadPackageParam {
        public String packageName;
        public ClassLoader classLoader;
    }
}
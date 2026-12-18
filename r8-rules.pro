# R8 规则：入口类名、公开无参构造、Xposed 回调方法名都不能改；其余允许压缩/重命名。
# 无参构造必须显式 keep：框架用 Class.newInstance() 实例化入口类，缺构造会 InstantiationException。
-keep class io.github.elegantgeek.homelink.HomeLink {
    public <init>();
    public void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage$LoadPackageParam);
}
-keepclassmembers class io.github.elegantgeek.homelink.HomeLink$Hooker {
    protected void beforeHookedMethod(de.robv.android.xposed.XC_MethodHook$MethodHookParam);
    protected void afterHookedMethod(de.robv.android.xposed.XC_MethodHook$MethodHookParam);
}
-repackageclasses 'n'
-allowaccessmodification
-dontwarn de.robv.**
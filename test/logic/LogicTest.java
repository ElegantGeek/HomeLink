import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageManager.AppEntry;
import android.os.UserHandle;

import de.robv.android.xposed.AndroidAppHelper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodHook.MethodHookParam;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

import io.github.elegantgeek.homelink.HomeLink;

import java.util.List;

/**
 * HomeLink 纯 JVM 逻辑测试：用 fake android.* 与可观测的 fake Xposed API 真实走一遍
 * handleLoadPackage → findClass / findMethod / findAndHookMethod → Hooker.beforeHookedMethod。
 * 不需要设备或 Android 运行时。
 */
public class LogicTest {
    static int passed = 0;

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
        passed++;
    }

    static void checkEq(Object actual, Object expected, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAILED: " + msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
        passed++;
    }

    /** 模拟 Android 17 (android16-release 同名) 的 ShortcutService：两个目标方法都在。 */
    public static class FakeShortcutService {
        public Context mContext;

        boolean hasShortcutHostPermissionInner(String packageName, int userId) {
            return false;
        }

        boolean hasShortcutHostPermission(String callingPackage, int userId, int pid, int uid) {
            return false;
        }
    }

    /** 模拟 inner/outer 都在的 ROM，用来测「inner 安装失败 → 回退 outer」。 */
    public static class FakeBothService {
        public Context mContext;

        boolean hasShortcutHostPermissionInner(String packageName, int userId) {
            return false;
        }

        boolean hasShortcutHostPermission(String callingPackage, int userId, int pid, int uid) {
            return false;
        }
    }

    /** 模拟极少数改名 ROM：只有 outer 四参方法。 */
    public static class FakeOuterOnlyService {
        public Context mContext;

        boolean hasShortcutHostPermission(String callingPackage, int userId, int pid, int uid) {
            return false;
        }
    }

    static Context ctx;
    static PackageManager pm0;

    static void resetAll() {
        XposedHelpers.reset();
        XposedBridge.LOGS.clear();
        PackageManager.reset();
        AndroidAppHelper.currentApp = null;
        Context.createContextAsUserCalls = 0;
        pm0 = new PackageManager();
        ctx = new Context();
        ctx.setPackageManager(pm0);
    }

    static LoadPackageParam param(String pkg) {
        LoadPackageParam p = new LoadPackageParam();
        p.packageName = pkg;
        p.classLoader = LogicTest.class.getClassLoader();
        return p;
    }

    static void loadAndroid() {
        new HomeLink().handleLoadPackage(param("android"));
    }

    static AppEntry app(String pkg, int flags, boolean declaresHome) {
        AppEntry e = new AppEntry();
        e.flags = flags;
        e.declaresHome = declaresHome;
        return PackageManager.put(pkg, e);
    }

    static MethodHookParam invoke(XposedHelpers.Hooked hook, Object thisObj, Object... args) {
        MethodHookParam p = new MethodHookParam();
        p.args = args;
        p.thisObject = thisObj;
        hook.callback.triggerBefore(p);
        return p;
    }

    static boolean hasLogStartingWith(String prefix) {
        for (String l : XposedBridge.LOGS) if (l.startsWith(prefix)) return true;
        return false;
    }

    static int countLogContaining(String needle) {
        int n = 0;
        for (String l : XposedBridge.LOGS) if (l.contains(needle)) n++;
        return n;
    }

    public static void main(String[] args) {
        testNonAndroidIgnored();
        testMissingClass();
        testMissingMethod();
        testHookInstall();
        testThirdPartyHomeGranted();
        testSystemAppDenied();
        testNonHomeAppDenied();
        testResolvedOtherPackageDenied();
        testExcludedPackagesShortCircuit();
        testUnknownPackageSafe();
        testResolveExceptionSafe();
        testPerUserContext();
        testFallbackToCurrentApplication();
        testBadArgsSafe();
        testOuterFallback();
        testInnerHookFailureFallsBackToOuter();
        testBothHooksFailNoThrow();
        System.out.println("ALL LOGIC TESTS PASSED (" + passed + " assertions)");
    }

    // 1. 只允许 android 包（system_server），其它进程即使被误勾也直接 return
    static void testNonAndroidIgnored() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        new HomeLink().handleLoadPackage(param("com.example.other"));
        check(XposedHelpers.HOOKS.isEmpty(), "非 android 进程不应安装 Hook");
        check(XposedBridge.LOGS.isEmpty(), "非 android 进程不应打日志");
    }

    // 2. 找不到 ShortcutService：安全退出，不抛异常
    static void testMissingClass() {
        resetAll();
        XposedHelpers.targetClass = null;
        loadAndroid();
        check(hasLogStartingWith("HomeLink: loaded in system_server"), "应打出 loaded 日志");
        check(hasLogStartingWith("HomeLink: ShortcutService not found, abort"), "找不到类应安全退出");
        check(XposedHelpers.HOOKS.isEmpty(), "找不到类不应安装 Hook");
    }

    // 3. 两个目标方法都不存在：记录日志，不抛异常
    static void testMissingMethod() {
        resetAll();
        XposedHelpers.targetClass = com.android.server.pm.ShortcutService.class;
        loadAndroid();
        check(hasLogStartingWith("HomeLink: target method not found on this ROM"), "缺方法应记录 target method not found");
        check(XposedHelpers.HOOKS.isEmpty(), "缺方法不应安装 Hook");
    }

    // 4. 正常路径：hook inner，日志带上方法名
    static void testHookInstall() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        loadAndroid();
        checkEq(XposedHelpers.HOOKS.size(), 1, "应只安装 1 个 Hook");
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);
        checkEq(h.clazz, FakeShortcutService.class, "Hook 目标类");
        checkEq(h.methodName, "hasShortcutHostPermissionInner", "优先 hook inner");
        check(hasLogStartingWith("HomeLink: hooked hasShortcutHostPermissionInner"), "应记录 hooked 日志");
        // 幂等：即使被重复加载也只新增同一 Hook 的实例，不抛异常
        loadAndroid();
        check(XposedHelpers.HOOKS.size() >= 1, "重复加载不抛异常");
    }

    // 5. 第三方 HOME 桌面 → 放行；构造的 HOME Intent 必须带 MAIN + CATEGORY_HOME + setPackage + MATCH_DEFAULT_ONLY
    static void testThirdPartyHomeGranted() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("bitpit.launcher", 0, true);
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);

        MethodHookParam p = invoke(h, svc, "bitpit.launcher", 0);
        check(p.resultSet, "第三方桌面应 setResult");
        checkEq(p.getResult(), Boolean.TRUE, "放行结果应为 Boolean.TRUE");
        checkEq(PackageManager.lastIntent.getAction(), Intent.ACTION_MAIN, "HOME Intent action");
        check(PackageManager.lastIntent.hasCategory(Intent.CATEGORY_HOME), "HOME Intent 应带 CATEGORY_HOME");
        checkEq(PackageManager.lastIntent.getPackage(), "bitpit.launcher", "HOME Intent 应 setPackage");
        checkEq(PackageManager.lastFlags, PackageManager.MATCH_DEFAULT_ONLY, "resolveActivity 应传 MATCH_DEFAULT_ONLY");
        checkEq(countLogContaining("grant shortcut host permission to bitpit.launcher (user 0)"), 1, "首次放行应打一条 grant 日志");

        // 同一包第二次查询：仍放行，但日志不重复
        MethodHookParam p2 = invoke(h, svc, "bitpit.launcher", 0);
        checkEq(p2.getResult(), Boolean.TRUE, "第二次仍应放行");
        checkEq(countLogContaining("grant shortcut host permission to bitpit.launcher (user 0)"), 1, "grant 日志只打一次");
    }

    // 6. 系统应用（FLAG_SYSTEM）即使声明 HOME 也不放行
    static void testSystemAppDenied() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("com.android.launcher3", ApplicationInfo.FLAG_SYSTEM, true);
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.android.launcher3", 0);
        check(!p.resultSet, "系统应用不应被放行");
    }

    // 7. 普通第三方 App（没有 HOME Activity）不放行
    static void testNonHomeAppDenied() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("com.example.plain", 0, false);
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.example.plain", 0);
        check(!p.resultSet, "普通 App 不应被放行");
    }

    // 8. resolveActivity 解析到别的包（例如 intent 被转发）不放行
    static void testResolvedOtherPackageDenied() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("com.example.alias", 0, true).resolvedPackage = "com.example.real";
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.example.alias", 0);
        check(!p.resultSet, "解析结果包名不匹配时不应放行");
    }

    // 9. android / systemui / 模块自身：直接短路，不查 PackageManager、不放行
    static void testExcludedPackagesShortCircuit() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("android", 0, true);
        app("com.android.systemui", 0, true);
        app("io.github.elegantgeek.homelink", 0, true);
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        for (String pkg : new String[]{"android", "com.android.systemui", "io.github.elegantgeek.homelink"}) {
            PackageManager.lastIntent = null;
            MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, pkg, 0);
            check(!p.resultSet, pkg + " 不应被放行");
            check(PackageManager.lastIntent == null, pkg + " 应在查 PackageManager 之前短路");
        }
    }

    // 10. 包不存在（getApplicationInfo 抛异常）→ 安全拒绝，不外抛
    static void testUnknownPackageSafe() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.not.exists", 0);
        check(!p.resultSet, "不存在的包不应被放行");
        check(!hasLogStartingWith("HomeLink: hook error"), "普通查询失败不应打 hook error");
    }

    // 11. resolveActivity 抛异常 → 安全拒绝
    static void testResolveExceptionSafe() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("com.example.boom", 0, true).resolveThrows = true;
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.example.boom", 0);
        check(!p.resultSet, "解析异常不应被放行");
    }

    // 12. 非 0 用户：走 UserHandle.of + createContextAsUser，按该用户的包表判定
    static void testPerUserContext() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        AppEntry e = new AppEntry();
        e.flags = 0;
        e.declaresHome = true;
        PackageManager.putForUser(10, "com.example.workhome", e);
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);

        MethodHookParam p10 = invoke(h, svc, "com.example.workhome", 10);
        check(p10.resultSet, "user 10 的第三方桌面应放行");
        checkEq(p10.getResult(), Boolean.TRUE, "user 10 放行结果");
        checkEq(Context.createContextAsUserCalls, 1, "应通过 createContextAsUser 切到 user 10");
        checkEq(countLogContaining("grant shortcut host permission to com.example.workhome (user 10)"), 1, "日志应带 user 10");

        // 同一包在 user 0 看不到：不应放行
        MethodHookParam p0 = invoke(h, svc, "com.example.workhome", 0);
        check(!p0.resultSet, "user 0 没有该包时不应放行");
        checkEq(Context.createContextAsUserCalls, 1, "user 0 不应再调用 createContextAsUser");
    }

    // 13. mContext 反射失败 → 退回 AndroidAppHelper.currentApplication()
    static void testFallbackToCurrentApplication() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        app("com.example.fallback", 0, true);
        loadAndroid();
        Application appCtx = new Application();
        appCtx.setPackageManager(pm0);
        AndroidAppHelper.currentApp = appCtx;
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = null; // mContext 为 null → 走回退
        MethodHookParam p = invoke(XposedHelpers.HOOKS.get(0), svc, "com.example.fallback", 0);
        check(p.resultSet && Boolean.TRUE.equals(p.getResult()), "回退到 currentApplication 后应能放行");

        AndroidAppHelper.currentApp = null; // 两路都拿不到 Context → 拒绝且不抛
        MethodHookParam p2 = invoke(XposedHelpers.HOOKS.get(0), svc, "com.example.fallback", 0);
        check(!p2.resultSet, "拿不到 Context 时应拒绝");
    }

    // 14. 参数异常/缺失：绝不抛异常、不 setResult
    static void testBadArgsSafe() {
        resetAll();
        XposedHelpers.targetClass = FakeShortcutService.class;
        loadAndroid();
        FakeShortcutService svc = new FakeShortcutService();
        svc.mContext = ctx;
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);

        check(!invoke(h, svc, (Object[]) null).resultSet, "args == null 应安全返回");
        check(!invoke(h, svc).resultSet, "args 为空数组应安全返回");
        check(!invoke(h, svc, "only-one-arg").resultSet, "args 长度不足应安全返回");
        check(!invoke(h, svc, Integer.valueOf(123), 0).resultSet, "args[0] 非 String 应安全返回");
        check(!invoke(h, svc, "", 0).resultSet, "空包名应安全返回");
        check(!invoke(h, svc, null, 0).resultSet, "null 包名应安全返回");
        // userId 不是 Integer 时按 0 处理
        app("com.example.oddargs", 0, true);
        MethodHookParam p = invoke(h, svc, "com.example.oddargs", "not-int");
        check(p.resultSet && Boolean.TRUE.equals(p.getResult()), "userId 类型异常时按 0 处理");
        // 没有任何异常外泄（triggerBefore 会转成 AssertionError）
        passed++;
    }

    // 15. 极少数 ROM 只有 outer 方法：退到 outer 四参 hook，args[0]/args[1] 语义不变
    static void testOuterFallback() {
        resetAll();
        XposedHelpers.targetClass = FakeOuterOnlyService.class;
        app("com.example.outerhome", 0, true);
        loadAndroid();
        checkEq(XposedHelpers.HOOKS.size(), 1, "应安装 1 个 Hook");
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);
        checkEq(h.methodName, "hasShortcutHostPermission", "缺 inner 时退到 outer");
        check(hasLogStartingWith("HomeLink: hooked hasShortcutHostPermission"), "应记录 hooked outer 日志");

        FakeOuterOnlyService svc = new FakeOuterOnlyService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(h, svc, "com.example.outerhome", 0, 1234, 10001);
        check(p.resultSet && Boolean.TRUE.equals(p.getResult()), "outer 回退应能放行第三方桌面");

        // 系统包仍拒绝
        app("com.example.sysouter", ApplicationInfo.FLAG_SYSTEM, true);
        MethodHookParam p2 = invoke(h, svc, "com.example.sysouter", 0, 1234, 10001);
        check(!p2.resultSet, "outer 回退也必须拒绝系统应用");
    }

    // 16. inner 方法存在但 hook 安装失败：不崩溃，继续回退尝试 outer
    static void testInnerHookFailureFallsBackToOuter() {
        resetAll();
        XposedHelpers.targetClass = FakeBothService.class;
        XposedHelpers.throwOnHookMethods.add("hasShortcutHostPermissionInner");
        app("com.example.fallbackouter", 0, true);
        loadAndroid();
        checkEq(XposedHelpers.HOOKS.size(), 1, "inner 安装失败后应回退安装 outer（1 个 Hook）");
        XposedHelpers.Hooked h = XposedHelpers.HOOKS.get(0);
        checkEq(h.methodName, "hasShortcutHostPermission", "失败回退目标应为 outer");
        check(hasLogStartingWith("HomeLink: hook hasShortcutHostPermissionInner failed"), "应记录 inner 安装失败日志");
        check(hasLogStartingWith("HomeLink: hooked hasShortcutHostPermission"), "应记录 outer 安装成功日志");
        check(!hasLogStartingWith("HomeLink: load failed"), "失败回退不应走到最外层 load failed");

        FakeBothService svc = new FakeBothService();
        svc.mContext = ctx;
        MethodHookParam p = invoke(h, svc, "com.example.fallbackouter", 0, 1234, 10001);
        check(p.resultSet && Boolean.TRUE.equals(p.getResult()), "回退到 outer 后仍应能放行第三方桌面");
    }

    // 17. inner 与 outer 的 hook 安装都失败：不抛异常、不装 Hook，日志说明清楚
    static void testBothHooksFailNoThrow() {
        resetAll();
        XposedHelpers.targetClass = FakeBothService.class;
        XposedHelpers.throwOnHookMethods.add("hasShortcutHostPermissionInner");
        XposedHelpers.throwOnHookMethods.add("hasShortcutHostPermission");
        loadAndroid();
        check(XposedHelpers.HOOKS.isEmpty(), "两个 hook 都失败时不应留下 Hook");
        check(hasLogStartingWith("HomeLink: hook hasShortcutHostPermissionInner failed"), "应记录 inner 失败日志");
        check(hasLogStartingWith("HomeLink: hook hasShortcutHostPermission failed"), "应记录 outer 失败日志");
        check(hasLogStartingWith("HomeLink: no hook installed on this ROM"), "应记录最终未安装任何 Hook");
        check(!hasLogStartingWith("HomeLink: load failed"), "单次 hook 失败不应表现为 load failed");
    }
}

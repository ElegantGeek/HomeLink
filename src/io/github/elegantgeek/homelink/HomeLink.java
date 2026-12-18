package io.github.elegantgeek.homelink;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.UserHandle;
import android.util.Log;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.AndroidAppHelper;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * HomeLink：让用户安装的第三方桌面（声明了 CATEGORY_HOME 的普通应用）在 system_server 的
 * ShortcutService 权限校验里被当作默认桌面放行，从而能读取、展示、触发应用快捷方式（app shortcuts）。
 *
 * 只 hook 唯一的默认桌面比对点 {@code ShortcutService.hasShortcutHostPermissionInner(String, int)}，
 * 不修改真实默认桌面、角色或系统数据库。
 */
public class HomeLink implements IXposedHookLoadPackage {
    private static final String TAG = "HomeLink";
    private static final String MODULE_PACKAGE = "io.github.elegantgeek.homelink";
    private static final String PKG_ANDROID = "android";
    private static final String PKG_SYSTEMUI = "com.android.systemui";
    private static final String TARGET_CLASS = "com.android.server.pm.ShortcutService";
    private static final String METHOD_INNER = "hasShortcutHostPermissionInner";
    private static final String METHOD_OUTER = "hasShortcutHostPermission";

    /** 已放行过的「包名@userId」，只用来让每条放行日志只打一次，避免刷屏。 */
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    /** 必须有公开无参构造：框架用 Class.newInstance() 实例化入口类，R8 不得删。 */
    public HomeLink() {
    }

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        if (lpparam == null || !PKG_ANDROID.equals(lpparam.packageName)) return;
        log("loaded in system_server");
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(TARGET_CLASS, lpparam.classLoader);
            if (cls == null) {
                log("ShortcutService not found, abort");
                return;
            }

            boolean hasInner = XposedHelpers.findMethodExactIfExists(
                    cls, METHOD_INNER, String.class, int.class) != null;
            boolean hasOuter = XposedHelpers.findMethodExactIfExists(
                    cls, METHOD_OUTER, String.class, int.class, int.class, int.class) != null;

            if (!hasInner && !hasOuter) {
                log("target method not found on this ROM");
                return;
            }

            // 优先 hook inner（唯一比对逻辑）；极少数定制 ROM 若改名则退到 outer。
            // inner 存在但 "安装 hook 本身失败"（不是方法不存在）时，同样退到 outer 再试一次。
            if (hasInner) {
                try {
                    XposedHelpers.findAndHookMethod(cls, METHOD_INNER,
                            String.class, int.class, new Hooker());
                    log("hooked " + METHOD_INNER);
                    return;
                } catch (Throwable innerFail) {
                    log("hook " + METHOD_INNER + " failed: " + Log.getStackTraceString(innerFail));
                }
            }
            if (hasOuter) {
                try {
                    XposedHelpers.findAndHookMethod(cls, METHOD_OUTER,
                            String.class, int.class, int.class, int.class, new Hooker());
                    log("hooked " + METHOD_OUTER);
                    return;
                } catch (Throwable outerFail) {
                    log("hook " + METHOD_OUTER + " failed: " + Log.getStackTraceString(outerFail));
                }
            }
            log("no hook installed on this ROM");
        } catch (Throwable t) {
            log("load failed: " + Log.getStackTraceString(t));
        }
    }

    /** 唯一 Hook 回调：beforeHookedMethod 里做判定并 setResult，任何异常都不向 system_server 抛。 */
    private static final class Hooker extends XC_MethodHook {
        @Override
        protected void beforeHookedMethod(MethodHookParam param) {
            try {
                if (param == null || param.args == null || param.args.length < 2) return;
                if (!(param.args[0] instanceof String)) return;
                String pkg = (String) param.args[0];
                if (pkg == null || pkg.isEmpty()) return;
                int userId = param.args[1] instanceof Integer ? (Integer) param.args[1] : 0;
                Context ctx = resolveContext(param.thisObject);
                if (ctx != null && isThirdPartyHome(ctx, pkg, userId)) {
                    param.setResult(Boolean.TRUE);
                    if (LOGGED.add(pkg + "@" + userId)) {
                        log("grant shortcut host permission to " + pkg + " (user " + userId + ")");
                    }
                }
            } catch (Throwable t) {
                // 绝不向上抛：system_server 里抛异常可能拖垮进程；也不 setResult，退回原逻辑
                log("hook error: " + Log.getStackTraceString(t));
            }
        }
    }

    /** 优先反射取 ShortcutService.mContext；失败再退 AndroidAppHelper.currentApplication()。 */
    private static Context resolveContext(Object shortcutService) {
        try {
            Object c = XposedHelpers.getObjectField(shortcutService, "mContext");
            if (c instanceof Context) return (Context) c;
        } catch (Throwable ignored) {
        }
        try {
            Context app = AndroidAppHelper.currentApplication();
            if (app != null) return app;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 判定调用者是不是「用户安装的、声明了 HOME Activity 的第三方桌面」：
     * 排除系统包 / systemui / 模块自身 → 必须非 FLAG_SYSTEM → 必须能解析到自己的 CATEGORY_HOME Activity。
     * 任何异常返回 false（宁可原逻辑拒绝，不可误放行）。
     */
    private static boolean isThirdPartyHome(Context ctx, String pkg, int userId) {
        try {
            if (pkg == null || pkg.isEmpty()) return false;
            if (PKG_ANDROID.equals(pkg) || PKG_SYSTEMUI.equals(pkg) || MODULE_PACKAGE.equals(pkg)) {
                return false;
            }
            // UserHandle.of(int) 与 Context.createContextAsUser 在公开 SDK 里是隐藏 API，编译期走
            // XposedHelpers 反射调用；运行时它们在 system_server 必然存在。
            Context uc = ctx;
            if (userId != 0) {
                Object uh = XposedHelpers.callStaticMethod(UserHandle.class, "of", userId);
                if (!(uh instanceof UserHandle)) return false;
                Object perUser = XposedHelpers.callMethod(ctx, "createContextAsUser", uh, 0);
                if (!(perUser instanceof Context)) return false;
                uc = (Context) perUser;
            }
            if (uc == null) return false;
            PackageManager pm = uc.getPackageManager();
            if (pm == null) return false;
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            if (ai == null) return false;
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return false;

            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setPackage(pkg);
            ResolveInfo ri = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null
                    && pkg.equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }
}
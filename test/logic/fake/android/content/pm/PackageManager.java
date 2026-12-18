package android.content.pm;

import android.content.Intent;

import java.util.HashMap;
import java.util.Map;

/** 仅用于 JVM 逻辑测试的最小 PackageManager 假实现：按包名配置 flags / 是否声明 HOME / 解析结果。 */
public class PackageManager {
    public static final int MATCH_DEFAULT_ONLY = 0x00010000;

    public static final class AppEntry {
        public int flags;
        public boolean declaresHome = true;
        /** null 表示 resolveActivity 返回与 pkg 同名的 Activity；否则返回该包名。 */
        public String resolvedPackage;
        public boolean lookupThrows;
        public boolean resolveThrows;
    }

    private static final Map<String, AppEntry> GLOBAL = new HashMap<>();
    private static final Map<Integer, Map<String, AppEntry>> BY_USER = new HashMap<>();

    private int userId;
    public static Intent lastIntent;
    public static int lastFlags = -1;

    public static void reset() {
        GLOBAL.clear();
        BY_USER.clear();
        lastIntent = null;
        lastFlags = -1;
    }

    public static AppEntry put(String pkg, AppEntry entry) {
        GLOBAL.put(pkg, entry);
        return entry;
    }

    public static AppEntry putForUser(int userId, String pkg, AppEntry entry) {
        BY_USER.computeIfAbsent(userId, k -> new HashMap<>()).put(pkg, entry);
        return entry;
    }

    public PackageManager forUser(int uid) {
        PackageManager p = new PackageManager();
        p.userId = uid;
        return p;
    }

    private AppEntry lookup(String pkg) {
        Map<String, AppEntry> perUser = BY_USER.get(userId);
        if (perUser != null && perUser.containsKey(pkg)) return perUser.get(pkg);
        return GLOBAL.get(pkg);
    }

    public ApplicationInfo getApplicationInfo(String pkg, int flags) {
        AppEntry e = lookup(pkg);
        if (e == null) throw new RuntimeException("Package not found: " + pkg);
        if (e.lookupThrows) throw new RuntimeException("lookup boom: " + pkg);
        ApplicationInfo ai = new ApplicationInfo();
        ai.flags = e.flags;
        return ai;
    }

    public ResolveInfo resolveActivity(Intent intent, int flags) {
        lastIntent = intent;
        lastFlags = flags;
        String pkg = intent.getPackage();
        AppEntry e = lookup(pkg);
        if (e == null) return null;
        if (e.resolveThrows) throw new RuntimeException("resolve boom: " + pkg);
        if (!e.declaresHome) return null;
        ResolveInfo ri = new ResolveInfo();
        ActivityInfo ai = new ActivityInfo();
        ai.packageName = e.resolvedPackage != null ? e.resolvedPackage : pkg;
        ri.activityInfo = ai;
        return ri;
    }
}
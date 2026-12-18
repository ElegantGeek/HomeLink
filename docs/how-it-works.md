# HomeLink 原理与核实记录

## 1. 问题

第三方桌面没拿到系统 HOME role 时，Android 的 `ShortcutService` 会拒绝它访问应用快捷方式：

- `LauncherApps.getShortcuts(...)` → `SecurityException: Caller can't access shortcut information`
- `LauncherApps.getShortcutIconFd(...)` / `getShortcutIconResId(...)` → 同样被拒
- `LauncherApps.startShortcut(...)` → 同样被拒，快捷方式点不动
- `LauncherApps.pinShortcuts(...)` / `registerShortcutChangeCallback(...)` → 同样被拒
- `LauncherApps.hasShortcutHostPermission()` 返回 `false`，部分桌面据此直接不显示快捷方式入口

根因在 `system_server`：这些 API 统一要通过「当前包名 == 系统默认桌面包名」的校验。

## 2. 唯一关键闸门（对照 AOSP `android16-release` 核实）

源码路径均指 `aosp-mirror/platform_frameworks_base`：

- `services/core/java/com/android/server/pm/LauncherAppsService.java`
  - `getShortcuts`、`registerShortcutChangeCallback`、`unregisterShortcutChangeCallback`、`getShortcutIconResId`、`getShortcutIconFd`、`getShortcutIconUri`、`pinShortcuts` 都先调 `ensureShortcutPermission(callingPackage)`；
  - `ensureShortcutPermission` → `mShortcutServiceInternal.hasShortcutHostPermission(userId, callingPackage, pid, uid)`，为 false 就抛 `SecurityException("Caller can't access shortcut information")`；
  - `startShortcut` → `startShortcutInner`：调用者不是该快捷方式的 pin 者时走 `ensureShortcutPermission`。
- `services/core/java/com/android/server/pm/ShortcutService.java`
  - `LocalService.hasShortcutHostPermission(...)` → 外层 `ShortcutService.hasShortcutHostPermission(callingPackage, userId, pid, uid)` → `canSeeAnyPinnedShortcut(...)` 或 `hasShortcutHostPermissionInner(callingPackage, userId)`；
  - `hasShortcutHostPermissionInner(String packageName, int userId)` 是**唯一的默认桌面比对**：取 `getDefaultLauncher(userId)` 与 `packageName` 比较；
  - 方法名与签名在 android14 / android15 / android16-release 中一致（`boolean hasShortcutHostPermissionInner(String, int)`）。

**结论：让 `hasShortcutHostPermissionInner(packageName, userId)` 对目标第三方桌面返回 `true`，上面所有读取、图标、监听、触发、固定 API 全部放行。** 这是一个点，不是一堆点。

HomeLink 的 Hook（`beforeHookedMethod` 里 `setResult(Boolean.TRUE)`）：

```text
hasShortcutHostPermissionInner(String pkg, int userId)
  ├─ args 校验（String pkg 非空、userId 取 args[1] 或 0）
  ├─ resolveContext(thisObject)：反射 ShortcutService.mContext → 回退 AndroidAppHelper.currentApplication()
  └─ isThirdPartyHome(ctx, pkg, userId)
       ├─ 排除 android / com.android.systemui / io.github.elegantgeek.homelink
       ├─ userId != 0 → UserHandle.of(userId) + ctx.createContextAsUser(uh, 0)（反射调用，SDK 隐藏 API）
       ├─ PackageManager.getApplicationInfo(pkg, 0) 存在
       ├─ (flags & ApplicationInfo.FLAG_SYSTEM) == 0
       └─ resolveActivity(ACTION_MAIN + CATEGORY_HOME + setPackage(pkg), MATCH_DEFAULT_ONLY)
            的 activityInfo.packageName == pkg
    全过 → setResult(true)，并按 pkg@userId 首次打印 grant 日志；任何异常 → 返回 false（退回系统原逻辑）
```

极少数定制 ROM 若把 inner 改名 / 内联，则探测并退到外层 `hasShortcutHostPermission(String callingPackage, int userId, int callingPid, int callingUid)`——两者 `args[0]` 是包名、`args[1]` 是 userId，Hook 回调通用。

> 1.0.1 起：若 inner 方法存在但 `findAndHookMethod` 安装本身失败（抛异常），会记录 `hook hasShortcutHostPermissionInner failed: ...` 后继续尝试安装 outer；两条路径都失败时记录 `no hook installed on this ROM`，同样不外抛。

## 3. 刻意不改的东西

| 不动 | 原因 |
|---|---|
| `getDefaultLauncher(userId)` | 它还被 `ShortcutRequestPinProcessor`（应用 `requestPinShortcut` 时找默认桌面的确认 Activity）、`isForegroundDefaultLauncher` 等使用；改它会把系统级「固定快捷方式请求」路由到第三方桌面，破坏真实默认桌面行为 |
| `RoleManager` / 系统默认桌面设置 | HomeLink 只放行权限查询，不接管角色（那是 [NoHome](https://github.com/ElegantGeek/NoHome) 的职责，两者独立） |
| `canSeeAnyPinnedShortcut` | 那是 `ACCESS_SHORTCUTS` 权限 / 系统临时宿主路径，与本需求无关 |
| `ShortcutService` 的数据写入 / `ShortcutPackage.filter` | v1 不做「读取任意桌面已 pin 的全部快捷方式」（需额外 Hook `ShortcutPackage.filter`，涉及隐私边界，留作 v2 评估） |

## 4. 关于 pinned 快捷方式的天然限制

`ShortcutPackage.filter(...)` 按 `callingLauncher` 过滤：除非走 `FLAG_MATCH_PINNED_BY_ANY_LAUNCHER`（仅 `ACCESS_SHORTCUTS` 持有者可读全部），否则只把「当前调用桌面自己 pin 过的」标记为 PINNED。所以：

- 模块生效后，第三方桌面能**正常读取**所有应用的 dynamic shortcuts + manifest shortcuts（长按图标 / 快捷方式面板的主要内容）；
- 旧默认桌面之前固定的 pinned shortcuts **属于旧桌面私有状态，不会迁移**，这是系统数据模型，不是权限问题；
- 第三方桌面自己调用 `LauncherApps.pinShortcuts(...)` 新固定的快捷方式完全可用（权限已被放行），之后它自己按 `FLAG_MATCH_PINNED` 查询也能读到。

## 5. 不在 v1 范围

- 桌面小部件（AppWidget）相关权限；
- 让第三方桌面接收系统的「应用请求固定快捷方式」弹窗（`requestPinShortcut` 确认流程）；
- 跨 work profile / 多用户完整适配（v1 只保证主用户 0；代码按 `userId` 参数透传，不写死）；
- 快捷方式搜索、share targets、预测等其它 ShortcutService API；
- 配置界面 / 包名白名单（如以后不想「所有第三方 HOME 桌面都自动放行」再加）。

## 6. 核验记录（2026-12-18）

- `aosp-mirror/platform_frameworks_base` 分支 `android16-release`：
  - `ShortcutService.java` 第 2787–2845 行：`hasShortcutHostPermission` / `canSeeAnyPinnedShortcut` / `hasShortcutHostPermissionInner` 实现与签名；
  - `ShortcutService.java` 第 292 行：`final Context mContext;` 字段（`resolveContext` 反射目标），第 498 行 `mContext = Objects.requireNonNull(context);`；
  - `ShortcutService.java` 第 3524 行：`LocalService.hasShortcutHostPermission(...)` 委托给外层；
  - `LauncherAppsService.java` 第 1190–1200 行：`ensureShortcutPermission` 抛 `SecurityException("Caller can't access shortcut information")`；
  - `LauncherAppsService.java` 第 1445–1466 行：`startShortcutInner` 在非 pin 者路径走 `ensureShortcutPermission`。
- 公开 SDK 编译差异：`android.os.UserHandle.of(int)` 与 `android.content.Context.createContextAsUser(UserHandle, int)` 不在公开 `android.jar` 里，模块编译期用 `XposedHelpers.callStaticMethod` / `callMethod` 反射调用，运行时在 `system_server` 内正常解析；逻辑测试用 fake 类覆盖了这两条分支。
- 构建校验：见 `verify.sh` 全绿输出与 `CHANGELOG.md` 的体积 / SHA-256；连续两次构建 SHA-256 一致。
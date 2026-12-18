# Changelog

## [1.0.0] - 2026-12-18

HomeLink 首个版本：独立 LSPosed 模块，让用户安装的第三方桌面（声明了 HOME Activity 的普通应用）在 `system_server` 的快捷方式权限校验里被当作默认桌面放行，从而读取、展示、触发应用快捷方式（app shortcuts）。

### 新增

- **唯一 Hook 点**：`com.android.server.pm.ShortcutService.hasShortcutHostPermissionInner(String packageName, int userId)`，命中目标三方桌面时 `setResult(true)`；若方法不存在则探测并退到外层 `hasShortcutHostPermission(String, int, int, int)`。对照 AOSP `android16-release` 核实，`LauncherAppsService` 的 `getShortcuts` / `getShortcutIconFd` / `getShortcutIconResId` / `getShortcutIconUri` / `startShortcut` / `pinShortcuts` / `registerShortcutChangeCallback` / `hasShortcutHostPermission` 全走这一闸门。
- **通用目标识别（不写死包名）**：排除 `android` / `com.android.systemui` / 模块自身 → 必须 `FLAG_SYSTEM == 0` → 必须能解析到自己的 `ACTION_MAIN + CATEGORY_HOME` Activity（`MATCH_DEFAULT_ONLY`）；任意异常按「不放行」处理。
- **多用户透传**：`userId != 0` 时经 `UserHandle.of(userId)` + `Context.createContextAsUser` 切到对应用户查询（两个隐藏 API 经 Xposed 反射辅助调用）。
- **防崩溃**：Hook 回调与加载逻辑全程 `try/catch(Throwable)`，异常只 `XposedBridge.log`；类 / 方法用 `findClassIfExists` / `findMethodExactIfExists` 探测，不存在就安全退出。
- **日志**：统一 tag `HomeLink` — `loaded in system_server`、`hooked <method>`、`grant shortcut host permission to <pkg> (user <id>)`（每个 pkg@userId 只打一次）、`hook error`。
- **LSPosed 推荐作用域**：`xposedscope` 用 `android:resource` 指向 `@array/xposed_scope`，数组仅 1 项 `android`（系统框架）；只允许在 `lpparam.packageName == "android"` 时初始化。
- **独立签名**：新 keystore `keystore/homelink.jks`（alias `homelink`，CN=HomeLink,O=ElegantGeek,C=CN），`keystore.properties` 与 `keystore/` 仅本地保存，不入库、不进源码包。

### 校验（verify.sh 全绿）

- 签名 v1 有效且 v2/v3/v4 关闭；zipalign 4 字节对齐；`aapt2 dump badging`：包名 `io.github.elegantgeek.homelink`、versionName `1.0.0`、versionCode `1`、label `HomeLink`、minSdk 26、targetSdk 29、非 debuggable、无权限。
- 包内 7 个条目白名单（`AndroidManifest.xml`、`resources.arsc`、`classes.dex`、`assets/xposed_init` + 3 个 v1 签名文件）。
- `assets/xposed_init` 唯一一行 `io.github.elegantgeek.homelink.HomeLink`；Manifest 4 个 meta-data 按节点精确断言：`xposedmodule=true`、`xposedminversion=82`、`xposeddescription` 非空、`xposedscope` 为 `android:resource=@array/xposed_scope` 且无 `android:value`；`resources.arsc` 中 `xposed_scope` **恰好 1 项 `android`**。
- dex 只有 2 个类（`HomeLink` + R8 重命名为 `n.a` 的 `Hooker`），入口类保留 `public <init>()`；`beforeHookedMethod` 保留；`ShortcutService` / `hasShortcutHostPermissionInner` / `hasShortcutHostPermission` / `HomeLink` 等引用齐全；无硬编码 `bitpit`；发布口令扫描覆盖 dex + Manifest + resources。
- 体积 **6,614 B**，SHA-256 `87e7eb5d8b92553f82afd5b9752d38a29ace98cb0414455cdb28eddc50fc3c51`；连续两次构建 SHA-256 一致。

### 测试（JVM 逻辑测试）

- `test/logic/run.sh`：用 fake `android.*` 与可观测 fake Xposed API 真实执行 `handleLoadPackage` → `Hooker.beforeHookedMethod`，**54 项断言全部通过**（非 android 进程忽略、缺类 / 缺方法安全退出、第三方 HOME 放行且 HOME Intent 参数正确、系统应用 / 非 HOME / 别的包 / 排除包 / 未知包 / 解析异常均不放行、grant 日志只打一次、user 10 走 `createContextAsUser`、`mContext` 缺失回退、异常参数不外抛、outer 四参回退）。

### 未完成 / 待真机确认

- 真机验收（OnePlus 13 / Android 17 / LSPosed 2.2.2 / Niagara）尚未在构建环境完成（无连接设备）；README「真机验收清单」逐项待勾选，装好后以 `logcat -s LSPosed-Bridge | grep HomeLink` 的 `loaded in system_server` / `hooked ...` / `grant ...` 为准。
- 已知天然限制：旧默认桌面已 pin 的快捷方式不迁移；不处理 AppWidget；不接管 `requestPinShortcut` 确认弹窗；多用户非 0 仅尽力而为。
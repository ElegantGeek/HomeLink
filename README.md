# HomeLink

[![Version](https://img.shields.io/badge/version-1.0.1-blue.svg)](CHANGELOG.md)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3ddc84.svg)](#兼容性)
[![Framework](https://img.shields.io/badge/LSPosed-legacy%20API%2082-8a2be2.svg)](#安装lsposed--root)
[![Size](https://img.shields.io/badge/APK-~6.6%20KB-lightgrey.svg)](#变更)

给第三方桌面补上「默认桌面专属的应用快捷方式（app shortcuts）」能力 —— 独立 LSPosed 模块。

Android 的 `ShortcutService` 只让系统默认桌面读写、触发应用快捷方式；第三方桌面没拿到 HOME role 时，调用 `LauncherApps.getShortcuts(...)` / `getShortcutIconFd(...)` / `startShortcut(...)` / `pinShortcuts(...)` 会被直接拒绝（`SecurityException: Caller can't access shortcut information`），`hasShortcutHostPermission()` 也是 `false`。

HomeLink 在 `system_server` 里只改**一个**判定点：只要调用者是用户安装的、声明了 HOME Activity 的第三方桌面，就放行快捷方式宿主权限。**不改系统真实默认桌面、不接管 HOME role、不碰系统数据库**——桌面的默认判定仍由 [NoHome](https://github.com/ElegantGeek/NoHome) 那类模块或系统设置负责，两者互相独立、可同时安装。

> 典型场景：用 Niagara（`bitpit.launcher`）当日常桌面，能读通知/图标，却看不到应用长按菜单里的快捷方式（扫一扫、新建笔记、最近文件等）。装 HomeLink 并只勾选「系统框架」后，这些快捷方式就回来了。

## 特性

- **只 Hook 一个点**：`com.android.server.pm.ShortcutService.hasShortcutHostPermissionInner(String packageName, int userId)`。AOSP 的 `LauncherAppsService` 所有快捷方式 API（读取 / 图标 / 监听 / 触发 / 固定 / 权限查询）最终都汇聚到这个「调用包名 == 默认桌面」的比对；放行它就放行整条链路。极少数改名 ROM 若没有 inner，则退到 `hasShortcutHostPermission(String, int, int, int)`。
- **通用识别，不写死包名**：调用包必须同时满足 ① 非 `android` / `com.android.systemui` / 模块自身，② `FLAG_SYSTEM == 0`（用户安装的第三方应用），③ 能解析到自己的 `ACTION_MAIN + CATEGORY_HOME` Activity（`MATCH_DEFAULT_ONLY`）。普通 App 不会声明 HOME，因此即使模块装上也读不到别人的快捷方式。
- **安全边界清晰**：只改权限查询结果，不修改 `getDefaultLauncher()`（否则会把「应用请求固定快捷方式」的系统弹窗路由到第三方桌面）、不动 `RoleManager`、不碰 `canSeeAnyPinnedShortcut`。
- **稳定**：Hook 回调内全部逻辑包在 `try/catch(Throwable)` 里，异常只记日志、不 `setResult`、绝不向 `system_server` 抛；类与方法用 `findClassIfExists` / `findMethodExactIfExists` 探测，找不到就安全退出；inner 方法存在但 hook 安装失败时也会逐级回退到 outer。
- **LSPosed 推荐作用域**：Manifest 声明 `xposedscope` 指向 `@array/xposed_scope`，数组只含一项 `android` —— 模块只注入系统框架（system_server），**不需要也不应该勾选桌面本身**。
- **小**：R8 压缩 + v1 签名，APK 约 6.6 KB。

## 放行后能用的能力

| 桌面调用 | 放行前 | 放行后 |
|---|---|---|
| `LauncherApps.getShortcuts(...)` | `SecurityException` | 可读动态 + 静态（manifest）快捷方式 |
| `getShortcutIconFd` / `getShortcutIconResId` / `getShortcutIconUri` | `SecurityException` | 正常取图标 |
| `startShortcut(...)`（含 extras / uri 深链） | `SecurityException` | 正常带参启动 |
| `pinShortcuts(...)` | `SecurityException` | 可固定，pin 状态归该桌面自己 |
| `registerShortcutChangeCallback(...)` | `SecurityException` | 应用 `pushDynamicShortcut` 时能收到刷新 |
| `hasShortcutHostPermission()` | `false` | `true`（部分桌面据此显示快捷方式入口） |

## 安装（LSPosed / root）

1. 安装 `homelink-1.0.1.apk`（[Releases](../../releases)）。
2. 在 LSPosed 里启用 **HomeLink**。
3. 作用域只勾选 **系统框架（System Framework / `android`）**。若 LSPosed 没有把它显示成预勾选的推荐项，手动勾选「系统框架」即可。**不要勾选桌面。**
4. 重启手机（或 LSPosed 软重启），让 `system_server` 重新加载模块。
5. 验证日志（可选）：

```bash
adb shell logcat -s LSPosed-Bridge | grep HomeLink
# 加载成功：
# HomeLink: loaded in system_server
# HomeLink: hooked hasShortcutHostPermissionInner
# 打开桌面 / 长按应用后首次放行：
# HomeLink: grant shortcut host permission to bitpit.launcher (user 0)
```

## 已知限制（按设计，不是 bug）

- **旧默认桌面已固定的 pinned 快捷方式不会迁移**：`ShortcutPackage.filter(...)` 按 `callingLauncher` 过滤，pinned 状态是每个桌面自己的私有数据；HomeLink 只放行权限，不搬数据。**动态快捷方式与 manifest 静态快捷方式**不受影响，全部可读。Niagara 自己新 `pinShortcuts(...)` 的快捷方式之后可以正常读到。
- **不管桌面小部件（AppWidget）**：只处理 app shortcuts，不处理小部件宿主权限。
- **不接管「应用请求固定快捷方式（`requestPinShortcut`）的确认弹窗」**：该路由走 `ShortcutRequestPinProcessor` 的 `getDefaultLauncher`，刻意不改（见上）。
- **多用户 / work profile**：代码按 `hasShortcutHostPermissionInner` 的 `userId` 参数透传（非 0 用户经 `UserHandle.of(userId)` + `Context.createContextAsUser` 查询），但 v1 只在主用户 0 上做过设计核对，其它用户属尽力而为。
- **系统自带桌面不走本模块逻辑**：`FLAG_SYSTEM` 应用一律按系统原逻辑判定。

## 兼容性

- 最低 Android 8.0（API 26）；`targetSdk 29`、v1-only 签名（为最小体积做的取舍，不影响 LSPosed 加载；不适合上 Google Play）。
- 目标环境：OnePlus 13 / Android 17 / LSPosed 2.2.2。目标方法名与签名已对照 AOSP `android16-release` 的 `ShortcutService.java` / `LauncherAppsService.java` 核实（`hasShortcutHostPermissionInner` 在 android14 / 15 / 16 中签名一致）；**真机验收清单见下，装好后请以 `logcat` 与桌面实际表现为准**。
- `hasShortcutHostPermissionInner` 与 `Context.createContextAsUser`、`UserHandle.of` 在公开 SDK 里不可直接引用，模块在 `system_server` 内通过 Xposed 反射辅助方法调用；若某个 ROM 把方法改名，日志会打印 `HomeLink: target method not found on this ROM` 或 `ShortcutService not found, abort`，带日志提 issue。
- Xposed API：legacy 82（`assets/xposed_init` + `xposedminversion=82`）。

## 真机验收清单（OnePlus 13 / Android 17 / LSPosed 2.2.2 / Niagara）

功能：

- [ ] Niagara 长按应用或快捷方式面板能看到动态 / 静态快捷方式；
- [ ] 快捷方式图标正常（无 `SecurityException`）；
- [ ] 点击能启动对应 Activity（含带 extras / uri 的深链）；
- [ ] 应用 `pushDynamicShortcut` 后 Niagara 能收到变化并刷新；
- [ ] Niagara 自己「固定到桌面」可用；
- [ ] 系统默认桌面设置不变，NoHome 照常工作；
- [ ] 旧桌面 pinned 快捷方式不显示在 Niagara（符合预期，不算失败）。

安全 / 稳定：

- [ ] 普通 App（无 `CATEGORY_HOME`）调用 `LauncherApps.hasShortcutHostPermission()` 仍为 `false`，`getShortcuts()` 仍抛 `SecurityException`；
- [ ] 系统桌面 / 系统应用行为与未装模块一致；
- [ ] 冷启动、重启 3 次无 `system_server` 崩溃 / bootloop，LSPosed 日志无 `hook error`；
- [ ] 在 LSPosed 中禁用模块并重启后 Niagara 恢复原状（模块无持久化写入，零残留）；
- [ ] `dumpsys shortcut` 无异常；`logcat` 无高频重复日志。

回滚：禁用作用域或卸载模块并重启即可，零残留。

## 构建

要求 JDK 17、Android SDK（build-tools 34.0.0、platform android-34）。

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
./build.sh
```

产物：`dist/homelink-1.0.1.apk`。构建确定性：`TZ=UTC`、固定 `SOURCE_DATE_EPOCH`、`zip -X`，同输入同 SHA-256（需在含 `keystore/homelink.jks` 与 `keystore.properties` 的本地副本里构建；密钥不入库、不进源码包）。

## 校验

```bash
./verify.sh dist/homelink-1.0.1.apk    # 发版门禁（build.sh 结尾自动执行）
JAVA_HOME=/path/to/jdk-17 ./test/logic/run.sh   # 纯 JVM 逻辑测试（fake Android + fake Xposed）
```

`verify.sh` 检查项：v1 签名且 v2/v3/v4 关闭、zipalign、badging（包名/版本/应用名 HomeLink/minSdk 26/targetSdk 29/非 debuggable/无权限）、包内 7 个条目白名单、legacy 入口 `assets/xposed_init` → `io.github.elegantgeek.homelink.HomeLink`、`xposedscope` 为 `android:resource` 指向 `@array/xposed_scope`、`resources.arsc` 中作用域**恰好 1 项 `android`**、meta-data 按节点精确断言（`xposedmodule=true` / `xposedminversion=82` / `xposeddescription` 非空 / 恰 4 个节点）、dex 只有 2 个类且入口类保留 `public <init>()`、Hook 回调 `beforeHookedMethod` 保留、目标类/方法/字符串引用齐全、无硬编码包名与发布口令（dex + Manifest + resources 全扫）、输出大小与 SHA-256。

`test/logic/run.sh` 用假 `android.*` 与可观测的假 Xposed API 真实跑 `HomeLink.java` 的分支（65 项断言）：非 `android` 进程忽略、找不到类/方法安全退出、第三方 HOME 放行且 HOME Intent 参数正确、系统应用 / 非 HOME 应用 / 解析到别包 / 排除包 / 未知包 / 解析异常均不放行、首次放行日志只打一次、非 0 用户走 `createContextAsUser`、`mContext` 缺失回退 `AndroidAppHelper.currentApplication()`、异常参数不抛、outer 四参回退、inner 方法存在但 hook 安装失败时回退 outer（且两者都失败时不抛异常、不留 Hook）。

## 目录

```text
src/                模块源码（HomeLink 入口 + Hooker 内部类）
stubs/              Xposed API 82 的编译期声明，不打进 dex
assets/             xposed_init（入口类清单）
res/values/          arrays.xml：xposed_scope 推荐作用域（仅 android）
test/logic/         纯 JVM 逻辑测试（fake Android + fake Xposed）
docs/               原理解析与 AOSP 核对记录（公开文档）
build.sh            编译 → R8 → aapt2 → zipalign → apksigner → verify
verify.sh           发版门禁
```

## 安全

- 不申请任何权限、不联网、没有导出组件、没有 native 代码。
- 只在 `system_server` 内 Hook 一个权限判定方法；不改默认桌面、不改角色、不写系统数据库或文件，禁用 / 卸载并重启即完全恢复。
- 只对「用户安装的、声明了 HOME Activity 的第三方桌面」放行；普通 App 与系统应用走系统原逻辑。
- 源码包不含 `keystore/`、`keystore.properties` 或 `.jks`。

## 变更

见 [CHANGELOG.md](CHANGELOG.md)。机制细节与 AOSP 核对见 [`docs/how-it-works.md`](docs/how-it-works.md)。

## 声明

`stubs/` 下的 Xposed API 声明来自 Xposed / LSPosed 项目，遵循 [LICENSE-XposedAPI.txt](LICENSE-XposedAPI.txt)（Apache-2.0）。模块本身仅供个人在自有设备上使用；请自行确认使用方式符合你所用桌面与 ROM 的条款。
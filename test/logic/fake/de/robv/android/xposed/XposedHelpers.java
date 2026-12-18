package de.robv.android.xposed;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** JVM 逻辑测试用的 XposedHelpers：用反射真实模拟 findClassIfExists / findMethodExactIfExists / findAndHookMethod / getObjectField / call*。 */
public final class XposedHelpers {
    public static Class<?> targetClass;
    public static final List<Hooked> HOOKS = new ArrayList<>();
    /** 让指定方法名的 findAndHookMethod 抛异常，用来模拟「方法存在但 hook 安装失败」的 ROM。 */
    public static final Set<String> throwOnHookMethods = new HashSet<>();

    public static final class Hooked {
        public final Class<?> clazz;
        public final String methodName;
        public final XC_MethodHook callback;

        Hooked(Class<?> clazz, String methodName, XC_MethodHook callback) {
            this.clazz = clazz;
            this.methodName = methodName;
            this.callback = callback;
        }
    }

    private XposedHelpers() {
    }

    public static void reset() {
        targetClass = null;
        HOOKS.clear();
        throwOnHookMethods.clear();
    }

    public static final String SHORTCUT_SERVICE = "com.android.server.pm.ShortcutService";

    public static Class<?> findClassIfExists(String className, ClassLoader classLoader) {
        if (targetClass != null && SHORTCUT_SERVICE.equals(className)) return targetClass;
        return null;
    }

    public static Method findMethodExactIfExists(Class<?> clazz, String methodName,
            Object... parameterTypes) {
        try {
            Class<?>[] types = new Class<?>[parameterTypes.length];
            for (int i = 0; i < parameterTypes.length; i++) {
                types[i] = (Class<?>) parameterTypes[i];
            }
            return clazz.getDeclaredMethod(methodName, types);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object findAndHookMethod(Class<?> clazz, String methodName,
            Object... parameterTypesAndCallback) {
        if (throwOnHookMethods.contains(methodName)) {
            throw new RuntimeException("hook boom: " + methodName);
        }
        XC_MethodHook callback =
                (XC_MethodHook) parameterTypesAndCallback[parameterTypesAndCallback.length - 1];
        HOOKS.add(new Hooked(clazz, methodName, callback));
        return null;
    }

    public static Object getObjectField(Object obj, String fieldName) {
        try {
            Field f = findField(obj.getClass(), fieldName);
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static Object callStaticMethod(Class<?> clazz, String methodName, Object... args) {
        try {
            Method m = findMethod(clazz, methodName, args);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static Object callMethod(Object obj, String methodName, Object... args) {
        try {
            Method m = findMethod(obj.getClass(), methodName, args);
            m.setAccessible(true);
            return m.invoke(obj, args);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    private static Field findField(Class<?> c, String name) throws NoSuchFieldException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name + " in " + c);
    }

    private static Method findMethod(Class<?> c, String name, Object[] args) throws NoSuchMethodException {
        int n = args == null ? 0 : args.length;
        for (Method m : c.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != n) continue;
            Class<?>[] pt = m.getParameterTypes();
            boolean ok = true;
            for (int i = 0; i < n; i++) {
                Object a = args[i];
                if (a == null) {
                    if (pt[i].isPrimitive()) {
                        ok = false;
                        break;
                    }
                    continue;
                }
                if (pt[i].isPrimitive()) {
                    if (!boxed(pt[i]).isInstance(a)) {
                        ok = false;
                        break;
                    }
                } else if (!pt[i].isInstance(a)) {
                    ok = false;
                    break;
                }
            }
            if (ok) return m;
        }
        throw new NoSuchMethodException(name + "/" + n + " on " + c);
    }

    private static Class<?> boxed(Class<?> p) {
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        if (p == boolean.class) return Boolean.class;
        if (p == short.class) return Short.class;
        if (p == byte.class) return Byte.class;
        if (p == char.class) return Character.class;
        if (p == float.class) return Float.class;
        if (p == double.class) return Double.class;
        return p;
    }
}
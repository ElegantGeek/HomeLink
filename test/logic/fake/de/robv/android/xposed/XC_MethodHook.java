package de.robv.android.xposed;

/** JVM 逻辑测试用的 XC_MethodHook：记录 setResult 并允许测试直接触发 beforeHookedMethod。 */
public abstract class XC_MethodHook {
    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    public final void triggerBefore(MethodHookParam param) {
        try {
            beforeHookedMethod(param);
        } catch (Throwable t) {
            throw new AssertionError("hook 不应向外抛异常", t);
        }
    }

    public static class MethodHookParam {
        public Object[] args;
        public Object thisObject;
        private Object result;
        public boolean resultSet;
        private Throwable throwable;

        public Object getResult() {
            return result;
        }

        public void setResult(Object result) {
            this.result = result;
            this.resultSet = true;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public void setThrowable(Throwable throwable) {
            this.throwable = throwable;
        }
    }

    public static class Unhook {
    }
}
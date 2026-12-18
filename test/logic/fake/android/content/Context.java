package android.content;

import android.content.pm.PackageManager;
import android.os.UserHandle;

/** 仅用于 JVM 逻辑测试的最小 Context 假实现。 */
public class Context {
    private PackageManager pm;
    public boolean createContextThrows;
    public static int createContextAsUserCalls;

    public void setPackageManager(PackageManager pm) {
        this.pm = pm;
    }

    public PackageManager getPackageManager() {
        return pm;
    }

    public Context createContextAsUser(UserHandle user, int flags) {
        createContextAsUserCalls++;
        if (createContextThrows) throw new RuntimeException("createContextAsUser boom");
        if (pm == null) return null;
        Context c = new Context();
        c.setPackageManager(pm.forUser(user.getIdentifier()));
        return c;
    }
}
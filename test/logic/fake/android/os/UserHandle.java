package android.os;

/** 仅用于 JVM 逻辑测试的最小 UserHandle 假实现（对应运行时的隐藏 API UserHandle.of(int)）。 */
public final class UserHandle {
    private final int id;

    private UserHandle(int id) {
        this.id = id;
    }

    public static UserHandle of(int userId) {
        return new UserHandle(userId);
    }

    public int getIdentifier() {
        return id;
    }
}
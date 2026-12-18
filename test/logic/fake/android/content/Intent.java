package android.content;

import java.util.LinkedHashSet;
import java.util.Set;

/** 仅用于 JVM 逻辑测试的最小 Intent 假实现。 */
public class Intent {
    public static final String ACTION_MAIN = "android.intent.action.MAIN";
    public static final String CATEGORY_HOME = "android.intent.category.HOME";

    private final String action;
    private final Set<String> categories = new LinkedHashSet<>();
    private String pkg;

    public Intent(String action) {
        this.action = action;
    }

    public String getAction() {
        return action;
    }

    public Intent addCategory(String category) {
        categories.add(category);
        return this;
    }

    public boolean hasCategory(String category) {
        return categories.contains(category);
    }

    public Set<String> getCategories() {
        return categories;
    }

    public Intent setPackage(String packageName) {
        this.pkg = packageName;
        return this;
    }

    public String getPackage() {
        return pkg;
    }
}
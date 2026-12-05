package android.content;
import android.content.pm.ApplicationInfo;
import java.io.File;
import java.util.HashMap;
import java.util.Map;
public class Context {
    public static final int MODE_PRIVATE = 0;
    private final String packageName;
    private final ContentResolver resolver;
    private final MemoryPrefs prefs = new MemoryPrefs();
    public Context(String packageName, int userId) {
        this.packageName = packageName;
        this.resolver = new ContentResolver(userId);
    }
    public String getPackageName() { return packageName; }
    public ContentResolver getContentResolver() { return resolver; }
    public ApplicationInfo getApplicationInfo() {
        var info = new ApplicationInfo(); info.uid = resolver.userId * 100000 + 10001; return info;
    }
    public File getFilesDir() { return new File("/nonexistent/fkhdr-tests/files"); }
    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }
    public static class MemoryPrefs implements SharedPreferences, SharedPreferences.Editor {
        private final Map<String,Object> values = new HashMap<>();
        public boolean getBoolean(String k, boolean d) { return (boolean)values.getOrDefault(k,d); }
        public float getFloat(String k, float d) { return (float)values.getOrDefault(k,d); }
        public int getInt(String k, int d) { return (int)values.getOrDefault(k,d); }
        public String getString(String k, String d) { return (String)values.getOrDefault(k,d); }
        public Editor edit() { return this; }
        public Editor putBoolean(String k, boolean v) { values.put(k,v); return this; }
        public Editor putFloat(String k, float v) { values.put(k,v); return this; }
        public void apply() {}
    }
}

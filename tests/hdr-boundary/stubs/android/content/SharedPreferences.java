package android.content;
public interface SharedPreferences {
    boolean getBoolean(String key, boolean value);
    float getFloat(String key, float value);
    int getInt(String key, int value);
    String getString(String key, String value);
    Editor edit();
    interface Editor {
        Editor putBoolean(String key, boolean value);
        Editor putFloat(String key, float value);
        void apply();
    }
}

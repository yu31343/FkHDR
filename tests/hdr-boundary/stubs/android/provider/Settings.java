package android.provider;
import android.content.ContentResolver;
import java.util.HashMap;
import java.util.Map;
public class Settings {
    public static class System {
        private static final Map<String, String> values = new HashMap<>();
        public static boolean rejectWrites;
        public static String getString(ContentResolver c, String k) { return getStringForUser(c,k,c.userId); }
        public static float getFloat(ContentResolver c, String k, float d) { return getFloatForUser(c,k,d,c.userId); }
        public static int getInt(ContentResolver c, String k, int d) { return getIntForUser(c,k,d,c.userId); }
        public static String getStringForUser(ContentResolver c, String k, int user) { return values.get(user+":"+k); }
        public static float getFloatForUser(ContentResolver c, String k, float d, int user) {
            String v=values.get(user+":"+k); return v==null ? d : Float.parseFloat(v);
        }
        public static int getIntForUser(ContentResolver c, String k, int d, int user) {
            String v=values.get(user+":"+k); return v==null ? d : Integer.parseInt(v);
        }
        public static boolean putFloat(ContentResolver c, String k, float v) { return put(c,k,Float.toString(v)); }
        public static boolean putInt(ContentResolver c, String k, int v) { return put(c,k,Integer.toString(v)); }
        private static boolean put(ContentResolver c, String k, String v) {
            if(rejectWrites) return false; values.put(c.userId+":"+k,v); return true;
        }
    }
}

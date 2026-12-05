package android.app;
import android.content.Context;
public class ActivityThread {
    public static Context app;
    public static final ActivityThread THREAD = new ActivityThread();
    public static Context currentApplication() { return app; }
    public static ActivityThread currentActivityThread() { return THREAD; }
    public Context getSystemContext() { return new Context("android", 0); }
}

package android.view;
import java.util.IdentityHashMap;
import java.util.Map;
public class SurfaceControl {
    public float factor = 1f;
    public boolean valid = true;
    public boolean isValid() { return valid; }
    public static class Transaction implements AutoCloseable {
        public static int failApplies;
        public static SurfaceControl failSurface;
        private final Map<SurfaceControl,Float> pending = new IdentityHashMap<>();
        public Transaction setColorTransform(SurfaceControl surface, float[] matrix, float[] offset) {
            if(!surface.valid) throw new IllegalStateException("released surface");
            if(surface == failSurface) { failSurface = null; throw new IllegalStateException("transient layer failure"); }
            if(matrix[0]!=matrix[4] || matrix[0]!=matrix[8]) throw new AssertionError("not RGB diagonal");
            pending.put(surface,matrix[0]); return this;
        }
        public void apply() {
            if(failApplies-- > 0) throw new IllegalStateException("transient transaction failure");
            for(var entry:pending.entrySet()) entry.getKey().factor=entry.getValue();
        }
        public void close() { pending.clear(); }
    }
}

package dev.redline.keyboard;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KEYSTUDIO: per-key position and size overrides, layered on top of the computed layout.
 * Each override is {dx, dy, sw, sh}: centre shift as a fraction of the board width / key-area height,
 * and width / height multipliers. Keys are identified by layer + code + label, so a key keeps its
 * place across themes, sizes and screen widths. Serialised as "id=dx,dy,sw,sh;…" in one pref.
 */
final class KeyStudio {

    static final float MIN_SCALE = 0.4f;
    static final float MAX_SCALE = 3.0f;
    static final float MAX_SHIFT = 1.0f;

    private final Map<String, float[]> overrides = new HashMap<>();

    static String idOf(KeyboardLayouts.Layer layer, KeySpec k) {
        // label hashed: symbol keys can be ';' or '=' which would break the pref format
        return layer.name() + '|' + k.code + '|' + Integer.toHexString(k.label == null ? 0 : k.label.hashCode());
    }

    boolean isEmpty() {
        return overrides.isEmpty();
    }

    int size() {
        return overrides.size();
    }

    float[] get(String id) {
        return overrides.get(id);
    }

    /** Returns the live override for id, creating an identity one if absent. */
    float[] edit(String id) {
        float[] o = overrides.get(id);
        if (o == null) {
            o = new float[] {0f, 0f, 1f, 1f};
            overrides.put(id, o);
        }
        return o;
    }

    void clamp(float[] o) {
        o[0] = Math.max(-MAX_SHIFT, Math.min(MAX_SHIFT, o[0]));
        o[1] = Math.max(-MAX_SHIFT, Math.min(MAX_SHIFT, o[1]));
        o[2] = Math.max(MIN_SCALE, Math.min(MAX_SCALE, o[2]));
        o[3] = Math.max(MIN_SCALE, Math.min(MAX_SCALE, o[3]));
    }

    /** Drops overrides that are back at identity, so untouched keys stay on the fast path. */
    void prune(String id) {
        float[] o = overrides.get(id);
        if (o != null && isIdentity(o)) overrides.remove(id);
    }

    static boolean isIdentity(float[] o) {
        return Math.abs(o[0]) < 1e-4f && Math.abs(o[1]) < 1e-4f
                && Math.abs(o[2] - 1f) < 1e-3f && Math.abs(o[3] - 1f) < 1e-3f;
    }

    void reset(String id) {
        overrides.remove(id);
    }

    void resetLayer(KeyboardLayouts.Layer layer) {
        String p = layer.name() + '|';
        overrides.keySet().removeIf(k -> k.startsWith(p));
    }

    void clear() {
        overrides.clear();
    }

    boolean hasLayer(KeyboardLayouts.Layer layer) {
        if (overrides.isEmpty()) return false;
        String p = layer.name() + '|';
        for (String k : overrides.keySet()) if (k.startsWith(p)) return true;
        return false;
    }

    String serialize() {
        StringBuilder b = new StringBuilder(overrides.size() * 32);
        for (Map.Entry<String, float[]> e : overrides.entrySet()) {
            float[] o = e.getValue();
            if (isIdentity(o)) continue;
            if (b.length() > 0) b.append(';');
            b.append(e.getKey()).append('=')
                    .append(String.format(Locale.US, "%.4f,%.4f,%.3f,%.3f", o[0], o[1], o[2], o[3]));
        }
        return b.toString();
    }

    void load(String s) {
        overrides.clear();
        if (s == null || s.isEmpty()) return;
        for (String part : s.split(";")) {
            int eq = part.lastIndexOf('=');
            if (eq <= 0) continue;
            String[] v = part.substring(eq + 1).split(",");
            if (v.length != 4) continue;
            try {
                float[] o = new float[4];
                for (int i = 0; i < 4; i++) {
                    o[i] = Float.parseFloat(v[i]);
                    if (Float.isNaN(o[i]) || Float.isInfinite(o[i])) throw new NumberFormatException();
                }
                clamp(o);
                if (!isIdentity(o)) overrides.put(part.substring(0, eq), o);
            } catch (NumberFormatException ignored) {
                // skip a damaged entry, keep the rest
            }
        }
    }
}

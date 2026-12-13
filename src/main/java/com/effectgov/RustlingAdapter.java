package com.effectgov;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;

/**
 * Menyetel LeafSettings milik Rustling Leaves saat runtime (via refleksi) mengikuti skala governor.
 * Nilai dasar (baseline) dari config pengguna dipulihkan otomatis saat performa kembali baik.
 */
final class RustlingAdapter {
    private static boolean tried, missing;
    private static Object settings;
    private static final HashMap<String, Object> base = new HashMap<>(), last = new HashMap<>();

    // nama field -> fraksi minimum (relatif baseline) saat skala = minimum
    private static final String[] NUM = {"maxLeaves", "spawnRadius", "litterDistance", "leavesPerBreak", "windEvents", "entityStrength"};
    private static final double[] FLOOR = {0.15, 0.40, 0.40, 0.30, 0.30, 0.40};

    static void apply(float scale, int tier) {
        if (missing) return;
        try {
            if (settings == null) {
                if (tried) return;
                tried = true;
                if (!FabricLoader.getInstance().isModLoaded("rustling_leaves")) { missing = true; return; }
                Class<?> lm = Class.forName("com.pockyl.rustling_leaves.client.LeafManager", true, EffectGov.class.getClassLoader());
                Method m = lm.getDeclaredMethod("settings");
                m.setAccessible(true);
                settings = m.invoke(null);
                if (settings == null) { missing = true; return; }
                EffectGov.LOG.info("Rustling Leaves terdeteksi: penyetelan runtime aktif");
            }
            for (int i = 0; i < NUM.length; i++) tuneNumber(NUM[i], FLOOR[i], scale);
            tuneBool("shadows", tier >= 1); // bayangan daun dimatikan saat tertekan
        } catch (Throwable t) {
            missing = true;
            EffectGov.LOG.warn("Penyetelan Rustling Leaves dimatikan: {}", t.toString());
        }
    }

    private static void tuneNumber(String name, double floor, float scale) throws Exception {
        Field f;
        try { f = settings.getClass().getField(name); } catch (NoSuchFieldException e) { return; }
        Object cur = f.get(settings);
        if (!(cur instanceof Number)) return;
        double c = ((Number) cur).doubleValue();
        Object w = last.get(name);
        if (w == null || ((Number) w).doubleValue() != c) base.put(name, c); // config diubah pengguna -> baseline baru
        double b = ((Number) base.get(name)).doubleValue();
        if (b <= 0) return;
        double v = b * (floor + (1.0 - floor) * scale);
        Class<?> t = f.getType();
        if (t == int.class) f.setInt(settings, (int) Math.max(1, Math.min(b, Math.round(v))));
        else if (t == float.class) f.setFloat(settings, (float) v);
        else if (t == double.class) f.setDouble(settings, v);
        else return;
        last.put(name, ((Number) f.get(settings)).doubleValue());
    }

    private static void tuneBool(String name, boolean off) throws Exception {
        Field f;
        try { f = settings.getClass().getField(name); } catch (NoSuchFieldException e) { return; }
        if (f.getType() != boolean.class) return;
        boolean c = f.getBoolean(settings);
        Object w = last.get(name);
        if (w == null || (Boolean) w != c) base.put(name, c);
        boolean b = (Boolean) base.get(name);
        boolean v = off ? false : b;
        f.setBoolean(settings, v);
        last.put(name, v);
    }
}

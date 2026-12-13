package com.effectgov;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.function.UnaryOperator;

/**
 * Menyetel opsi vanilla saat runtime via refleksi (aman jika nama berubah). Nilai asli pengguna disimpan sebagai
 * baseline dan dipulihkan saat performa baik / saat game ditutup. Hanya aktif saat sedang di dalam dunia.
 */
final class VanillaTuner {
    private static boolean missing;
    private static Object mc, options;
    private static Field levelF;
    private static final HashMap<String, Object> opts = new HashMap<>(), base = new HashMap<>(), last = new HashMap<>();
    private static final HashSet<String> absent = new HashSet<>();
    private static int lastTier = -1;
    private static long tierSince;
    private static final long[] chg = new long[2];

    private static boolean ready() throws Exception {
        if (mc == null) {
            Class<?> c = Class.forName("net.minecraft.client.Minecraft", true, EffectGov.class.getClassLoader());
            mc = c.getMethod("getInstance").invoke(null);
            options = c.getField("options").get(mc);
            levelF = c.getField("level");
        }
        return mc != null && options != null && levelF.get(mc) != null;
    }

    static void step(int tier, long now) {
        if (missing) return;
        try {
            if (!ready()) return;
            if (lastTier < 0) { chg[0] = now; chg[1] = now; }
            if (tier != lastTier) { lastTier = tier; tierSince = now; }
            if (EffectGov.disableVsync) force("enableVsync", b -> Boolean.FALSE);
            final int t = tier;
            final String pn = EffectGov.effectsHeavy ? (t >= 2 ? "MINIMAL" : t == 1 ? "DECREASED" : null) : null; // hanya jika partikel benar-benar berat
            force("particles", b -> enumAtLeast(b, pn));
            force("cloudStatus", b -> enumAtMost(b, t >= 2 ? "OFF" : t == 1 ? "FAST" : null));
            force("entityShadows", b -> t >= 1 ? Boolean.FALSE : b);
            force("entityDistanceScaling", b -> t >= 2 ? minD(b, 0.5) : t == 1 ? minD(b, 0.75) : b);
            force("weatherRadius", b -> t >= 2 ? scaleI(b, 0.35, 3) : t == 1 ? scaleI(b, 0.6, 3) : b);
            if (EffectGov.tuneDistance) {
                stepDist("renderDistance", EffectGov.minRenderDistance, tier, now, 0);
                stepDist("simulationDistance", EffectGov.minSimDistance, tier, now, 1);
            }
        } catch (Throwable t) {
            missing = true;
            EffectGov.LOG.warn("Penyetelan opsi vanilla dimatikan: {}", t.toString());
        }
    }

    // ---- refleksi OptionInstance ----
    private static Object opt(String name) {
        Object o = opts.get(name);
        if (o != null || absent.contains(name)) return o;
        try { o = options.getClass().getMethod(name).invoke(options); opts.put(name, o); return o; }
        catch (Throwable t) { absent.add(name); return null; }
    }
    private static Object get(String name) {
        try { Object o = opt(name); return o == null ? null : o.getClass().getMethod("get").invoke(o); }
        catch (Throwable t) { return null; }
    }
    private static boolean put(String name, Object v) {
        try {
            Object o = opt(name);
            if (o == null) return false;
            for (Method m : o.getClass().getMethods())
                if (m.getName().equals("set") && m.getParameterCount() == 1) { m.invoke(o, v); EffectGov.cOptChange++; return true; }
        } catch (Throwable t) { /* abaikan */ }
        return false;
    }

    private static void force(String name, UnaryOperator<Object> fn) {
        Object cur = get(name);
        if (cur == null) return;
        Object w = last.get(name);
        if (w == null || !w.equals(cur)) base.put(name, cur); // pengguna mengubah -> baseline baru
        Object want = fn.apply(base.get(name));
        if (want != null && !want.equals(cur)) {
            put(name, want);
            Object after = get(name);
            last.put(name, after == null ? want : after);
        } else last.put(name, cur);
    }

    private static void stepDist(String name, int min, int tier, long now, int idx) {
        Object cur = get(name);
        if (!(cur instanceof Integer)) return;
        int c = (Integer) cur;
        Object w = last.get(name);
        if (w == null || !w.equals(cur)) base.put(name, cur);
        int b = (Integer) base.get(name);
        int target;
        long hold = EffectGov.gpuBound ? 5_000_000_000L : 10_000_000_000L; // GPU-bound: jarak render paling ampuh, turun lebih cepat
        if (tier == 2 && now - tierSince > hold && now - chg[idx] > hold && c > min) target = c - 1;
        else if (tier == 0 && now - tierSince > 30_000_000_000L && now - chg[idx] > 30_000_000_000L && c < b) target = c + 1;
        else { last.put(name, cur); return; }
        chg[idx] = now;
        put(name, target);
        Object after = get(name);
        last.put(name, after == null ? (Object) target : after);
        EffectGov.LOG.info("{}: {} -> {} (dasar {})", name, c, target, b);
    }

    /** Ringkasan opsi yang dipantau (untuk laporan): nilai sekarang, nilai dasar, atau TIDAK ADA. */
    static String status() {
        try {
            if (mc == null) return "Opsi vanilla: belum siap (belum masuk dunia)";
            StringBuilder s = new StringBuilder("Opsi vanilla: ");
            for (String n : new String[]{"renderDistance", "simulationDistance", "particles", "cloudStatus", "entityShadows",
                    "entityDistanceScaling", "weatherRadius", "enableVsync"}) {
                Object c = get(n), b = base.get(n);
                s.append(n).append('=').append(c == null ? "TIDAK ADA" : c);
                if (b != null && !String.valueOf(b).equals(String.valueOf(c))) s.append(" (dasar ").append(b).append(')');
                s.append("; ");
            }
            return s.toString();
        } catch (Throwable t) { return "Opsi vanilla: tidak terbaca"; }
    }

    /** Pulihkan semua nilai asli (dipanggil saat JVM berhenti). */
    static void restoreAll() {
        try {
            for (var e : base.entrySet()) if (opts.containsKey(e.getKey())) put(e.getKey(), e.getValue());
        } catch (Throwable t) { /* abaikan */ }
    }

    // ---- helper nilai ----
    private static Object minD(Object b, double m) { return b instanceof Double d ? (Object) Math.min(d, m) : b; }
    private static Object scaleI(Object b, double f, int floor) {
        if (!(b instanceof Integer)) return b;
        int i = (Integer) b;
        return Math.min(i, Math.max(floor, (int) Math.round(i * f)));
    }
    private static Object pick(Object cur, String name) {
        if (name == null || !(cur instanceof Enum<?> e)) return null;
        for (Object k : e.getDeclaringClass().getEnumConstants()) if (((Enum<?>) k).name().equals(name)) return k;
        return null;
    }
    private static Object enumAtLeast(Object cur, String name) { // ordinal lebih besar = lebih hemat
        Object k = pick(cur, name);
        return k != null && ((Enum<?>) k).ordinal() > ((Enum<?>) cur).ordinal() ? k : cur;
    }
    private static Object enumAtMost(Object cur, String name) { // ordinal lebih kecil = lebih hemat
        Object k = pick(cur, name);
        return k != null && ((Enum<?>) k).ordinal() < ((Enum<?>) cur).ordinal() ? k : cur;
    }
}

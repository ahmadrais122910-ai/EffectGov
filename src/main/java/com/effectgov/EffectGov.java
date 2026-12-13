package com.effectgov;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Properties;

/**
 * Effect Governor 2.0: governor sadar-stutter (EMA + p95 frame time) yang mengatur anggaran
 * partikel per-mod, render item jatuhan, dan menyetel Rustling Leaves saat runtime. Semua gagal-aman.
 */
public final class EffectGov implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("EffectGov");
    private static final String CFG_VERSION = "2";

    // ---- config: config/effectgov.properties ----
    static boolean enabled = true, adrenoOnly = false, affectVanilla = true, tuneRustling = true, skipLeafTick = true;
    static float targetMs = 20f, minScale = 0.12f;
    static int perModBudget = 48, moddedTotal = 220, vanillaBudget = 300, itemBudget = 64, itemMin = 6;
    static String ignore = "";

    // ---- state ----
    private static volatile int adreno = 0;           // 0 ?, 1 ya, 2 tidak
    static volatile float scale = 1f;
    static volatile int tier = 0;                     // 0 normal, 1 tertekan, 2 berat
    private static final float[] ring = new float[128];
    private static int rn, itemCount, dropped, droppedItems, leafTick;
    private static long frames, lastFrame, lastStep, lastLog, winStart, startNs = System.nanoTime();
    private static float ema = 16f;
    private static int total;
    private static String[] ignoreList = new String[0];
    private static final HashMap<String, int[]> counts = new HashMap<>();
    private static boolean frameHooked, addHooked, itemHooked;

    private static final ClassValue<String> KEY = new ClassValue<>() {
        @Override protected String computeValue(Class<?> c) {
            String n = c.getName();
            for (String i : ignoreList) if (!i.isEmpty() && n.startsWith(i)) return "";
            if (n.startsWith("net.minecraft.")) return "minecraft";
            int a = n.indexOf('.'), b = a < 0 ? -1 : n.indexOf('.', a + 1), d = b < 0 ? -1 : n.indexOf('.', b + 1);
            return d > 0 ? n.substring(0, d) : n;
        }
    };

    @Override public void onInitializeClient() {
        load();
        LOG.info("Effect Governor 2.0 dimuat (enabled={}, adrenoOnly={}, targetMs={}, vanilla={}, rustling={})",
                enabled, adrenoOnly, targetMs, affectVanilla, tuneRustling);
    }

    private static void load() {
        try {
            Path f = FabricLoader.getInstance().getConfigDir().resolve("effectgov.properties");
            Properties p = new Properties();
            if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { p.load(in); }
            if (!CFG_VERSION.equals(p.getProperty("cfgVersion"))) p.clear(); // config v1 -> reset ke default baru
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
            adrenoOnly = Boolean.parseBoolean(p.getProperty("adrenoOnly", "false"));
            affectVanilla = Boolean.parseBoolean(p.getProperty("affectVanilla", "true"));
            tuneRustling = Boolean.parseBoolean(p.getProperty("tuneRustlingLeaves", "true"));
            skipLeafTick = Boolean.parseBoolean(p.getProperty("skipLeafTickWhenHeavy", "true"));
            targetMs = Float.parseFloat(p.getProperty("targetFrameMs", "20"));
            minScale = Float.parseFloat(p.getProperty("minScale", "0.12"));
            perModBudget = Integer.parseInt(p.getProperty("perModBudget", "48").trim());
            moddedTotal = Integer.parseInt(p.getProperty("moddedTotal", "220").trim());
            vanillaBudget = Integer.parseInt(p.getProperty("vanillaBudget", "300").trim());
            itemBudget = Integer.parseInt(p.getProperty("itemBudget", "64").trim());
            itemMin = Integer.parseInt(p.getProperty("itemMin", "6").trim());
            ignore = p.getProperty("ignorePackages", "");
            ignoreList = ignore.split(",");
            for (int i = 0; i < ignoreList.length; i++) ignoreList[i] = ignoreList[i].trim();
            p.setProperty("cfgVersion", CFG_VERSION);
            p.setProperty("enabled", "" + enabled); p.setProperty("adrenoOnly", "" + adrenoOnly);
            p.setProperty("affectVanilla", "" + affectVanilla); p.setProperty("tuneRustlingLeaves", "" + tuneRustling);
            p.setProperty("skipLeafTickWhenHeavy", "" + skipLeafTick); p.setProperty("targetFrameMs", "" + targetMs);
            p.setProperty("minScale", "" + minScale); p.setProperty("perModBudget", "" + perModBudget);
            p.setProperty("moddedTotal", "" + moddedTotal); p.setProperty("vanillaBudget", "" + vanillaBudget);
            p.setProperty("itemBudget", "" + itemBudget); p.setProperty("itemMin", "" + itemMin);
            p.setProperty("ignorePackages", ignore);
            try (OutputStream out = Files.newOutputStream(f)) { p.store(out, "Effect Governor config"); }
        } catch (Throwable t) { LOG.warn("Config gagal dibaca, pakai default", t); }
    }

    /** Render thread (konteks GL aktif). Default: selalu aktif; adrenoOnly=true membatasi ke Adreno/Turnip. */
    static boolean active() {
        if (!enabled) return false;
        int a = adreno;
        if (a == 0) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                if (r == null) return !adrenoOnly;
                String l = r.toLowerCase();
                boolean ok = l.contains("adreno") || l.contains("turnip") || l.contains("qualcomm") || l.contains("freedreno");
                a = (ok || !adrenoOnly) ? 1 : 2;
                adreno = a;
                LOG.info("GL_RENDERER = {} -> governor {}", r, a == 1 ? "aktif" : "nonaktif (adrenoOnly)");
            } catch (Throwable t) { adreno = adrenoOnly ? 2 : 1; }
        }
        return adreno == 1;
    }

    /** Tiap frame (Minecraft.runTick HEAD). */
    public static void frame() {
        long now = System.nanoTime();
        frames++;
        if (!frameHooked) { frameHooked = true; LOG.info("Hook frame aktif"); }
        itemCount = 0;
        if (lastFrame != 0) {
            float ms = Math.min((now - lastFrame) / 1_000_000f, 200f); // abaikan stall loading
            ema = ema * 0.92f + ms * 0.08f;
            ring[rn++ & 127] = ms;
        }
        lastFrame = now;
        if (now - lastStep > 250_000_000L) { lastStep = now; step(now); }
    }

    private static void step(long now) {
        try {
            if (frames >= 128) {
                float[] a = ring.clone();
                Arrays.sort(a);
                float p95 = a[121];
                float pressure = Math.max(ema / targetMs, p95 / (targetMs * 2f)); // rata-rata ATAU lonjakan
                float s = scale;
                if (pressure > 1.05f) s = Math.max(minScale, s * 0.85f);
                else if (pressure < 0.80f) s = Math.min(1f, s + 0.03f);
                scale = s;
                int t = s > 0.70f ? 0 : s > 0.40f ? 1 : 2;
                if (t != tier) {
                    LOG.info("Tier {} -> {} (skala={}, ema={}ms, p95={}ms)", tier, t,
                            String.format("%.2f", s), String.format("%.1f", ema), String.format("%.1f", p95));
                    tier = t;
                }
            }
            if (tuneRustling && now - startNs > 10_000_000_000L && active()) RustlingAdapter.apply(scale, tier);
            if (now - lastLog > 30_000_000_000L) {
                lastLog = now;
                if (dropped > 0 || droppedItems > 0) {
                    LOG.info("30s: {} partikel & {} item dibuang, skala={}, ema={}ms", dropped, droppedItems,
                            String.format("%.2f", scale), String.format("%.1f", ema));
                    dropped = 0; droppedItems = 0;
                }
            }
        } catch (Throwable t) { /* jangan pernah ganggu render */ }
    }

    /** true = partikel boleh ditambahkan (ParticleEngine.add). */
    public static boolean allow(Class<?> c) {
        try {
            if (!active()) return true;
            if (!addHooked) { addHooked = true; LOG.info("Hook partikel aktif"); }
            String k = KEY.get(c);
            if (k.isEmpty()) return true;
            boolean vanilla = k.equals("minecraft");
            if (vanilla && !affectVanilla) return true;
            long now = System.nanoTime();
            if (now - winStart >= 50_000_000L) { winStart = now; counts.clear(); total = 0; }
            int[] n = counts.computeIfAbsent(k, x -> new int[1]);
            float s = scale;
            int cap = Math.max(1, (int) ((vanilla ? vanillaBudget : perModBudget) * s));
            int totCap = Math.max(1, (int) (moddedTotal * s));
            if (n[0] >= cap || (!vanilla && total >= totCap)) { dropped++; return false; }
            n[0]++; if (!vanilla) total++;
            return true;
        } catch (Throwable t) { return true; }
    }

    /** true = item jatuhan boleh digambar frame ini (ItemEntityRenderer.submit). */
    public static boolean allowItem() {
        try {
            if (!active()) return true;
            if (!itemHooked) { itemHooked = true; LOG.info("Hook item aktif"); }
            int cap = Math.max(itemMin, (int) (itemBudget * scale));
            if (itemCount >= cap) { droppedItems++; return false; }
            itemCount++;
            return true;
        } catch (Throwable t) { return true; }
    }

    /** true = lewati satu tick simulasi Rustling Leaves (hanya saat tier berat, tiap tick ke-2). */
    public static boolean skipLeafTick() {
        if (!skipLeafTick || tier < 2 || !active()) return false;
        return (leafTick++ & 1) == 1;
    }
}

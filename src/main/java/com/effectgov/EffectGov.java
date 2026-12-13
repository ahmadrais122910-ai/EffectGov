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
 * Effect Governor 2.5: governor sadar-stutter + penyetelan opsi vanilla adaptif (jarak render/simulasi,
 * partikel, awan, bayangan entity, vsync), culling entity jauh, anggaran partikel/item, penyetelan
 * Rustling Leaves, dan sensor suhu SoC (best-effort). Semua gagal-aman.
 */
public final class EffectGov implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("EffectGov");
    private static final String CFG_VERSION = "3";

    // ---- config: config/effectgov.properties ----
    static boolean enabled = true, adrenoOnly = false, affectVanilla = true, tuneRustling = true, skipLeafTick = true;
    static boolean tuneVanilla = true, disableVsync = true, tuneDistance = true, entityCull = true, thermal = true;
    static float targetMs = 16.7f, minScale = 0.10f;
    static int perModBudget = 48, moddedTotal = 220, vanillaBudget = 300, itemBudget = 64, itemMin = 6;
    static int minRenderDistance = 6, minSimDistance = 5, entityMinDist = 24, entityMaxDist = 128, hotC = 80;
    static String ignore = "", profile = "performance";

    // ---- state ----
    private static volatile int adreno = 0;
    static volatile float scale = 1f;
    static volatile int tier = 0;
    private static final float[] ring = new float[128];
    private static int rn, itemCount, dropped, droppedItems, leafTick;
    private static long frames, lastFrame, lastStep, lastLog, winStart, startNs = System.nanoTime();
    private static float ema = 16f;
    private static int total;
    private static String[] ignoreList = new String[0];
    private static final HashMap<String, int[]> counts = new HashMap<>();
    private static boolean frameHooked, addHooked, itemHooked, entityHooked;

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
        Runtime.getRuntime().addShutdownHook(new Thread(VanillaTuner::restoreAll, "EffectGov-restore"));
        LOG.info("Effect Governor 2.5 dimuat (profile={}, targetMs={}, tuneVanilla={}, vsyncOff={}, entityCull={})",
                profile, targetMs, tuneVanilla, disableVsync, entityCull);
    }

    private static boolean b(Properties p, String k, boolean d) { return Boolean.parseBoolean(p.getProperty(k, "" + d).trim()); }
    private static int i(Properties p, String k, int d) { return Integer.parseInt(p.getProperty(k, "" + d).trim()); }

    private static void load() {
        try {
            Path f = FabricLoader.getInstance().getConfigDir().resolve("effectgov.properties");
            Properties p = new Properties();
            if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { p.load(in); }
            String ver = p.getProperty("cfgVersion", "");
            if (!ver.equals("2") && !ver.equals(CFG_VERSION)) p.clear();                       // v1 -> reset
            else if (ver.equals("2")) { p.remove("targetFrameMs"); p.remove("minScale"); }     // v2 -> pakai profil baru
            profile = p.getProperty("profile", "performance").trim().toLowerCase();
            float defT = profile.equals("quality") ? 28f : profile.equals("balanced") ? 20f : 16.7f;
            float defS = profile.equals("quality") ? 0.20f : profile.equals("balanced") ? 0.12f : 0.10f;
            String ts = p.getProperty("targetFrameMs", "auto").trim(), ms = p.getProperty("minScale", "auto").trim();
            targetMs = ts.equalsIgnoreCase("auto") ? defT : Float.parseFloat(ts);
            minScale = ms.equalsIgnoreCase("auto") ? defS : Float.parseFloat(ms);
            enabled = b(p, "enabled", true); adrenoOnly = b(p, "adrenoOnly", false);
            affectVanilla = b(p, "affectVanilla", true); tuneRustling = b(p, "tuneRustlingLeaves", true);
            skipLeafTick = b(p, "skipLeafTickWhenHeavy", true); tuneVanilla = b(p, "tuneVanillaOptions", true);
            disableVsync = b(p, "disableVsync", true); tuneDistance = b(p, "adaptiveDistance", true);
            entityCull = b(p, "entityCull", true); thermal = b(p, "thermalSensor", true);
            perModBudget = i(p, "perModBudget", 48); moddedTotal = i(p, "moddedTotal", 220);
            vanillaBudget = i(p, "vanillaBudget", 300); itemBudget = i(p, "itemBudget", 64); itemMin = i(p, "itemMin", 6);
            minRenderDistance = i(p, "minRenderDistance", 6); minSimDistance = i(p, "minSimulationDistance", 5);
            entityMinDist = i(p, "entityMinDistance", 24); entityMaxDist = i(p, "entityMaxDistance", 128);
            hotC = i(p, "hotCelsius", 80);
            ignore = p.getProperty("ignorePackages", "");
            ignoreList = ignore.split(",");
            for (int k = 0; k < ignoreList.length; k++) ignoreList[k] = ignoreList[k].trim();
            p.setProperty("cfgVersion", CFG_VERSION); p.setProperty("profile", profile);
            p.setProperty("targetFrameMs", ts); p.setProperty("minScale", ms);
            p.setProperty("enabled", "" + enabled); p.setProperty("adrenoOnly", "" + adrenoOnly);
            p.setProperty("affectVanilla", "" + affectVanilla); p.setProperty("tuneRustlingLeaves", "" + tuneRustling);
            p.setProperty("skipLeafTickWhenHeavy", "" + skipLeafTick); p.setProperty("tuneVanillaOptions", "" + tuneVanilla);
            p.setProperty("disableVsync", "" + disableVsync); p.setProperty("adaptiveDistance", "" + tuneDistance);
            p.setProperty("entityCull", "" + entityCull); p.setProperty("thermalSensor", "" + thermal);
            p.setProperty("perModBudget", "" + perModBudget); p.setProperty("moddedTotal", "" + moddedTotal);
            p.setProperty("vanillaBudget", "" + vanillaBudget); p.setProperty("itemBudget", "" + itemBudget);
            p.setProperty("itemMin", "" + itemMin); p.setProperty("minRenderDistance", "" + minRenderDistance);
            p.setProperty("minSimulationDistance", "" + minSimDistance); p.setProperty("entityMinDistance", "" + entityMinDist);
            p.setProperty("entityMaxDistance", "" + entityMaxDist); p.setProperty("hotCelsius", "" + hotC);
            p.setProperty("ignorePackages", ignore);
            try (OutputStream out = Files.newOutputStream(f)) { p.store(out, "Effect Governor config (profile: performance|balanced|quality)"); }
        } catch (Throwable t) { LOG.warn("Config gagal dibaca, pakai default", t); }
    }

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

    public static void frame() {
        long now = System.nanoTime();
        frames++;
        if (!frameHooked) { frameHooked = true; LOG.info("Hook frame aktif"); }
        itemCount = 0;
        if (lastFrame != 0) {
            float ms = Math.min((now - lastFrame) / 1_000_000f, 200f);
            ema = ema * 0.92f + ms * 0.08f;
            ring[rn++ & 127] = ms;
        }
        lastFrame = now;
        if (now - lastStep > 250_000_000L) { lastStep = now; step(now); }
    }

    private static void step(long now) {
        try {
            if (thermal) Thermal.poll(now);
            if (frames >= 128) {
                float[] a = ring.clone();
                Arrays.sort(a);
                float p95 = a[121];
                float pressure = Math.max(ema / targetMs, p95 / (targetMs * 2f));
                if (Thermal.hot) pressure *= 1.2f; // SoC panas -> turun lebih dulu sebelum throttling
                float s = scale;
                if (pressure > 1.05f) s = Math.max(minScale, s * 0.85f);
                else if (pressure < 0.80f) s = Math.min(1f, s + 0.03f);
                scale = s;
                int t = s > 0.70f ? 0 : s > 0.40f ? 1 : 2;
                if (t != tier) {
                    LOG.info("Tier {} -> {} (skala={}, ema={}ms, p95={}ms, suhu={}C)", tier, t,
                            String.format("%.2f", s), String.format("%.1f", ema), String.format("%.1f", p95), Thermal.maxC);
                    tier = t;
                }
            }
            if (now - startNs > 10_000_000_000L && active()) {
                if (tuneRustling) RustlingAdapter.apply(scale, tier);
                if (tuneVanilla && now - startNs > 20_000_000_000L) VanillaTuner.step(tier, now);
            }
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

    /** Kuadrat jarak maksimum entity yang digambar; Double.MAX_VALUE = tanpa batas. */
    public static double entityLimitSq() {
        try {
            if (!entityCull || !active()) return Double.MAX_VALUE;
            if (!entityHooked) { entityHooked = true; LOG.info("Hook entity aktif"); }
            double d = Math.max(entityMinDist, entityMaxDist * scale);
            return d * d;
        } catch (Throwable t) { return Double.MAX_VALUE; }
    }

    public static boolean skipLeafTick() {
        if (!skipLeafTick || tier < 2 || !active()) return false;
        return (leafTick++ & 1) == 1;
    }
}

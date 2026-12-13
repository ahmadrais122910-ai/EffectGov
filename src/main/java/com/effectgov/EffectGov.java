package com.effectgov;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.phys.AABB;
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
 * Effect Governor 3.0: pipeline partikel (cull jarak, anggaran, cache cahaya, fisika murah), throttle animateTick,
 * culling entity/item, opsi vanilla adaptif, deteksi GPU-bound vs CPU-bound, penyetelan Rustling Leaves,
 * dan laporan diagnostik (config/effectgov-report.txt). Semua gagal-aman.
 */
public final class EffectGov implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("EffectGov");
    static final String VERSION = "3.1.0";
    private static final String CFG_VERSION = "4";

    // ---- config ----
    static boolean enabled = true, adrenoOnly = false, affectVanilla = true, tuneRustling = true, skipLeafTick = true;
    static boolean tuneVanilla = true, disableVsync = true, tuneDistance = true, entityCull = true, thermal = true;
    static boolean lightCache = true, particlePhysics = true, animateThrottle = true, particleCull = true, cheapMip = true, reportOn = true;
    static float targetMs = 16.7f, minScale = 0.10f;
    static int perModBudget = 48, moddedTotal = 220, vanillaBudget = 300, itemBudget = 64, itemMin = 6;
    static int minRenderDistance = 6, minSimDistance = 5, entityMinDist = 24, entityMaxDist = 128, hotC = 80;
    static int particleMinDist = 20, particleMaxDist = 96, heavyRate = 120;
    static String ignore = "", profile = "performance";

    // ---- state ----
    private static volatile int adreno = 0;
    static volatile float scale = 1f;
    static volatile int tier = 0;
    public static volatile boolean gpuBound;
    private static String glRenderer = "?";
    private static final float[] ring = new float[512];
    private static int rn, itemCount, leafTick, animTick;
    // beban efek (permintaan partikel/dtk) -> pengurangan visual hanya jika efek benar-benar berat
    static volatile boolean effectsHeavy;
    private static float partRate;
    private static int lastPartAdd;
    private static long lastRateNs;
    // waktu CPU thread render vs waktu dinding: selisihnya = menunggu GPU/driver (GPU-bound)
    private static java.lang.management.ThreadMXBean tmx;
    private static boolean tmxOk = true;
    private static long lastCpuNs = -1;
    private static float cpuEma = 8f;
    private static long tierChangeNs;
    private static long frames, lastFrame, lastStep, lastLog, winStart, prevStep, startNs = System.nanoTime();
    private static float ema = 16f, lastP95, swapEma, swapFrameMs;
    private static long swapT0;
    private static boolean swapHooked;
    private static final double[] tierMs = new double[3];
    private static int total;
    private static double px, py, pz;
    private static boolean haveView;
    private static String[] ignoreList = new String[0];
    private static final HashMap<String, int[]> counts = new HashMap<>();
    private static boolean frameHooked;

    // ---- penghitung hook (untuk laporan) ----
    public static int cPartAdd, cPartBudget, cPartFar, cItemCalls, cItemDrop, cEntCalls, cEntCull, cAnimCalls, cAnimSkip,
            cLightCalls, cLightHit, cPhysSkip, cMip, cLeafSkip, cOptChange;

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
        LOG.info("Effect Governor {} dimuat (profile={}, targetMs={})", VERSION, profile, targetMs);
    }

    private static boolean b(Properties p, String k, boolean d) { return Boolean.parseBoolean(p.getProperty(k, "" + d).trim()); }
    private static int i(Properties p, String k, int d) { return Integer.parseInt(p.getProperty(k, "" + d).trim()); }

    private static void load() {
        try {
            Path f = FabricLoader.getInstance().getConfigDir().resolve("effectgov.properties");
            Properties p = new Properties();
            if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { p.load(in); }
            String ver = p.getProperty("cfgVersion", "");
            if (!(ver.equals("2") || ver.equals("3") || ver.equals(CFG_VERSION))) p.clear();
            else if (ver.equals("2")) { p.remove("targetFrameMs"); p.remove("minScale"); }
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
            lightCache = b(p, "particleLightCache", true); particlePhysics = b(p, "particleCheapPhysics", true);
            animateThrottle = b(p, "animateTickThrottle", true); particleCull = b(p, "particleDistanceCull", true);
            cheapMip = b(p, "cheapMipFilter", true); reportOn = b(p, "report", true);
            perModBudget = i(p, "perModBudget", 48); moddedTotal = i(p, "moddedTotal", 220);
            vanillaBudget = i(p, "vanillaBudget", 300); itemBudget = i(p, "itemBudget", 64); itemMin = i(p, "itemMin", 6);
            minRenderDistance = i(p, "minRenderDistance", 6); minSimDistance = i(p, "minSimulationDistance", 5);
            entityMinDist = i(p, "entityMinDistance", 24); entityMaxDist = i(p, "entityMaxDistance", 128);
            particleMinDist = i(p, "particleMinDistance", 20); particleMaxDist = i(p, "particleMaxDistance", 96);
            hotC = i(p, "hotCelsius", 80); heavyRate = i(p, "heavyParticlesPerSec", 120);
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
            p.setProperty("particleLightCache", "" + lightCache); p.setProperty("particleCheapPhysics", "" + particlePhysics);
            p.setProperty("animateTickThrottle", "" + animateThrottle); p.setProperty("particleDistanceCull", "" + particleCull);
            p.setProperty("cheapMipFilter", "" + cheapMip); p.setProperty("report", "" + reportOn);
            p.setProperty("perModBudget", "" + perModBudget); p.setProperty("moddedTotal", "" + moddedTotal);
            p.setProperty("vanillaBudget", "" + vanillaBudget); p.setProperty("itemBudget", "" + itemBudget);
            p.setProperty("itemMin", "" + itemMin); p.setProperty("minRenderDistance", "" + minRenderDistance);
            p.setProperty("minSimulationDistance", "" + minSimDistance); p.setProperty("entityMinDistance", "" + entityMinDist);
            p.setProperty("entityMaxDistance", "" + entityMaxDist); p.setProperty("particleMinDistance", "" + particleMinDist);
            p.setProperty("particleMaxDistance", "" + particleMaxDist); p.setProperty("hotCelsius", "" + hotC); p.setProperty("heavyParticlesPerSec", "" + heavyRate);
            p.setProperty("ignorePackages", ignore);
            try (OutputStream out = Files.newOutputStream(f)) { p.store(out, "Effect Governor config (profile: performance|balanced|quality)"); }
            if (entityCull && (FabricLoader.getInstance().isModLoaded("entityculling") || FabricLoader.getInstance().isModLoaded("moreculling"))) {
                entityCull = false; // sudah ditangani mod culling lain
                LOG.info("Mod culling lain terdeteksi, culling entity bawaan dimatikan");
            }
        } catch (Throwable t) { LOG.warn("Config gagal dibaca, pakai default", t); }
    }

    static boolean active() {
        if (!enabled) return false;
        int a = adreno;
        if (a == 0) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                if (r == null) return !adrenoOnly;
                glRenderer = r;
                String l = r.toLowerCase();
                boolean ok = l.contains("adreno") || l.contains("turnip") || l.contains("qualcomm") || l.contains("freedreno");
                a = (ok || !adrenoOnly) ? 1 : 2;
                adreno = a;
                LOG.info("GL_RENDERER = {} -> governor {}", r, a == 1 ? "aktif" : "nonaktif (adrenoOnly)");
            } catch (Throwable t) { adreno = adrenoOnly ? 2 : 1; }
        }
        return adreno == 1;
    }

    public static long frames() { return frames; }

    // ---- pengukuran waktu swap buffer (Window.updateDisplay) untuk membedakan GPU-bound vs CPU-bound ----
    public static void swapBegin() { swapT0 = System.nanoTime(); swapHooked = true; }
    public static void swapEnd() { if (swapT0 != 0) swapFrameMs += (System.nanoTime() - swapT0) / 1_000_000f; }

    public static void frame() {
        long now = System.nanoTime();
        frames++;
        if (!frameHooked) { frameHooked = true; LOG.info("Hook frame aktif"); }
        itemCount = 0;
        if (lastFrame != 0) {
            float ms = Math.min((now - lastFrame) / 1_000_000f, 200f);
            ema = ema * 0.92f + ms * 0.08f;
            ring[rn++ & 511] = ms;
            swapEma = swapEma * 0.92f + Math.min(swapFrameMs, ms) * 0.08f;
            swapFrameMs = 0f;
            long c = cpuNow();
            if (c >= 0 && lastCpuNs >= 0) cpuEma = cpuEma * 0.92f + Math.min((c - lastCpuNs) / 1_000_000f, ms) * 0.08f;
            lastCpuNs = c;
        }
        lastFrame = now;
        if ((frames & 3) == 0) view();
        if (now - lastStep > 250_000_000L) { lastStep = now; step(now); }
    }

    private static long cpuNow() {
        if (!tmxOk) return -1;
        try {
            if (tmx == null) {
                tmx = java.lang.management.ManagementFactory.getThreadMXBean();
                if (!tmx.isCurrentThreadCpuTimeSupported()) { tmxOk = false; return -1; }
            }
            return tmx.getCurrentThreadCpuTime();
        } catch (Throwable t) { tmxOk = false; return -1; }
    }

    private static void view() {
        try {
            Minecraft m = Minecraft.getInstance();
            if (m != null && m.player != null) { px = m.player.getX(); py = m.player.getY(); pz = m.player.getZ(); haveView = true; }
            else haveView = false;
        } catch (Throwable t) { haveView = false; }
    }

    private static void step(long now) {
        try {
            double dt = prevStep == 0 ? 0 : (now - prevStep) / 1e6;
            prevStep = now;
            if (dt > 0 && dt < 2000) tierMs[tier] += dt;
            if (lastRateNs != 0 && now > lastRateNs) {
                float r = (cPartAdd - lastPartAdd) * 1e9f / (now - lastRateNs);
                partRate = partRate * 0.6f + r * 0.4f;
                effectsHeavy = effectsHeavy ? partRate > 30f : partRate > heavyRate; // histeresis
            }
            lastPartAdd = cPartAdd; lastRateNs = now;
            if (thermal) Thermal.poll(now);
            if (frames >= 128) {
                int n = (int) Math.min(frames - 1, 512L);
                float[] a = Arrays.copyOf(ring, n);
                Arrays.sort(a);
                float p95 = a[Math.min(n - 1, (int) (n * 0.95f))]; // jendela ~512 frame, bukan 1 detik
                lastP95 = p95;
                gpuBound = (tmxOk && cpuEma < 0.6f * ema) || (swapHooked && swapEma > 0.5f * ema);
                float pressure = Math.max(ema / targetMs, p95 / (targetMs * 2f));
                if (Thermal.hot) pressure *= 1.2f;
                float s = scale;
                if (pressure > 1.05f) s = Math.max(minScale, s * (gpuBound ? 0.80f : 0.85f));
                else if (pressure < 0.80f) s = Math.min(1f, s + 0.03f);
                scale = s;
                int t = s > 0.70f ? 0 : s > 0.40f ? 1 : 2;
                if (t != tier && now - tierChangeNs > 4_000_000_000L) { // jeda minimal 4 dtk antar-tier (anti bolak-balik)
                    LOG.info("Tier {} -> {} (skala={}, ema={}ms, p95={}ms, swap={}ms, suhu={}C)", tier, t,
                            String.format("%.2f", s), String.format("%.1f", ema), String.format("%.1f", p95),
                            String.format("%.1f", swapEma), Thermal.maxC);
                    tier = t;
                    tierChangeNs = now;
                }
            }
            if (now - startNs > 10_000_000_000L && active()) {
                if (tuneRustling) RustlingAdapter.apply(scale, tier);
                if (tuneVanilla && now - startNs > 20_000_000_000L) VanillaTuner.step(tier, now);
            }
            if (now - lastLog > 30_000_000_000L) { lastLog = now; report(); }
        } catch (Throwable t) { /* jangan pernah ganggu render */ }
    }

    private static void report() {
        if (!reportOn) return;
        try {
            double tot = Math.max(1, tierMs[0] + tierMs[1] + tierMs[2]);
            StringBuilder s = new StringBuilder(1024);
            s.append("Effect Governor ").append(VERSION).append(" - laporan (diperbarui tiap 30 detik)\n");
            s.append("GL_RENDERER: ").append(glRenderer).append('\n');
            s.append(String.format("Frame: rata-rata %.1f ms (~%.0f FPS), p95 %.1f ms, skala %.2f, tier %d%n", ema, 1000f / ema, lastP95, scale, tier));
            s.append(swapHooked
                    ? String.format("Swap buffer: %.1f ms (%.0f%% frame) -> %s%n", swapEma, 100f * swapEma / Math.max(1f, ema), gpuBound ? "GPU-BOUND (hook CPU kurang berpengaruh)" : "CPU-bound")
                    : "Swap buffer: TIDAK TERUKUR (hook Window.updateDisplay tidak cocok)\n");
            s.append(String.format("Thread render: CPU %.1f ms dari %.1f ms frame (menunggu %.0f%%) -> %s%n", cpuEma, ema,
                    100f * (1f - cpuEma / Math.max(1f, ema)), !tmxOk ? "tidak terukur" : gpuBound ? "GPU-BOUND" : "CPU-bound"));
            s.append(String.format("Beban efek: partikel ~%.0f/dtk (berat=%b)%n", partRate, effectsHeavy));
            s.append(VanillaTuner.status()).append('\n');
            s.append(String.format("Waktu per tier: T0 %.0f%%, T1 %.0f%%, T2 %.0f%%%n", 100 * tierMs[0] / tot, 100 * tierMs[1] / tot, 100 * tierMs[2] / tot));
            s.append(gcInfo()).append('\n');
            s.append("Suhu maks CPU/GPU: ").append(Thermal.maxC).append(" C (panas=").append(Thermal.hot).append(")\n");
            s.append("-- hook (0 panggilan = hook TIDAK cocok dengan versi game) --\n");
            s.append("partikel add: ").append(cPartAdd).append(", dibuang anggaran: ").append(cPartBudget).append(", dibuang jarak: ").append(cPartFar).append('\n');
            s.append("cache cahaya partikel: ").append(cLightHit).append('/').append(cLightCalls).append(" hit; fisika partikel dilewati: ").append(cPhysSkip).append('\n');
            s.append("animateTick: ").append(cAnimCalls).append(" panggilan, ").append(cAnimSkip).append(" dilewati\n");
            s.append("item: ").append(cItemCalls).append(" panggilan, ").append(cItemDrop).append(" dibuang\n");
            s.append("entity: ").append(cEntCalls).append(" panggilan, ").append(cEntCull).append(" di-cull\n");
            s.append("filter mip diturunkan: ").append(cMip).append("; tick Rustling dilewati: ").append(cLeafSkip).append("; perubahan opsi vanilla: ").append(cOptChange).append('\n');
            Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("effectgov-report.txt"), s.toString());
        } catch (Throwable t) { /* abaikan */ }
    }

    private static String gcInfo() {
        try {
            long c = 0, t = 0;
            for (var gb : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
                if (gb.getCollectionCount() > 0) c += gb.getCollectionCount();
                if (gb.getCollectionTime() > 0) t += gb.getCollectionTime();
            }
            Runtime r = Runtime.getRuntime();
            return "GC sejak start: " + c + " kali, total " + t + " ms; heap " + ((r.totalMemory() - r.freeMemory()) >> 20) + "/" + (r.maxMemory() >> 20) + " MB";
        } catch (Throwable e) { return "GC: tidak terbaca"; }
    }

    // ---------------- partikel ----------------
    /** true = partikel boleh ditambahkan (ParticleEngine.add): cull jarak lalu anggaran per-mod. */
    public static boolean allowParticle(Particle p) {
        try {
            if (!active()) return true;
            cPartAdd++;
            if (particleCull && haveView) {
                AABB bb = p.getBoundingBox();
                double dx = (bb.minX + bb.maxX) * 0.5 - px, dy = (bb.minY + bb.maxY) * 0.5 - py, dz = (bb.minZ + bb.maxZ) * 0.5 - pz;
                double d = Math.max(particleMinDist, particleMaxDist * scale);
                if (dx * dx + dy * dy + dz * dz > d * d) { cPartFar++; return false; }
            }
            return allow(p.getClass());
        } catch (Throwable t) { return true; }
    }

    private static boolean allow(Class<?> c) {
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
        if (n[0] >= cap || (!vanilla && total >= totCap)) { cPartBudget++; return false; }
        n[0]++; if (!vanilla) total++;
        return true;
    }

    /** Berapa frame cahaya partikel boleh di-cache (0 = nonaktif). */
    public static int lightCacheFrames() {
        if (!lightCache || !active()) return 0;
        return tier == 0 ? 3 : tier == 1 ? 5 : 8;
    }

    /** Fisika (tabrakan) partikel murah saat tier berat. */
    public static boolean skipParticlePhysics() {
        if (!particlePhysics || tier < 2 || !effectsHeavy || !active()) return false;
        cPhysSkip++;
        return true;
    }

    // ---------------- dunia / render ----------------
    /** ClientLevel.animateTick (ratusan blok acak per tick -> partikel ambient): dilewati sebagian saat tertekan. */
    public static boolean animateSkip() {
        cAnimCalls++;
        if (!animateThrottle || tier == 0 || !effectsHeavy || !active()) return false;
        boolean skip = tier == 1 ? ((animTick++ & 1) == 1) : ((animTick++ % 3) != 0);
        if (skip) cAnimSkip++;
        return skip;
    }

    public static boolean allowItem() {
        try {
            cItemCalls++;
            if (!active()) return true;
            int cap = Math.max(itemMin, (int) (itemBudget * scale));
            if (itemCount >= cap) { cItemDrop++; return false; }
            itemCount++;
            return true;
        } catch (Throwable t) { return true; }
    }

    public static double entityLimitSq() {
        try {
            cEntCalls++;
            if (!entityCull || !active()) return Double.MAX_VALUE;
            double d = Math.max(entityMinDist, entityMaxDist * scale);
            return d * d;
        } catch (Throwable t) { return Double.MAX_VALUE; }
    }

    public static boolean skipLeafTick() {
        if (!skipLeafTick || tier < 2 || !active()) return false;
        boolean skip = (leafTick++ & 1) == 1;
        if (skip) cLeafSkip++;
        return skip;
    }

    /** Filter minify trilinear -> bilinear antar-mip (hemat fetch tekstur di Adreno). */
    public static int cheapMip(int param) {
        if (!cheapMip || !active()) return param;
        int out = param == 0x2703 ? 0x2701 : param == 0x2702 ? 0x2700 : param;
        if (out != param) cMip++;
        return out;
    }
}

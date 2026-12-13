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
import java.util.HashMap;
import java.util.Properties;

/**
 * Effect Governor: anggaran (budget) partikel per-mod yang menyesuaikan diri dengan frame time.
 * Hanya menyentuh partikel dari kelas non-vanilla (kecuali affectVanilla=true). Gagal-aman.
 */
public final class EffectGov implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("EffectGov");

    // ---- config: config/effectgov.properties ----
    static boolean enabled = true, adrenoOnly = true, affectVanilla = false;
    static float targetMs = 20f;      // target frame time (20ms ~ 50 FPS)
    static float minScale = 0.15f;    // batas bawah skala anggaran
    static int perModBudget = 48;     // partikel/tick per mod pada skala 1.0
    static int moddedTotal = 220;     // total partikel modded/tick pada skala 1.0
    static int vanillaBudget = 400;   // dipakai jika affectVanilla=true
    static String ignore = "";        // awalan package yang dikecualikan, pisah koma

    private static volatile int adreno = 0;
    private static volatile float scale = 1f;
    private static float ema = 16f;
    private static long lastFrame, lastAdjust, lastLog, winStart;
    private static int total, dropped;
    private static String[] ignoreList = new String[0];
    private static final HashMap<String, int[]> counts = new HashMap<>();
    private static boolean frameHooked, addHooked;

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
        LOG.info("Effect Governor dimuat (enabled={}, adrenoOnly={}, targetMs={}, perModBudget={})",
                enabled, adrenoOnly, targetMs, perModBudget);
    }

    private static void load() {
        try {
            Path f = FabricLoader.getInstance().getConfigDir().resolve("effectgov.properties");
            Properties p = new Properties();
            if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) { p.load(in); }
            enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
            adrenoOnly = Boolean.parseBoolean(p.getProperty("adrenoOnly", "true"));
            affectVanilla = Boolean.parseBoolean(p.getProperty("affectVanilla", "false"));
            targetMs = Float.parseFloat(p.getProperty("targetFrameMs", "20"));
            minScale = Float.parseFloat(p.getProperty("minScale", "0.15"));
            perModBudget = Integer.parseInt(p.getProperty("perModBudget", "48").trim());
            moddedTotal = Integer.parseInt(p.getProperty("moddedTotal", "220").trim());
            vanillaBudget = Integer.parseInt(p.getProperty("vanillaBudget", "400").trim());
            ignore = p.getProperty("ignorePackages", "");
            ignoreList = ignore.split(",");
            for (int i = 0; i < ignoreList.length; i++) ignoreList[i] = ignoreList[i].trim();
            p.setProperty("enabled", "" + enabled); p.setProperty("adrenoOnly", "" + adrenoOnly);
            p.setProperty("affectVanilla", "" + affectVanilla); p.setProperty("targetFrameMs", "" + targetMs);
            p.setProperty("minScale", "" + minScale); p.setProperty("perModBudget", "" + perModBudget);
            p.setProperty("moddedTotal", "" + moddedTotal); p.setProperty("vanillaBudget", "" + vanillaBudget);
            p.setProperty("ignorePackages", ignore);
            try (OutputStream out = Files.newOutputStream(f)) { p.store(out, "Effect Governor config"); }
        } catch (Throwable t) { LOG.warn("Config gagal dibaca, pakai default", t); }
    }

    /** Render thread, konteks GL aktif. */
    private static boolean active() {
        if (!enabled) return false;
        if (!adrenoOnly) return true;
        int a = adreno;
        if (a == 0) {
            try {
                String r = GL11.glGetString(GL11.GL_RENDERER);
                if (r == null) return false;
                String l = r.toLowerCase();
                a = (l.contains("adreno") || l.contains("turnip") || l.contains("qualcomm")) ? 1 : 2;
                adreno = a;
                LOG.info("GL_RENDERER = {} -> {}", r, a == 1 ? "Adreno, governor aktif" : "bukan Adreno, nonaktif");
            } catch (Throwable t) { adreno = 2; return false; }
        }
        return a == 1;
    }

    /** Dipanggil tiap frame (Minecraft.runTick). Menyesuaikan skala anggaran dari EMA frame time. */
    public static void frame() {
        long now = System.nanoTime();
        if (!frameHooked) { frameHooked = true; LOG.info("Hook frame aktif"); }
        if (lastFrame != 0) {
            float ms = Math.min((now - lastFrame) / 1_000_000f, 200f); // abaikan stall loading
            ema = ema * 0.92f + ms * 0.08f;
        }
        lastFrame = now;
        if (now - lastAdjust > 250_000_000L) {
            lastAdjust = now;
            float s = scale;
            if (ema > targetMs * 1.10f) s = Math.max(minScale, s * 0.88f);
            else if (ema < targetMs * 0.90f) s = Math.min(1f, s + 0.04f);
            scale = s;
        }
        if (now - lastLog > 30_000_000_000L) {
            lastLog = now;
            if (dropped > 0) { LOG.info("30s: {} partikel dibuang, skala={}, frame={}ms", dropped, String.format("%.2f", scale), String.format("%.1f", ema)); dropped = 0; }
        }
    }

    /** true = partikel boleh ditambahkan. Dipanggil dari ParticleEngine.add(). */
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
}

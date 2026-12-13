package com.effectgov;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Sensor suhu SoC best-effort via /sys/class/thermal (hanya zona cpu/gpu). Mati sendiri jika tak bisa dibaca. */
final class Thermal {
    static volatile boolean hot;
    static volatile int maxC = -1;
    private static boolean off, init;
    private static long next;
    private static final List<Path> zones = new ArrayList<>();

    static void poll(long now) {
        if (off || now < next) return;
        next = now + 5_000_000_000L;
        try {
            if (!init) {
                init = true;
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(Path.of("/sys/class/thermal"), "thermal_zone*")) {
                    for (Path z : ds) {
                        try {
                            String type = Files.readString(z.resolve("type")).trim().toLowerCase();
                            if (type.contains("gpu") || type.contains("cpu")) {
                                Files.readString(z.resolve("temp")); // uji bisa dibaca
                                zones.add(z.resolve("temp"));
                            }
                        } catch (Throwable ignored) { }
                    }
                }
                if (zones.isEmpty()) { off = true; EffectGov.LOG.info("Sensor suhu tidak tersedia/tidak bisa dibaca, dinonaktifkan"); return; }
                EffectGov.LOG.info("Sensor suhu: {} zona cpu/gpu terbaca", zones.size());
            }
            int mx = -1;
            for (Path p : zones) {
                try {
                    int v = Integer.parseInt(Files.readString(p).trim());
                    if (v > 1000) v /= 1000;
                    if (v > mx) mx = v;
                } catch (Throwable ignored) { }
            }
            maxC = mx;
            hot = mx >= EffectGov.hotC;
        } catch (Throwable t) { off = true; }
    }
}

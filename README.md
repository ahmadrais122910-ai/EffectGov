# Effect Governor 2.5 (Fabric, MC 26.1.2, loader 0.20.1)
Mod client-only tanpa Fabric API, dioptimalkan untuk Snapdragon/Adreno (uji POCO F3).
Profil di config/effectgov.properties: profile=performance (default, target ~60 FPS) | balanced | quality.
Modul:
- Governor: skala anggaran dari EMA + p95 frame time (+ bias suhu SoC jika sensor terbaca) -> tier 0/1/2.
- Opsi vanilla adaptif (hanya di dunia, nilai asli dipulihkan): partikel, awan, bayangan entity, entityDistanceScaling,
  weatherRadius, vsync mati, jarak render/simulasi turun bertahap (min 6/5) saat tier 2 lama & naik lagi saat stabil.
- Culling entity jauh (kecuali pemain & entity besar), anggaran partikel per-mod, batas item jatuhan.
- Rustling Leaves: penyetelan runtime + lewati tick tiap ke-2 saat tier 2.
Log "EffectGov": Hook frame/partikel/item/entity aktif, "Tier a -> b", "renderDistance: x -> y", "Sensor suhu".
Matikan bagian tertentu: tuneVanillaOptions, disableVsync, adaptiveDistance, entityCull, thermalSensor = false.
JVM (launcher): -XX:+UseG1GC -XX:MaxGCPauseMillis=40 -Dmax.bg.threads=3 ; -Xms sama dengan -Xmx.

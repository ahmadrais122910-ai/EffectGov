# Effect Governor 3.0 (Fabric, MC 26.1.2, loader 0.20.1)
Mod client-only tanpa Fabric API untuk Snapdragon/Adreno (uji POCO F3). Profil: performance (default) | balanced | quality.
Baru di 3.0:
- Pipeline partikel: cull jarak di add(), anggaran per-mod, CACHE cahaya partikel (3-8 frame), fisika tabrakan dimatikan di tier 2.
- animateTick (ratusan blok acak/tick yang memicu partikel ambient semua mod) dilewati sebagian saat tertekan.
- Deteksi GPU-bound vs CPU-bound (waktu swap buffer); GPU-bound -> jarak render turun lebih cepat.
- Filter mip trilinear->bilinear (hemat fetch tekstur), culling entity/item, penyetelan Rustling Leaves, opsi vanilla adaptif, sensor suhu.
- LAPORAN: config/effectgov-report.txt (tiap 30 detik): FPS, tier, GPU/CPU-bound, dan jumlah panggilan tiap hook.
  Hook dengan 0 panggilan = tidak cocok dengan 26.1.2 -> kirim file ini agar bisa diperbaiki tepat sasaran.
Matikan bagian: tuneVanillaOptions, disableVsync, adaptiveDistance, entityCull, particleLightCache, particleCheapPhysics,
animateTickThrottle, particleDistanceCull, cheapMipFilter, thermalSensor, report = false.
Tips launcher: turunkan Resolution Scale (0.7-0.85) dan jarak bayangan/volumetrik di shader pack; JVM: -XX:+UseG1GC
-XX:MaxGCPauseMillis=40 -Dmax.bg.threads=3 -Xms=Xmx.

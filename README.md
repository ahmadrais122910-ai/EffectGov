# Effect Governor 2.0 (Fabric, MC 26.1.2, loader 0.20.1)
Mod client-only, tanpa Fabric API. Governor sadar-stutter: skala anggaran dihitung dari EMA DAN p95 frame time.
Modul:
- Partikel: anggaran per-mod/tick (package kelas partikel) + total modded + vanilla, diskalakan governor.
- Item jatuhan: batas jumlah ItemEntity yang digambar per frame (jalan sebelum ItemPhysic Lite).
- Rustling Leaves: maxLeaves/spawnRadius/litterDistance/leavesPerBreak/windEvents/entityStrength diturunkan
  otomatis saat tertekan, bayangan daun dimatikan (tier>=1), tick simulasi dilewati tiap ke-2 (tier 2).
  Nilai asli dari config pengguna dipulihkan saat performa membaik.
Config: config/effectgov.properties (v1 di-reset otomatis). Log: cari "EffectGov" (Hook frame/partikel/item aktif,
"Tier a -> b" menunjukkan governor bereaksi). adrenoOnly=false secara default (selalu aktif).
Saran JVM (launcher Android): -XX:+UseG1GC -XX:MaxGCPauseMillis=40 -Xms sama dengan -Xmx (mis. 3G pada 6GB RAM).

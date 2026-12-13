# Effect Governor (Fabric, MC 26.1.2, loader 0.20.1)
Mod client-only. Membatasi partikel/efek berat dari MOD LAIN secara adaptif (anggaran per-mod per-tick,
diskalakan oleh EMA frame time). Vanilla tidak disentuh (affectVanilla=false). Aktif hanya di Adreno/Turnip.
Config: config/effectgov.properties (targetFrameMs, perModBudget, moddedTotal, ignorePackages, ...).
Log: cari "EffectGov" di latest.log ("Hook frame aktif", "Hook partikel aktif" = hook cocok).
Build: push ke GitHub -> tab Actions -> unduh artifact jar.
Saran JVM (launcher Android, RAM 6-8GB): -XX:+UseG1GC -XX:MaxGCPauseMillis=50 -Xms=Xmx agar GC tidak bikin stutter.

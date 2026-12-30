# AGENTS.md — Auralis

## Arquitectura
- **Patrón:** MVVM + `StateFlow` inmutable (flujo unidireccional) + DI manual en `AppContainer`.
- **Reproducción:** Jetpack Media3 (`ExoPlayer` + `MediaSessionService`) en `playback/AuralisPlaybackService.kt` con soporte de segundo plano, notificación, foco de audio y `User-Agent`/headers sincronizados por pista vía `PlaybackHeaderRegistry`.
- **Fuente Online desacoplada:** Interfaz `domain/repository/MusicSourceRepository.kt` con implementación única basada en YouTube Music InnerTube (`data/remote/YouTubeMusicSourceRepository.kt` + `data/remote/InnerTubeParser.kt`) y letras reales vía LRCLIB (`data/remote/LrclibLyricsRepository.kt`).
- **Descargas:** `WorkManager` (`data/download/TrackDownloadWorker.kt`) procesando `download_queue` en serie (1 descarga activa a la vez) con notificación de progreso real y almacenamiento Scoped Storage en `Music/Auralis/` vía `MediaStore` (etiqueta `ALBUM` normalizada con fallback `"Sencillos"`).
- **Persistencia Offline-First:**
  - `Room` (`data/local/db/AuralisDatabase.kt`, `version = 2` con `MIGRATION_1_2`) para historial de búsquedas, registro de descargas propias, cola de descargas (`download_queue`), playlists y caché de letras. Toda actualización de esquema DEBE subir `version` con migración explícita (`MIGRATION_X_Y`), nunca `fallbackToDestructiveMigration`.
  - `DataStore Preferences` (`data/local/prefs/UserPreferencesRepository.kt`) para calidad de descarga por defecto, shuffle, repeat, tema y cookies cifradas con Android Keystore AES-256-GCM (`SecureCookieCipher`).

## UI y Sistema de Diseño
- **Paleta nocturna por defecto:** Background `#0D0216` / `#10002B`, Surface `#240046` / `#290F20`, SurfaceVariant `#3C096C` / `#3E1731`, Primary `#9D4EDD`, Secondary `#943673` / `#C77DFF`, texto principal `#F5EEFF`, texto secundario `#C8B6E2`.
- **Tipografía:** `Inter` empaquetada localmente en `res/font/inter.ttf`.
- **Componentes reutilizables obligatorios (`ui/components/`):** Prohibido usar `Button` genéricos sin estilo. Reutilizar `AuralisPrimaryButton`, `AuralisSecondaryButton`, `TrackCard`, `AuralisFilterChip`, `QualitySelectorSheet`, `StatusBanner`, `EmptyStateView`, `MiniPlayerBar`.
- **Bloom dinámico:** Extraído con `androidx.palette` desde la carátula con fallback a `#5A189A` y `#7F2E62`.
- **Accesibilidad:** Touch targets mínimos de `48.dp`, `contentDescription` significativos, `testTag` en controles principales.

## Reglas Anti-AI-Slop y Seguridad
1. Cero `TODO`, cero datos falsos, cero APIs inventadas.
2. Nunca silenciar excepciones (`catch (e: Exception) {}`). Propagar siempre `CancellationException`.
3. Prohibido imprimir cookies, `SAPISID`, `visitorData` o headers `Authorization`/`Cookie` en logs.
4. No enviar cookies web a clientes móviles/VR/TV en `/youtubei/v1/player`.
5. Guardar timestamps en epoch UTC (`System.currentTimeMillis()`) y formatear con `TimeZone.getDefault()` y `Locale.getDefault()` en `ui/util/TimeFormat.kt`.
6. No modificar `signingConfigs`, `debug.keystore` ni crear `local.properties`.

# Auralis

Reproductor de música nativo para Android (**Kotlin + Jetpack Compose + Material 3**) con enfoque híbrido **online + offline-first**. Permite buscar, escuchar y descargar canciones desde YouTube Music, además de reproducir tu biblioteca local almacenada en `Music/`.

---

## Características principales

- **Explorar (Online):**
  - Búsqueda en tiempo real con sugerencias de autocompletado y búsqueda de álbumes completos.
  - Recomendaciones y tendencias con recarga deslizante (*pull-to-refresh*).
  - Conexión opcional con tu cuenta de YouTube Music (vía `WebView` con cookies cifradas mediante Android Keystore) para cargar tu feed personal.
- **Descargas y cola:**
  - Descarga individual, por selección múltiple o de álbumes completos.
  - Cola de descargas gestionada con `WorkManager`, progreso en tiempo real y notificación persistente.
  - Almacenamiento en la carpeta pública `Music/Auralis/` mediante `MediaStore`, conservando metadatos (`TITLE`, `ARTIST`, `ALBUM`).
- **Biblioteca Offline:**
  - Escaneo automático de archivos locales en `Music/` diferenciado de las descargas propias de Auralis.
  - Filtros por **Todas**, **Descargadas**, **Locales**, **Me gusta**, **Artistas**, **Álbumes** y **Playlists**.
  - Agrupación automática por álbum al descargar (con respaldo en *Sencillos*).
- **Reproductor completo:**
  - Reproducción en segundo plano con **Jetpack Media3** (`ExoPlayer` + `MediaSessionService`).
  - Fondo con efecto *bloom* dinámico extraído de la carátula (`Palette`).
  - Letras sincronizadas (LRCLIB) accesibles tocando la carátula.
  - Controles de **Aleatorio (*Shuffle*) determinista**, **Repetir**, **Me gusta**, **Cola (*Up Next*)** y **Temporizador de apagado**.
- **Actualizaciones integradas:**
  - Verificación automática de nuevas versiones desde GitHub Releases con aviso configurable (*Actualizar ahora*, *Recuérdame más tarde*, *No actualizar* por 7 días).
- **Diseño:**
  - Modo oscuro nocturno por defecto (paleta *Vivid Nightfall* / acentos ciruela) y soporte preparado para modo claro.
  - Tipografía local `Inter` y componentes reutilizables propios.

---

## Stack técnico

- **Lenguaje y UI:** Kotlin, Jetpack Compose, Material 3, Navigation adaptativa.
- **Arquitectura:** MVVM + `StateFlow` (estado inmutable) + DI manual (`AppContainer`).
- **Audio:** Jetpack Media3 (`ExoPlayer` + `MediaSessionService`).
- **Red y extracción:** OkHttp, InnerTube API (feed, búsqueda y álbumes), `NewPipeExtractor` (resolución de audio) y LRCLIB (letras).
- **Persistencia:** Room (migraciones explícitas, sin `fallbackToDestructiveMigration`), DataStore Preferences y Android Keystore (AES-256-GCM para cookies).
- **Descargas y tareas:** WorkManager + MediaStore (Scoped Storage).
- **Imágenes y color:** Coil + AndroidX Palette.
- **Requisitos:** Android 8.0+ (`minSdk = 26`).

---

## Instalación

1. Ve a la sección de [**Releases**](https://github.com/Dylianj/Auralis/releases) en GitHub.
2. Descarga el archivo `.apk` de la última versión.
3. Instálalo en tu dispositivo Android (activa *Instalar apps desconocidas* si el sistema lo solicita).
4. Al abrir la app, concede el permiso de acceso a audio para escanear tu carpeta `Music/`.

---

## Compilación y CI/CD

El repositorio incluye un flujo automático en `.github/workflows/release.yml` que, al subir un tag con formato `v*.*.*`:

1. Ejecuta los tests unitarios (`./gradlew :app:testDebugUnitTest`).
2. Compila y firma el APK usando los secrets configurados en GitHub (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
3. Publica automáticamente el Release con el `.apk` adjunto.

Para publicar una nueva versión:

```bash
git tag v1.1.5
git push origin v1.1.5

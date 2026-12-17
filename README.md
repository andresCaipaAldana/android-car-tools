# 🚗 Android Car Tools

Suite de aplicaciones nativas ligeras en **Kotlin / Android** diseñadas para radios chinos Android de bajos recursos (**2 GB RAM, Android 8.1+ / API 24+, pantalla `1024×600` landscape**, ej. Allwinner T3L / Topway `TW2-X`).

---

## 📱 Apps incluidas

### 1. [`YtmCar`](./YtmCar) — Cliente nativo 1:1 de `ytm-rs` para Android Car (~86 MB RAM)
Adaptación nativa para Android inspirada 1:1 en la interfaz y arquitectura de [grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs) (licencia GPL-3.0), sin necesidad de iniciar sesión en tu cuenta principal de Google:

- **Interfaz 1:1 de `ytm-rs`:** Barra lateral colapsable (`Home`, `Explore`, `Library`, `Downloads`, `Importar Playlist` por link/ID), tipografías oficiales (`Inter`, `DM Sans`, `Google Sans Flex`, `Figtree`, `Instrument Sans` + `lucide.ttf`), barra inferior y pantalla *Now Playing*.
- **30 Temas oficiales:** Incluye los 30 presets (`Apple Music`, `ytm-rs`, `Material 3`, `Spicy`, `Spinning Record` con disco de vinilo giratorio, `reCover`, `Burn`, `Expressive`, etc.), modo claro/oscuro y fondo animado **Kawarp** derivado de la portada.
- **Letras Karaoke sincronizadas palabra por palabra:** Soporta TTML (Better Lyrics / Unison), LRC (LRCLib) y letras de YouTube Music, con toque en cualquier verso para saltar a ese segundo.
- **Modo Hi-Fi + Ecualizador para carro:** Prioridad `Opus 48 kHz (~160 kbps, itag 251)` con fallback automático a `HLS AAC-LC 128 kbps` (sin corte de 1 MiB) + Ecualizador de hardware, `Bass Boost` y `Ganancia` con presets (`Car Hi-Fi`, `Bass Boost`, `Rock`, `Pop`, `Vocal`, `Flat`, `Custom`).
- **Descargas 100 % Offline completas:** Descarga el audio (`.m4a` sin recodificar con portada `covr` y letra `©lyr` embebidas), la portada HD (`.jpg`) y las letras sincronizadas (`.lrc` + karaoke `.json`).
- **Integración CarPlay / NeonDrive:** Servicio en segundo plano `MediaSession` + broadcast `com.android.music.metachanged` para controlarlo desde la barra flotante mientras navegas con el mapa.
- **Certificados `ISRG Root X1/X2` incluidos:** Funciona sobre HTTPS en radios Android 8.1 antiguos sin errores SSL.

---

### 2. [`NeonDrive`](./NeonDrive) — Dashboard estilo CarPlay con Mapa 3D, Fotomultas y Radio FM (~62 MB RAM)
Dashboard táctil para el radio del carro con navegación ligera y temas personalizables:

- **Mapa 3D con edificios extruidos:** Perspectiva cockpit 3D (`50°`), velocímetro circular en vivo, rutas paso a paso con OSRM + fallback TLS para Android 8.1.
- **99 Fotomultas oficiales offline (Valle de Aburrá y Oriente):** Alertas visuales y de voz TTS configurables.
- **Recomendaciones rápidas:** Centros Comerciales, Supermercados, Pueblos Cercanos y las 21 estaciones del Metro de Medellín (Línea A ordenadas de Sur a Norte).
- **Temas personalizados:** Halo UNSC, Snoopy, Halloween, Primavera y capa superponible de Navidad.
- **Barra flotante CarPlay + Control Bluetooth y Radio FM Topway (`TWUtil`)**.

---

## 🛠 Cómo compilar

Requisitos: **JDK 17** y **Android SDK (`compileSdk 32`, `build-tools 32.0.0`)**.

```bash
# Compilar YtmCar (ytm-rs para Android Car)
cd YtmCar
./gradlew assembleRelease

# Compilar NeonDrive (Dashboard CarPlay 3D)
cd ../NeonDrive
./gradlew assembleRelease
```

---

## 🙏 Créditos y Licencias
- `YtmCar` está inspirado en la interfaz, temas, fuentes y arquitectura InnerTube/Letras de **[grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs)** (GPL-3.0).
- Tipografías bajo licencias abiertas SIL OFL 1.1 e íconos Lucide bajo licencia ISC.

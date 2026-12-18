<p align="center">
  <img src="docs/app-icon.png" width="120" alt="Running Remote Icon" />
</p>

<h1 align="center">Running Remote</h1>

<p align="center">
  <strong>Mando a distancia Bluetooth (BLE) + Rutinas automáticas para cintas de andar/correr compatibles con FitShow y FTMS</strong><br/>
  Sustituye el mando físico de tu walking pad por tu móvil Android — sin anuncios, sin cuentas y 100 % local.
</p>

<p align="center">
  <a href="https://github.com/cristinaoriol25/Running-remote/releases/latest">
    <img src="https://img.shields.io/badge/Descargar_APK-v1.1.0-22C55E?style=for-the-badge&logo=android&logoColor=white" alt="Descargar APK v1.1.0" />
  </a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-38BDF8?style=for-the-badge&logo=android&logoColor=white" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack_Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin + Jetpack Compose" />
</p>

---

## 📱 Capturas de pantalla

<p align="center">
  <img src="docs/screenshot-1.jpg" width="240" alt="Captura 1 - Running Remote" />
  &nbsp;&nbsp;
  <img src="docs/screenshot-2.jpg" width="240" alt="Captura 2 - Running Remote" />
  &nbsp;&nbsp;
  <img src="docs/screenshot-3.jpg" width="240" alt="Captura 3 - Running Remote" />
</p>

---

## 📥 Descarga e Instalación (sin programar)

1. Ve a **[Releases (v1.1.0)](https://github.com/cristinaoriol25/Running-remote/releases/latest)** y descarga el archivo **[`Running-remote-v1.1.0.apk`](https://github.com/cristinaoriol25/Running-remote/releases/latest/download/Running-remote-v1.1.0.apk)** en tu móvil Android.
2. Ábrelo y pulsa **Instalar** *(si Android te pide permiso para instalar desde tu navegador/archivos, actívalo; si Play Protect avisa por ser una app fuera de Google Play, pulsa "Más detalles" → "Instalar de todas formas")*.
3. **Cierra la app oficial FitShow** si la tienes abierta (las cintas BLE solo admiten una conexión a la vez).
4. Enciende tu cinta, abre **Running Remote** y pulsa **Buscar Cinta BLE** arriba a la izquierda.
5. Una vez conectada la primera vez, la app guarda tu cinta automáticamente y **se reconectará sola** cada vez que la abras.

---

## ✨ Funciones principales

### 🎛️ Mando Manual
- Pantalla tipo LED con **velocidad (`km/h`)**, estado (**`EN MARCHA`**, **`EN PAUSA`**, **`LISTA`**), **tiempo** y **distancia**.
- Botones grandes **`+`** / **`−`** (`±0.5 km/h`), **`START / SEGUIR`**, **`PAUSA`** *(detiene la banda sin reiniciar el progreso)* y **`STOP`**.
- Accesos directos de velocidad: **`2`**, **`3`**, **`4`** y **`5` km/h**.

### ⏱️ Rutinas personalizadas por minutos
- Crea, edita y guarda tantas rutinas como quieras (ej. `Min 0 → 3.0 km/h`, `Min 8 → 5.0 km/h`, `Min 15 → 3.0 km/h`).
- **Parada automática opcional** al llegar al minuto final.
- **Cuenta atrás en directo** del próximo cambio de velocidad para que no te pille por sorpresa.
- **Pausar / Reanudar** sincronizado con la cinta, **Pasar a Manual** en cualquier instante sin frenar la cinta, o **STOP** total.

### 🔒 Control en pantalla bloqueada (tipo reproductor de música)
- Al iniciar la cinta o una rutina, aparece una **notificación multimedia persistente** visible incluso con el teléfono bloqueado (sin cortar tu música o podcasts).
- Controla **`−0.5 km/h`**, **Pausa / Reanudar**, **`+0.5 km/h`** y **`STOP`** sin desbloquear el móvil.
- Mantiene la conexión BLE y el temporizador de rutinas activos en segundo plano (`ForegroundService`). Al pulsar **STOP**, la notificación se cierra automáticamente.

---

## 🏃‍♀️ Cintas compatibles

Funciona con la mayoría de cintas económicas / walking pads que usen **FitShow** o el estándar Bluetooth **FTMS (`0x1826`)**, por ejemplo:
- **Toputure** *(probada directamente, incluida detección automática aunque la cinta no emita nombre BLE)*
- **Urevo**, **Sperax**, **WalkingPad / FitShow**, y otras cintas genéricas con módulo BLE `0xFFF0` / `0xFFE0` o `0x1826`.

> **¿Tu cinta usa un comando distinto?** Pulsa **Protocolo** arriba a la derecha para cambiar entre **FitShow (`FFF0`)**, **FTMS (`1826`)** o **Hex Personalizado**, y abre **Log** para inspeccionar en tiempo real los servicios y tramas hexadecimales BLE.

---

## 🛠️ Detalles técnicos del protocolo

| Protocolo | Servicio BLE | Escritura | Telemetría (Notify) | Comandos principales |
|---|---|---|---|---|
| **FitShow** | `0xFFF0` / `0xFFE0` | `0xFFF2` | `0xFFF1` | `02 <payload> <XOR> 03` (`53 01` Start/Resume, `53 02 <vel×10> 00` Velocidad, `53 0A` / `53 06` Pausa, `53 03` Stop, `51` Heartbeat) |
| **FTMS** | `0x1826` | `0x2AD9` | `0x2ACD` | `00` Request Control, `07` Start/Resume, `08 02` Pause, `08 01` Stop, `02 <uint16>` Set Speed |

## 💻 Compilar desde el código fuente

```bash
git clone https://github.com/cristinaoriol25/Running-remote.git
cd Running-remote
./gradlew :app:assembleRelease
```
El APK firmado se genera en `app/build/outputs/apk/release/app-release.apk`.

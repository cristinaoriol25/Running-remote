# Running Remote 🏃‍♂️📱

Mando a distancia Bluetooth Low Energy (BLE) minimalista para cintas de andar/correr compatibles con **FitShow** (como **Toputure**, **Urevo**, **Sperax**, etc.) y **FTMS**, escrito en **Kotlin + Jetpack Compose**.

Sustituye el mando físico RF/IR de la cinta conectándose directamente por Bluetooth desde cualquier móvil Android.

## ✨ Características

- **Interfaz tipo Mini Mando**: Pantalla LED con velocidad (`km/h`), tiempo y distancia en tiempo real.
- **Control directo**: Botones **`START`**, **`STOP`**, **`+`** / **`−`** (`±0.5 km/h`) y accesos directos de velocidad (**`2`**, **`3`**, **`4`**, **`5` km/h**).
- **Autodetección y Autoconexión**:
  - Detecta cintas **Toputure / FitShow** aunque no emitan nombre Bluetooth inspeccionando el servicio anunciado (`0xFFF0` / `0xFFE0` / `0x1826`).
  - Guarda automáticamente la dirección `MAC` de tu cinta la primera vez que te conectas y **se reconecta sola al abrir la app**.
- **Soporte multiprotocolo**:
  - **FitShow (`0xFFF0`)**: Tramas `[0x02, payload..., XOR_CHECKSUM, 0x03]` en `0xFFF2` (Write) y telemetría en `0xFFF1` (Notify).
  - **FTMS Estándar (`0x1826`)**: Fitness Machine Control Point (`0x2AD9`) y Treadmill Data (`0x2ACD`).
  - **Modo Hex Personalizado + Sniffer BLE integrado**: Monitor de paquetes en vivo para probar tramas hexadecimales personalizadas.

## 🚀 Compilación e Instalación

1. Abre el proyecto en **Android Studio**.
2. Conecta tu móvil Android por USB o genera el APK desde **Build > Generate App Bundles or APKs > Generate APKs**.
3. Enciende la cinta (asegúrate de tener la app oficial de FitShow cerrada) y pulsa **Buscar Cinta Toputure** la primera vez.

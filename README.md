# zoyi_android_gui

**English** | [Português](README.pt-BR.md)

Android app, written in Kotlin, for the ZOYI ZT-702S and ZT-703S scope meters running the
[OpenOSC](https://github.com/bve/OpenOSC) firmware. It follows the features of [zoyi_gui](https://github.com/fletto2/zoyi_gui), the desktop program.
**It does not work with the meter's original firmware.**

Independent project, not affiliated with ZOYI or OpenOSC.

> **Status:** in development. Communication and cursors pass automated tests against the
> [simulator](https://github.com/edilsoncorrea/zoyi_esp32_simulator). Over Bluetooth, it has been used with a real ZT-702S
> (also sold as the Aneng AOS02). The ZT-703S has only been tested in simulation.

<p align="center">
  <a href="docs/images/en-scope.png"><img src="docs/images/en-scope.png" width="19%" alt="Oscilloscope with time and level cursors"></a>
  <a href="docs/images/en-multimeter.png"><img src="docs/images/en-multimeter.png" width="19%" alt="Multimeter with a chart"></a>
  <a href="docs/images/en-generator.png"><img src="docs/images/en-generator.png" width="19%" alt="Generator controls"></a>
  <a href="docs/images/en-decoder.png"><img src="docs/images/en-decoder.png" width="19%" alt="Decoded UART message"></a>
  <a href="docs/images/en-settings.png"><img src="docs/images/en-settings.png" width="19%" alt="Settings of the multimeter"></a>
</p>

*The settings are from a real ZT-702S. The other four screens show signals from the simulator.*

## What it does

- **Connection:** Bluetooth LE with a PIN, Wi-Fi over WebSocket or TCP, automatic reconnection.
- **Oscilloscope:** live waveforms, Roll, zoom and pan on a stopped capture, whole-record overview, persistence,
  XY mode (703S), trigger, measurements and frequency counter.
- **Cursors** for time and level, draggable: magnifier, fine control by moving the finger away, steps with the − and + buttons, both
  together by the Δ tag, and optional snapping to the signal.
- **Multimeter** with a chart and CSV recording. **Generator** with the controls the meter has.
- **Decoder:** UART, RS-232, RS-485, I²C, SPI, CAN, LIN, DMX512, Modbus RTU, 1-Wire, MDIO, WS2812, infrared, CRSF, SBUS, DShot,
  MAVLink and PWM/servo. I²C, SPI and MDIO need the two channels of the 703S.
- **Settings** of the multimeter itself (screen, power, keys, USB): the app shows the ones the meter has.
- **Battery:** voltage, percentage, charging and time left, with the published OpenOSC firmware. It requires turning on
  Settings > Device > Power > Battery log in the multimeter, each time it is switched on. The value changes once a minute.
- **Console** for SCPI commands, and CSV export.
- **English and Portuguese**, following the phone's language. On Android 13 or newer you can choose it for this app alone, in the Android settings.

**Not yet:** USB cable, the meter's FFT and Bode, the meter's menus, calibration guide.

## Building

Open the folder in Android Studio or, with a JDK 17 or 21:

```
gradlew :app:assembleDebug
```

Tests, with or without a simulator on the network:

```
gradlew :app:testDebugUnitTest
```

Set `ZOYI_SIM=<address>:5025` first to include the ones that talk to the simulator (it must be on Wi-Fi).

## Layout

- `core`: protocol, acquisition, measurements and cursors, with nothing from Android.
- `link`: Bluetooth, WebSocket and TCP.
- `ui`: screens in Compose.
- `res/values` and `res/values-pt`: the texts in English and Portuguese. A test reports any missing translation.
- `cpp`: the decoders of `zoyi_gui` and OpenOSC, called through JNI.

[GNU GPL v3.0](LICENSE), the same as OpenOSC. Parts from other projects, each with its notice in its folder:

- `app/src/main/cpp/openosc`: decoders from [OpenOSC](https://github.com/bve/OpenOSC), GPL v3.0.
- `app/src/main/cpp/third_party`: decoders from [zoyi_gui](https://github.com/fletto2/zoyi_gui), MIT.

# zoyi_android_gui

[English](README.md) | **Português**

App Android, em Kotlin, para os multímetros/osciloscópios ZOYI ZT-702S e ZT-703S com o firmware
[OpenOSC](https://github.com/bve/OpenOSC). Segue as funções do [zoyi_gui](https://github.com/fletto2/zoyi_gui), do computador.
**Não funciona com o firmware original do aparelho.**

Projeto independente, sem vínculo com a ZOYI nem com o OpenOSC.

> **Estado:** em desenvolvimento. A comunicação e os cursores passam em testes automáticos contra o
> [simulador](https://github.com/edilsoncorrea/zoyi_esp32_simulator). Por Bluetooth, já foi usado com um ZT-702S de verdade
> (vendido também como Aneng AOS02). O ZT-703S só foi testado em simulação.

<p align="center">
  <a href="docs/images/pt-scope.png"><img src="docs/images/pt-scope.png" width="19%" alt="Osciloscópio com cursores de tempo e de nível"></a>
  <a href="docs/images/pt-multimeter.png"><img src="docs/images/pt-multimeter.png" width="19%" alt="Multímetro com gráfico"></a>
  <a href="docs/images/pt-generator.png"><img src="docs/images/pt-generator.png" width="19%" alt="Controles do gerador"></a>
  <a href="docs/images/pt-decoder.png"><img src="docs/images/pt-decoder.png" width="19%" alt="Mensagem UART decodificada"></a>
  <a href="docs/images/pt-settings.png"><img src="docs/images/pt-settings.png" width="19%" alt="Ajustes do multímetro"></a>
</p>

*Os ajustes são de um ZT-702S real. As outras quatro telas mostram sinais do simulador.*

## O que faz

- **Conexão:** Bluetooth LE com PIN, Wi-Fi por WebSocket ou TCP, reconexão automática.
- **Osciloscópio:** ondas ao vivo, Roll, zoom e deslocamento com a captura parada, visão do registro inteiro, persistência,
  modo XY (703S), trigger, medidas e contador de frequência.
- **Cursores** de tempo e de nível, arrastáveis: lupa, ajuste fino ao afastar o dedo, passos pelos botões − e +, os dois
  juntos pela etiqueta Δ e encaixe opcional no sinal.
- **Multímetro** com gráfico e gravação em CSV. **Gerador** com os controles que o aparelho tiver.
- **Decodificador:** UART, RS-232, RS-485, I²C, SPI, CAN, LIN, DMX512, Modbus RTU, 1-Wire, MDIO, WS2812, infravermelho, CRSF, SBUS, DShot,
  MAVLink e PWM/servo. I²C, SPI e MDIO precisam dos dois canais do 703S.
- **Ajustes** do próprio multímetro (tela, energia, teclas, USB): o app mostra os que o aparelho tem.
- **Bateria**: tensão, percentual, carga e tempo restante, com o firmware publicado do OpenOSC. Exige ligar no multímetro
  Settings > Device > Power > Battery log, a cada vez que ele é ligado. O valor muda uma vez por minuto.
- **Console** de comandos SCPI e exportação em CSV.
- **Português e inglês**, conforme o idioma do celular. No Android 13 ou mais novo dá para escolher só para o app, nos ajustes do Android.

**Ainda não:** cabo USB, FFT e Bode do aparelho, menus do aparelho, guia de calibração.

## Compilar

Abra a pasta no Android Studio ou, com um JDK 17 ou 21:

```
gradlew :app:assembleDebug
```

Testes, com ou sem um simulador na rede:

```
gradlew :app:testDebugUnitTest
```

Defina antes `ZOYI_SIM=<endereço>:5025` para incluir os que conversam com o simulador (ele precisa estar em Wi-Fi).

## Organização

- `core`: protocolo, aquisição, medidas e cursores, sem nada do Android.
- `link`: Bluetooth, WebSocket e TCP.
- `ui`: telas em Compose.
- `res/values` e `res/values-pt`: os textos em inglês e em português. Um teste acusa tradução que falte.
- `cpp`: os decodificadores do `zoyi_gui` e do OpenOSC, chamados por JNI.

[GNU GPL v3.0](LICENSE), a mesma do OpenOSC. Partes de outros projetos, com o aviso de cada um na pasta:

- `app/src/main/cpp/openosc`: decodificadores do [OpenOSC](https://github.com/bve/OpenOSC), GPL v3.0.
- `app/src/main/cpp/third_party`: decodificadores do [zoyi_gui](https://github.com/fletto2/zoyi_gui), MIT.

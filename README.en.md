<p align="center"><img src="docs/fold.svg" width="420" alt="FoldGlue"></p>

<h1 align="center">FoldGlue</h1>
<p align="center">[Русский](README.md) · **English**</p>

Two Android phones working as one foldable: no custom ROM, no root. Phone A hosts a shared virtual display; phone B shows the right half and sends touches back.

<p align="center"><img src="docs/holo.jpg" width="200" alt="holo"> <img src="docs/monet.jpg" width="200" alt="monet"> <img src="docs/phone-a.jpg" width="200" alt="phone-a"> <img src="docs/phone-b.jpg" width="200" alt="phone-b"> </p>

## Requirements
- Android 12 or newer on both (tested with A on 15, B on 12)
- [Shizuku](https://shizuku.rikka.app/) on phone A
- a shared Wi-Fi network or hotspot
- ideally a launcher with secondary display support: [fold-launcher](https://github.com/gtavivivivivi-sudo/fold-launcher)

## Getting started
1. Download the APK from the [Actions](../../actions) artifacts and install it on both phones.
2. On A start Shizuku, then tap «Телефон A» (phone A) → «Запустить» (start).
3. On B tap «Телефон B» → «Искать телефон A» (find), enter the code shown on A → «Подключиться» (connect).
4. Place A on the left and B on the right.

The app interface is currently in Russian.

## Limitations
- Experimental: not every recent feature has been tested.
- There is some latency: it is video over Wi-Fi.
- **Traffic is not encrypted.** Use only on your own network.
- Apps that block screen capture may show a black screen.

## License
Apache 2.0, [LICENSE](LICENSE), [NOTICE](NOTICE). © 2026 DarkerStudios

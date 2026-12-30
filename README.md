<p align="center"><img src="docs/fold.svg" width="420" alt="FoldGlue"></p>

<h1 align="center">FoldGlue</h1>
<p align="center">**Русский** · [English](README.en.md)</p>

Два Android-телефона как одна раскладушка: без кастомной прошивки и без рута. Телефон A держит общий виртуальный экран, B показывает правую половину и передаёт касания.

<p align="center"><img src="docs/holo.jpg" width="200" alt="holo"> <img src="docs/monet.jpg" width="200" alt="monet"> <img src="docs/phone-a.jpg" width="200" alt="phone-a"> <img src="docs/phone-b.jpg" width="200" alt="phone-b"> </p>

## Что нужно
- Android 12 или новее на обоих (проверяли A на 15, B на 12)
- [Shizuku](https://shizuku.rikka.app/) на телефоне A
- общая Wi-Fi сеть или точка доступа
- желательно лаунчер с поддержкой второго экрана: [fold-launcher](https://github.com/gtavivivivivi-sudo/fold-launcher)

## Запуск
1. Скачай APK из артефактов [Actions](../../actions) и поставь на оба телефона.
2. На A запусти Shizuku, затем «Телефон A» → «Запустить».
3. На B «Телефон B» → «Искать телефон A», введи код с A → «Подключиться».
4. Положи A слева, B справа.

## Ограничения
- Проект экспериментальный, свежие функции обкатаны не все.
- Есть задержка: это видео по Wi-Fi.
- **Трафик не шифруется.** Только в своей сети.
- Приложения с защитой от захвата могут показывать чёрный экран.

## Лицензия
Apache 2.0, [LICENSE](LICENSE), [NOTICE](NOTICE). © 2026 DarkerStudios

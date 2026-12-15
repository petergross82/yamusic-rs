<div align="center">

<img src="docs/logo.png" width="112" height="112" alt="">

# Яндекс Музыка RS · ЦАП

Форк [основного проекта](https://github.com/SpolzerMod/yamusic-rs) с прямым выводом PCM на ЦАП USB Audio Class 2.

**Русский** · [English](README.en.md)

[![Релиз](https://img.shields.io/github/v/release/petergross82/yamusic-rs?label=%D1%80%D0%B5%D0%BB%D0%B8%D0%B7&color=ffd60a&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/releases/latest)
[![Скачиваний](https://img.shields.io/github/downloads/petergross82/yamusic-rs/total?label=%D1%81%D0%BA%D0%B0%D1%87%D0%B8%D0%B2%D0%B0%D0%BD%D0%B8%D0%B9&color=2b2b30&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/releases)
[![Звёзды](https://img.shields.io/github/stars/petergross82/yamusic-rs?label=%D0%B7%D0%B2%D1%91%D0%B7%D0%B4&color=2b2b30&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/stargazers)

<a href="#linux"><img height="40" alt="Linux: deb, rpm, AppImage" src="https://img.shields.io/badge/Linux-deb%20%C2%B7%20rpm%20%C2%B7%20AppImage-ffd60a?style=for-the-badge&logo=linux&logoColor=white&labelColor=1c1c1f"></a>&nbsp;
<a href="https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-arm64-v8a.apk"><img height="40" alt="Скачать для Android" src="https://img.shields.io/badge/Android-%D1%81%D0%BA%D0%B0%D1%87%D0%B0%D1%82%D1%8C%20.apk-ffd60a?style=for-the-badge&logo=android&logoColor=white&labelColor=1c1c1f"></a>

<br><br>

<img src="docs/compare.gif" width="100%" alt="Шторка: слева официальное приложение, справа Яндекс Музыка RS. Страницы альбома и исполнителя в светлой и тёмной теме">

<sub>Слева официальное приложение, справа RS. Аккаунт, страница и момент одни и те же.</sub>

</div>

<br>

> Этот репозиторий существует ради прямого вывода на ЦАП UAC2. Эквалайзер, кроссфейд и системный микшер на этом пути не используются. Внешний вид, каталог, тексты песен, «Моя волна» и остальные вопросы приложения сюда присылать не нужно: для них есть [основной проект](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).
>
> Если ЦАП звучит не так, щёлкает, не открывается или выбирает не тот режим, откройте [issue здесь](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml) и приложите файл `yamusic-dac.txt`. Отчёт обезличен: в нём нет аккаунта, названий треков, путей и серийного номера, файл не больше 256 КБ. На Android он сохраняется из «Настройки → Журнал ЦАП» в «Загрузки». На Linux он уже лежит в `~/.config/yamusic-rs/dac.txt`.

Официальная Яндекс Музыка для компьютера — это сайт внутри Electron: семь процессов и около 850 МБ
памяти. RS повторяет её до пикселя, с теми же шрифтами, цветами и страницами, но написана на Rust
и рисует окно сама. Один файл, один процесс, 64 МБ. Этот форк публикует сборки для Linux и Android.
Windows здесь нет: прямой вывод туда не переносился, exe остаётся в [основном проекте](https://github.com/SpolzerMod/yamusic-rs/releases/latest).

Проект неофициальный и с Яндексом не связан. Нужен ваш аккаунт Яндекса, а для полных треков — Плюс,
как и в официальном приложении. Интерфейс на русском, английском, узбекском или казахском, тоже как
в официальном приложении.

## Что умеет

Всё, к чему вы привыкли в официальном приложении: «Моя волна», коллекция, поиск, подкасты и книги,
текст песни, эквалайзер, мини-плеер. Плюс то, чего там нет:

- классическое оформление, как в старом приложении из Microsoft Store, со своим «Радио»;
- скачивание треков в обычные файлы с обложкой и тегами, по папкам «Исполнитель/Альбом»;
- режим «Лёгкий» без анимаций;
- статус «Слушает …» в Discord.

<img src="docs/lyrics.gif" width="100%" alt="Полноэкранный плеер RS: обложка слева, справа текст песни прокручивается вместе с треком">

## Сколько весит

| Windows | Официальное | RS |
| :--- | ---: | ---: |
| Память | 852 МБ | **64 МБ** |
| Процессы | 7 | **1** |
| Размер на диске | 356 МБ | **26 МБ** |
| Процессор | 2,9% | **0,4%** |

| Android | Официальное | RS |
| :--- | ---: | ---: |
| Размер APK | 59 МБ | **12,5 МБ** |
| Память | ~235 МБ | **~100 МБ** |
| Процессор в фоне | 15–26% | **2%** |

<details>
<summary><b>Как мерили</b></summary>

<br>

<img src="docs/live.gif" width="100%" alt="Графики памяти и процессора за 50 секунд. Официальное приложение держится около 800–850 МБ, RS — около 60 МБ. Процессор в среднем 2,9% против 0,4%">

Оба приложения по очереди проходят один сценарий, клики идут по таймеру: запуск, на 10-й секунде
«Для вас и Тренды» с прокруткой, на 24-й включается трек, на 32-й полноэкранный плеер с текстом.
Каждые полсекунды снимаются Private Bytes и процессорное время всех процессов приложения, память
в таблице — в конце сценария. Размер — папка установленного оригинала против одного `yamusic-rs.exe`.

Windows 11, Core i3-13100, 2560×1440 с масштабом 125%, окно 1280×800. Android — эмулятор
с Android 15, музыка играет в фоне. На вашем железе цифры будут другими, но разница того же порядка.

</details>

## Установка

### Windows

Сборок Windows в этом форке нет. Прямой вывод на ЦАП туда не делался. Приложение без этой функции — [exe основного проекта](https://github.com/SpolzerMod/yamusic-rs/releases/latest/download/yamusic-rs.exe).

### Linux

| Система | Файл | Установка |
| :--- | :--- | :--- |
| Debian, Ubuntu, Mint | `yamusic-rs_<версия>-1_amd64.deb` | `sudo apt install ./yamusic-rs_*.deb` |
| Fedora, openSUSE | `yamusic-rs-<версия>-1.x86_64.rpm` | `sudo dnf install ./yamusic-rs-*.rpm` |
| Arch | [`PKGBUILD`](packaging/aur/PKGBUILD) | `makepkg -si` |
| Любая другая | [`yamusic-rs-x86_64.AppImage`](https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-x86_64.AppImage) | `chmod +x` и запустить |

Для ARM (Raspberry Pi 4/5, Asahi Linux) — те же файлы с `arm64` или `aarch64` в имени. В меню
приложение называется «Яндекс Музыка RS», вход так же по коду.

Пакет называется так же, как в основном проекте, и встаёт вместо него. Встроенное обновление после этого смотрит релизы этого форка, а не SpolzerMod.

#### Прямой вывод на ЦАП

Плеер USB не открывает. Он пишет PCM в ALSA-устройство `ampdac`, а устройство держит демон из пакета [ampdac](https://github.com/petergross82/libampdac). Нужна версия **0.3.25 или новее**: прошивка Thesycon (USB vendor ID `152a`) не открывает 32-битный alternate, который играет младший байт как звук, а FiiO KA17 получает уровень ручки до первого звука.

На Debian и Ubuntu amd64:

```bash
sudo apt install ./ampdac_0.3.25-1_amd64.deb
sudo usermod -aG audio "$USER"
```

На Fedora, RHEL 9 и openSUSE, x86_64:

```bash
sudo dnf install ./ampdac-0.3.25-1.x86_64.rpm
sudo usermod -aG audio "$USER"
```

На openSUSE та же установка через `sudo zypper install ./ampdac-0.3.25-1.x86_64.rpm`.

После `usermod` нужен новый вход, иначе группа `audio` не применится. Затем в настройках включите «Прямой вывод на ЦАП». Пока демона нет, музыка идёт обычным выходом, переключатель при этом не сбрасывается.

Готовый пакет транспорта есть для Debian/Ubuntu amd64 и для Fedora, RHEL 9 и openSUSE (x86_64). Отдельно — пакеты Volumio и moOde. Для Arch и обычного ARM64 пакета `ampdac` в релизе нет: без демона прямой вывод не заработает. UAC1, например Texas Instruments PCM2706, транспорт не берёт, такие ЦАП остаются на обычном выходе. Закрытие приложения отпускает ЦАП, сворачивание — нет.

<details>
<summary><b>AppImage не запускается, обновление, удаление</b></summary>

<br>

Если AppImage пишет `Cannot mount AppImage`, поставьте `fuse3` или запускайте так:
`APPIMAGE_EXTRACT_AND_RUN=1 ./yamusic-rs-x86_64.AppImage`.

О новой версии приложение сообщит само, пакет ставится поверх старого той же командой.
Удаляется через `apt remove` или `dnf remove`. Настройки лежат в `~/.config/yamusic-rs`,
кэш в `~/.cache/yamusic-rs`, токен — в связке ключей под именем «Яндекс Музыка RS».

</details>

### Android

Скачайте [`yamusic-rs-arm64-v8a.apk`](https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-arm64-v8a.apk)
на телефон, разрешите установку из браузера или файлового менеджера и войдите по коду на
[ya.ru/device](https://ya.ru/device). Музыка играет в фоне и управляется из шторки. Новую версию
приложение предложит в профиле.

Подпись этого APK не совпадает с основным проектом, поэтому поверх официальной сборки он не встанет. Сначала удалите ту сборку: локальные настройки приложения пропадут, скачанные треки в папке «Музыка» останутся, войти по коду нужно снова. Следующие версии этого форка ставятся поверх друг друга.

Транспорт ЦАП уже внутри APK, отдельный пакет не нужен. Включите «Настройки → Прямой вывод на ЦАП» и разрешите доступ к USB. ЦАП UAC1 не используется, звук тогда идёт обычным выходом. Смахните приложение из списка недавно открытых, чтобы отпустить ЦАП. Кнопка «Домой» его не отпускает. Журнал для отчёта: «Настройки → Журнал ЦАП», файл `yamusic-dac.txt` в «Загрузках».

## Где работает

| Система | |
| :--- | :--- |
| **Windows** | В этом форке не публикуется. Exe без прямого вывода — в основном проекте. |
| **Linux** x86_64 и ARM64 | glibc 2.35+: Ubuntu 22.04+, Debian 12+, Mint 21+, Fedora, openSUSE, Arch. Wayland и X11. Прямой вывод ещё требует демон `ampdac`. |
| **Android** 8+ | 64-битный ARM. |
| Аврора ОС | Неофициальная сборка от [danilvoe](https://github.com/danilvoe/yamusic-rs/releases), мы её не проверяем. |
| macOS | Не планируется. |

Шрифты и иконки RS берёт из установленного официального приложения, а если его нет — один раз
скачивает с music.yandex.ru.

## Вопросы

#### Это безопасно? Куда уходит мой токен?

Пароль приложение не видит: вход идёт по коду через ya.ru/device. Токен хранится зашифрованным
(DPAPI на Windows, связка ключей на Linux) и уходит только на `yandex.ru` и `yandex.net`. Ещё
приложение ходит на GitHub за обновлениями и в Discord на этом же компьютере, если включён статус.
Телеметрии нет. Подробности и как отозвать токен — в [SECURITY.md](SECURITY.md#как-устроена-защита).

#### Как проверить, что exe собран из этих исходников?

Релизы собирает GitHub Actions из кода тега, руками ничего не загружается. Хеши файлов напечатаны
в логе сборки (шаг «SHA-256») и совпадают с хешами в релизе. Сборка воспроизводимая: exe, бинарник
и `.deb` из одного кода получаются побайтно одинаковыми, так что можно сделать форк с именем
`yamusic-rs`, собрать тот же тег и сравнить. Хеш скачанного файла:

```powershell
Get-FileHash .\yamusic-rs.exe -Algorithm SHA256
```

#### Почему так мало памяти?

Оригинал — это сайт в Chromium с отдельными процессами под окно, страницу, видеокарту и звук.
RS — обычная программа: интерфейс на [Slint](https://slint.dev), рисует его [Skia](https://skia.org)
на процессоре. Видеокарта сделала бы прокрутку чуть дешевле, но один драйвер забирает 100–150 МБ.

#### Как включить классическое оформление?

«Настройки → Интерфейс → Классический». Вход, коллекция и настройки у обоих оформлений общие.

#### Можно запускать сразу в трее?

Да, `yamusic-rs.exe --tray`. Второй запуск не открывает вторую копию, а показывает уже открытое окно.

#### Что-то сломалось

Общий лог лежит в `%APPDATA%\yamusic-rs\log.txt`, на Linux в `~/.config/yamusic-rs/log.txt`. Журнал ЦАП — отдельный файл `dac.txt` в той же папке, на Android его сохраняет «Журнал ЦАП». API Яндекса неофициальный и иногда меняется. Ошибка прямого вывода — [issue этого форка](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml) с приложенным `yamusic-dac.txt`. Внешний вид, каталог и поведение как в официальном приложении — [issue основного проекта](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).

## Как помочь

Ошибка ЦАП — [issue этого форка](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml) и файл `yamusic-dac.txt`. Расхождение интерфейса с оригиналом — [issue основного проекта](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).
Если дело в безопасности токена или обновлений, пишите не в issue, а через
[Report a vulnerability](https://github.com/SpolzerMod/yamusic-rs/security/advisories/new).

Хотите прислать код — всё про сборку и pull request в [CONTRIBUTING.md](CONTRIBUTING.md), задачи
попроще помечены [good first issue](https://github.com/SpolzerMod/yamusic-rs/labels/good%20first%20issue).

RS бесплатный и без рекламы. Если пригодился, можно поддержать через
[CloudTips](https://pay.cloudtips.ru/p/befb620d) или просто поставить звезду.

<a href="https://star-history.com/#SpolzerMod/yamusic-rs&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=SpolzerMod/yamusic-rs&type=Date&theme=dark">
    <img alt="График звёзд проекта по датам" src="https://api.star-history.com/svg?repos=SpolzerMod/yamusic-rs&type=Date" width="100%">
  </picture>
</a>

## Разработка

```bash
git clone https://github.com/petergross82/yamusic-rs
cd yamusic-rs
cargo run-fast
```

Нужен Rust 1.95+, на Windows ещё Build Tools с C++, на Linux компилятор C и заголовки библиотек.
Подробно — в [CONTRIBUTING.md](CONTRIBUTING.md).

- `crates/core` — ядро без интерфейса: API Яндекса, плеер, звук, кэш и настройки;
- `src/` и `ui/` — окно для Windows и Linux;
- `android/` — оболочка для Android.

Интерфейс не рисовали на глаз: цвета и размеры сняты из CSS оригинала скриптами в `tools/`, новые
экраны сверяются с ним попиксельно. Как устроен код — в [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

### Участники

<a href="https://github.com/SpolzerMod/yamusic-rs/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=SpolzerMod/yamusic-rs" alt="Участники проекта">
</a>

## Лицензия

Код под [GNU GPL 3.0](LICENSE): его можно использовать, менять и раздавать, но изменённая версия
должна выходить под той же лицензией и с исходниками. Copyright © 2026 Spolzer.

Шестерёнка в логотипе — логотип Rust от Rust Foundation, лицензия
[CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/). Шрифты, иконки и словари Яндекса в репозиторий
не входят: RS берёт их с вашего компьютера или с music.yandex.ru.

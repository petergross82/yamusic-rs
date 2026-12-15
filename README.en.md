<div align="center">

<img src="docs/logo.png" width="112" height="112" alt="">

# Yandex Music RS · DAC

A fork of the [main project](https://github.com/SpolzerMod/yamusic-rs) with direct PCM output to a USB Audio Class 2 DAC.

[Русский](README.md) · **English**

[![Release](https://img.shields.io/github/v/release/petergross82/yamusic-rs?color=ffd60a&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/petergross82/yamusic-rs/total?color=2b2b30&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/releases)
[![Stars](https://img.shields.io/github/stars/petergross82/yamusic-rs?color=2b2b30&labelColor=1c1c1f)](https://github.com/petergross82/yamusic-rs/stargazers)

<a href="#linux"><img height="40" alt="Linux: deb, rpm, AppImage" src="https://img.shields.io/badge/Linux-deb%20%C2%B7%20rpm%20%C2%B7%20AppImage-ffd60a?style=for-the-badge&logo=linux&logoColor=white&labelColor=1c1c1f"></a>&nbsp;
<a href="https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-arm64-v8a.apk"><img height="40" alt="Download for Android" src="https://img.shields.io/badge/Android-download%20.apk-ffd60a?style=for-the-badge&logo=android&logoColor=white&labelColor=1c1c1f"></a>

<br><br>

<img src="docs/compare.gif" width="100%" alt="Slider: the official app on the left, Yandex Music RS on the right. Album and artist pages in light and dark themes">

<sub>Official app on the left, RS on the right. Same account, same page, same moment.</sub>

</div>

<br>

> This repository exists for direct output to a UAC2 DAC. The equalizer, crossfade and the system mixer are not on that path. Appearance, the catalogue, lyrics, My Wave and the rest of the app do not belong here: report those to the [main project](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).
>
> If the DAC sounds wrong, clicks, will not open or picks the wrong mode, open an [issue here](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml) and attach `yamusic-dac.txt`. The report is anonymized: no account, track titles, paths or serial number, and the file stays under 256 KB. On Android, Settings → DAC log saves it to Downloads. On Linux it is already at `~/.config/yamusic-rs/dac.txt`.

The official Yandex Music desktop app is a website inside Electron: seven processes and about 850 MB
of RAM. RS copies it down to the pixel, with the same fonts, colours and pages, but it is written
in Rust and draws its own window. One file, one process, 64 MB. This fork publishes Linux and Android builds.
There is no Windows build here: direct output was not ported, and the exe stays in the [main project](https://github.com/SpolzerMod/yamusic-rs/releases/latest).

This is an unofficial project, not affiliated with Yandex. You need your Yandex account, and Yandex
Plus for full-length tracks, just like in the official app. The interface is in Russian, English,
Uzbek or Kazakh, like the official app.

## What it does

Everything you are used to in the official app: My Wave, your collection, search, podcasts and
audiobooks, lyrics, the equalizer, the mini player. And a few things it doesn't have:

- a classic look, like the old Microsoft Store app, with its own Radio;
- downloads to regular files with cover art and tags, sorted into "Artist/Album" folders;
- a "Lite" mode without animations;
- "Listening to …" status in Discord.

<img src="docs/lyrics.gif" width="100%" alt="RS full-screen player: cover on the left, lyrics scrolling along with the track on the right">

## Numbers

| Windows | Official | RS |
| :--- | ---: | ---: |
| RAM | 852 MB | **64 MB** |
| Processes | 7 | **1** |
| Size on disk | 356 MB | **26 MB** |
| CPU | 2.9% | **0.4%** |

| Android | Official | RS |
| :--- | ---: | ---: |
| APK size | 59 MB | **12.5 MB** |
| RAM | ~235 MB | **~100 MB** |
| CPU in background | 15–26% | **2%** |

<details>
<summary><b>How it was measured</b></summary>

<br>

<img src="docs/live.gif" width="100%" alt="RAM and CPU over 50 seconds. The official app stays around 800–850 MB, RS around 60 MB. CPU averages 2.9% vs 0.4%">

Both apps run the same scripted scenario one after another: launch, For You and Trends with
scrolling at 10 s, a track at 24 s, the full-screen player with lyrics at 32 s. Private Bytes and
CPU time of all the app's processes are sampled every half second; RAM in the table is at the end.
Size is the installed official app folder against one `yamusic-rs.exe`.

Windows 11, Core i3-13100, 2560×1440 at 125%, window 1280×800. Android is an Android 15 emulator
playing in the background. Your numbers will differ, the gap stays about the same.

</details>

## Install

### Windows

This fork does not publish Windows builds. Direct DAC output was not ported there. The app without that feature is the [main project's exe](https://github.com/SpolzerMod/yamusic-rs/releases/latest/download/yamusic-rs.exe).

### Linux

| System | File | Install |
| :--- | :--- | :--- |
| Debian, Ubuntu, Mint | `yamusic-rs_<version>-1_amd64.deb` | `sudo apt install ./yamusic-rs_*.deb` |
| Fedora, openSUSE | `yamusic-rs-<version>-1.x86_64.rpm` | `sudo dnf install ./yamusic-rs-*.rpm` |
| Arch | [`PKGBUILD`](packaging/aur/PKGBUILD) | `makepkg -si` |
| Anything else | [`yamusic-rs-x86_64.AppImage`](https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-x86_64.AppImage) | `chmod +x` and run |

For ARM (Raspberry Pi 4/5, Asahi Linux) use the same files with `arm64` or `aarch64` in the name.
The app shows up in the menu as "Яндекс Музыка RS", sign-in is the same code.

The package name matches the main project and replaces it. After that, the in-app updater follows this fork, not SpolzerMod.

#### Direct DAC output

The player does not open USB itself. It writes PCM to the ALSA device `ampdac`. That device is owned by the daemon from the [ampdac](https://github.com/petergross82/libampdac) package. You need **0.3.25 or newer**: on Thesycon firmware (USB vendor ID `152a`) the transport does not open the 32-bit alternate, which plays the low byte as audio, and FiiO KA17 gets its knob level before the first samples.

On Debian and Ubuntu amd64:

```bash
sudo apt install ./ampdac_0.3.25-1_amd64.deb
sudo usermod -aG audio "$USER"
```

On Fedora, RHEL 9 and openSUSE, x86_64:

```bash
sudo dnf install ./ampdac-0.3.25-1.x86_64.rpm
sudo usermod -aG audio "$USER"
```

On openSUSE the same install is `sudo zypper install ./ampdac-0.3.25-1.x86_64.rpm`.

Log in again after `usermod`, or the `audio` group does not apply. Then turn on "Direct DAC output" in the settings. Until the daemon is installed, music keeps using the normal output and the switch stays on.

A ready transport package exists for Debian/Ubuntu amd64 and for Fedora, RHEL 9 and openSUSE (x86_64), plus separate Volumio and moOde packages. There is no `ampdac` package yet for Arch or a generic ARM64 system: without the daemon, direct output does nothing. UAC1 devices, such as the Texas Instruments PCM2706, are left on the normal output. Quitting the app releases the DAC. Minimizing it does not.

<details>
<summary><b>AppImage won't start, updating, uninstalling</b></summary>

<br>

If the AppImage says `Cannot mount AppImage`, install `fuse3` or run it like this:
`APPIMAGE_EXTRACT_AND_RUN=1 ./yamusic-rs-x86_64.AppImage`.

The app tells you about new versions, a package installs over the old one with the same command.
Remove it with `apt remove` or `dnf remove`. Settings are in `~/.config/yamusic-rs`, cache in
`~/.cache/yamusic-rs`, the token in the keyring as "Яндекс Музыка RS".

</details>

### Android

Download [`yamusic-rs-arm64-v8a.apk`](https://github.com/petergross82/yamusic-rs/releases/latest/download/yamusic-rs-arm64-v8a.apk)
on your phone, allow installs from your browser or file manager and sign in with the code at
[ya.ru/device](https://ya.ru/device). Music keeps playing in the background and is controlled from
the notification. New versions show up in the profile.

This APK is signed with the fork's key, so it will not install over the main project's build. Uninstall that build first: the app's local settings go away, downloaded tracks in Music stay, and you sign in again. Later builds of this fork install over each other.

The DAC transport is inside the APK. No separate package. Turn on Settings → Direct DAC output and allow USB access. A UAC1 DAC is not used; playback stays on the normal output. Swipe the app away from the recent-apps list to release the DAC. Home does not release it. The report file is Settings → DAC log, saved to Downloads as `yamusic-dac.txt`.

## Platforms

| System | |
| :--- | :--- |
| **Windows** | Not published by this fork. The exe without direct output is in the main project. |
| **Linux** x86_64 and ARM64 | glibc 2.35+: Ubuntu 22.04+, Debian 12+, Mint 21+, Fedora, openSUSE, Arch. Wayland and X11. Direct output also needs the `ampdac` daemon. |
| **Android** 8+ | 64-bit ARM. |
| Aurora OS | Unofficial build by [danilvoe](https://github.com/danilvoe/yamusic-rs/releases), not tested by us. |
| macOS | Not planned. |

RS takes fonts and icons from the installed official app, or downloads them once from
music.yandex.ru.

## FAQ

#### Is it safe? Where does my token go?

The app never sees your password: you sign in with a code at ya.ru/device. The token is stored
encrypted (DPAPI on Windows, the keyring on Linux) and only goes to `yandex.ru` and `yandex.net`.
Besides that the app talks to GitHub for updates and to Discord on the same computer if the status
is on. No telemetry. Details and how to revoke the token are in [SECURITY.md](SECURITY.md).

#### How do I check the exe was built from this source?

Releases are built by GitHub Actions from the tag, nothing is uploaded by hand. File hashes are
printed in the build log ("SHA-256" step) and match the release. The build is reproducible: the exe,
the Linux binary and the `.deb` come out byte-for-byte identical from the same code, so you can fork
it as `yamusic-rs`, build the same tag and compare. Hash of a downloaded file:

```powershell
Get-FileHash .\yamusic-rs.exe -Algorithm SHA256
```

#### Why so little memory?

The original is a website in Chromium with separate processes for the window, the page, the GPU and
audio. RS is a regular program: the UI is written in [Slint](https://slint.dev) and drawn by
[Skia](https://skia.org) on the CPU. A GPU would make scrolling a bit cheaper, but the driver alone
takes 100–150 MB.

#### How do I switch to the classic look?

Settings → Interface → Classic. Sign-in, collection and settings are shared between the two looks.

#### Can it start in the tray?

Yes, `yamusic-rs.exe --tray`. A second launch doesn't open a second copy, it shows the open window.

#### Something broke

The general log is in `%APPDATA%\yamusic-rs\log.txt`, and on Linux in `~/.config/yamusic-rs/log.txt`. The DAC journal is a separate `dac.txt` in the same folder. On Android, DAC log saves it. The Yandex API is unofficial and changes sometimes. A direct-output bug belongs in an [issue on this fork](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml) with `yamusic-dac.txt` attached. Appearance, the catalogue and “not like the official app” belong in the [main project's issues](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).

## Contributing

A DAC bug belongs in an [issue on this fork](https://github.com/petergross82/yamusic-rs/issues/new?template=0-dac.yml), with `yamusic-dac.txt` attached. A UI mismatch belongs in the [main project](https://github.com/SpolzerMod/yamusic-rs/issues/new/choose).
If it's about token or update security, don't use issues, use
[Report a vulnerability](https://github.com/SpolzerMod/yamusic-rs/security/advisories/new).

Want to send code? Building and pull requests are covered in [CONTRIBUTING.md](CONTRIBUTING.md),
easier tasks are labelled [good first issue](https://github.com/SpolzerMod/yamusic-rs/labels/good%20first%20issue).

RS is free and has no ads. If it's useful to you, you can chip in via
[CloudTips](https://pay.cloudtips.ru/p/befb620d) or just star the repo.

<a href="https://star-history.com/#SpolzerMod/yamusic-rs&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=SpolzerMod/yamusic-rs&type=Date&theme=dark">
    <img alt="Star history" src="https://api.star-history.com/svg?repos=SpolzerMod/yamusic-rs&type=Date" width="100%">
  </picture>
</a>

## Development

```bash
git clone https://github.com/petergross82/yamusic-rs
cd yamusic-rs
cargo run-fast
```

You need Rust 1.95+, Build Tools with C++ on Windows, a C compiler and library headers on Linux.
Details are in [CONTRIBUTING.md](CONTRIBUTING.md).

- `crates/core` — the core without UI: Yandex API, player, audio, cache and settings;
- `src/` and `ui/` — the window for Windows and Linux;
- `android/` — the Android shell.

The UI isn't drawn by eye: colours and sizes are taken from the original's CSS by scripts in
`tools/`, new screens are compared with it pixel by pixel. Code layout is in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

### Contributors

<a href="https://github.com/SpolzerMod/yamusic-rs/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=SpolzerMod/yamusic-rs" alt="Project contributors">
</a>

## License

The code is licensed under [GNU GPL 3.0](LICENSE): you can use, change and share it, but a modified
version you distribute must use the same license and come with source. Copyright © 2026 Spolzer.

The gear in the logo is the Rust logo by the Rust Foundation, licensed under
[CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/). Yandex fonts, icons and dictionaries are
not part of the repository: RS reads them from your computer or from music.yandex.ru.

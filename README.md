# RPS

**PS5 Remote Play for Meta Quest 3, made for VR.** Your PS5 on a screen as big as you want, floating in your room, with the DualSense in your hands.

[한국어](README.ko.md)

![A PS5 game on a big screen in the immersive room, captured on a Quest 3](docs/vr.jpg)

![Home screen](docs/home.jpg)

![Control bar in VR](docs/control-bar.png)

## Features

- **Low latency.** The video goes from the Quest's hardware decoder straight into an OpenXR compositor layer: no game engine, no extra copy. 1080p at 60 fps, shown at 120 Hz.
- **Any screen size.** Grab the screen to move it, push it away, resize it with both hands or the thumbstick, switch between flat and curved.
- **Passthrough or immersive.** Keep your room in view, or switch it off for a dark room with a softly lit grid floor.
- **DualSense.** Pair it with the Quest over Bluetooth: buttons, sticks, touchpad click, and vibration (the PS5's haptics turned into rumble).
- **Controllers or hands.** The screen and the control bar work with Touch controllers and with hand tracking (pinch).
- **Wakes your PS5** from rest mode and connects in a few seconds.
- **visionOS-inspired UI** with Liquid Glass panels, in English and Korean.

## Requirements

- Meta Quest 3 or 3S
- A PS5 with Remote Play enabled, on the same home network as the Quest. A wired PS5 and 5 GHz or 6 GHz Wi-Fi for the Quest work best.
- A PlayStation account, used once to link the PS5
- A DualSense paired with the Quest (Quest Settings › Bluetooth)

## Install

1. Turn on [developer mode](https://developers.meta.com/horizon/documentation/native/android/mobile-device-setup/) for your Quest.
2. Download the APK from [Releases](../../releases) and install it with [SideQuest](https://sidequestvr.com) or `adb install`.
3. Open RPS from Library › Unknown Sources.

## First run

1. Sign in with your PlayStation account. You sign in on Sony's own page; RPS keeps only your account ID ([privacy](PRIVACY.md)).
2. RPS finds your PS5 on the network, or you add it by IP address.
3. On the PS5, open Settings › System › Remote Play › Link Device and type the 8-digit code into RPS.
4. Press Play.

<img src="docs/welcome.jpg" width="49%"> <img src="docs/find-result.jpg" width="49%">

## Controls in VR

| Do this | To |
|---|---|
| Point at the screen, stick left or right | Resize |
| Point at the screen, stick up or down | Move it closer or further |
| Hold grip (or pinch) on the screen and move | Move the screen |
| Hold grip (or pinch), push or pull | Change the distance |
| Both grips (or both hands) apart or together | Resize |
| Trigger (or pinch) on the control bar | Press |
| A | Flat or curved |
| B | Immersive on or off |
| X | Room brightness |
| Y | Bring the screen to where you look |
| Hold the Meta button | Recenter |

<img src="docs/settings-screen.jpg" width="49%"> <img src="docs/settings-about.jpg" width="49%">

## How it works

- [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng)'s libchiaki speaks the PS5 Remote Play protocol. Its library part is included in [`chiaki-ng/`](chiaki-ng) with two small fixes.
- MediaCodec decodes the stream into the Android surface of an OpenXR swapchain (`XR_KHR_android_surface_swapchain`), and the compositor shows it as a quad or cylinder layer. No GL copy, no engine.
- The control bar is Jetpack Compose drawn into its own compositor layer. Controller rays and pinches arrive as pointer events.
- The PS5 sends vibration as haptics audio for the DualSense's voice coils, which Android can't play on a Bluetooth DualSense, so RPS turns its loudness into rumble.
- The 2D panel (setup, home, settings) is a regular Compose app.

`quest/` is the app: the Kotlin UI plus the native JNI and OpenXR code in [`quest/app/src/main/cpp`](quest/app/src/main/cpp) (start with `xr.c`). `chiaki-ng/` is the engine.

## Build

```sh
git clone --recursive https://github.com/kyu1204/rps
cd rps/quest
./gradlew assembleRelease
```

Needs the Android SDK (compile SDK 37), NDK 28.2 and CMake 3.22.1. Builds are signed with your debug key, or with your own key when `~/.gradle/gradle.properties` sets `rps.signing.storeFile` and `rps.signing.password` (key alias `rps`).

## FAQ

**4K or HDR?** PS5 Remote Play streams at most 1080p, without HDR.

**Away from home?** Not yet. RPS connects over your local network.

**PS4?** Not supported.

**Microphone or voice chat?** Not yet.

## Credits and license

RPS is free software under the [GNU AGPL v3](LICENSE) with the OpenSSL exception, like chiaki-ng that it is built on.

- [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng) (AGPL-3.0): the streaming engine
- [OpenXR SDK](https://github.com/KhronosGroup/OpenXR-SDK-Source) loader (Apache-2.0)
- [Oboe](https://github.com/google/oboe) (Apache-2.0): audio
- [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) by Kyant0 (Apache-2.0): the glass panels
- [Pretendard](https://github.com/orioncactus/pretendard) font (OFL-1.1, [license](LICENSES/OFL-1.1.txt))
- PS5 photo: "[PlayStation 5 and DualSense with transparent background](https://commons.wikimedia.org/wiki/File:PlayStation_5_and_DualSense_with_transparent_background.png)" by Osh33m, retouched by Soberian, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), cropped and resized

PlayStation, PS5 and DualSense are trademarks of Sony Interactive Entertainment. Meta Quest is a trademark of Meta Platforms. This project is not affiliated with Sony or Meta.

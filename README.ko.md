# RPS

**Meta Quest 3용 PS5 리모트 플레이, VR에 맞게 새로 만들었습니다.** 원하는 만큼 큰 화면을 방 안에 띄워 두고, 손에는 DualSense를 들고 PS5를 합니다.

[English](README.md)

![몰입 모드에서 큰 화면으로 띄운 PS5 게임, Quest 3에서 캡처](docs/vr-ko.jpg)

![홈 화면](docs/home.jpg)

## 기능

- **낮은 지연.** Quest의 하드웨어 디코더가 푼 영상을 OpenXR 컴포지터 레이어로 바로 보냅니다. 게임 엔진도, 중간 복사도 없습니다. 1080p 60fps, 화면은 120Hz로 그립니다.
- **크기 제한 없는 화면.** 화면을 잡아서 옮기고, 멀리 밀고, 양손이나 스틱으로 키우고, 평면과 곡면을 바꿉니다.
- **패스스루 또는 몰입.** 내 방을 보면서 하거나, 주변을 끄고 은은한 격자 바닥만 있는 어두운 공간에서 합니다.
- **DualSense.** Quest에 블루투스로 연결하면 버튼, 스틱, 터치패드 클릭, 진동(PS5 햅틱을 진동으로 변환)까지 됩니다.
- **컨트롤러나 손.** 화면과 컨트롤 바를 Touch 컨트롤러로도, 핸드 트래킹(집기)으로도 다룹니다.
- **PS5 깨우기.** 대기 모드인 PS5를 깨우고 몇 초 안에 연결합니다.
- **visionOS 느낌의 UI.** Liquid Glass 패널, 영어와 한국어 지원.

## 준비물

- Meta Quest 3 또는 3S
- 리모트 플레이를 켠 PS5. Quest와 같은 집 네트워크에 있어야 합니다. PS5는 유선, Quest는 5GHz나 6GHz Wi-Fi가 가장 좋습니다.
- PlayStation 계정 (PS5를 처음 연결할 때 한 번만 씁니다)
- Quest에 연결한 DualSense (Quest 설정 › 블루투스)

## 설치

1. Quest의 [개발자 모드](https://developers.meta.com/horizon/documentation/native/android/mobile-device-setup/)를 켭니다.
2. [Releases](../../releases)에서 APK를 받아 [SideQuest](https://sidequestvr.com)나 `adb install`로 설치합니다.
3. 라이브러리 › 출처를 알 수 없음에서 RPS를 엽니다.

## 처음 실행

1. PlayStation 계정으로 로그인합니다. 로그인은 Sony 페이지에서 하고, RPS는 계정 ID만 저장합니다([개인정보 안내](PRIVACY.md)).
2. RPS가 네트워크에서 PS5를 찾습니다. 못 찾으면 IP 주소로 추가합니다.
3. PS5에서 설정 › 시스템 › 리모트 플레이 › 기기 페어링하기를 열고, 나온 8자리 코드를 RPS에 입력합니다.
4. 플레이를 누릅니다.

## VR 안에서 조작

| 이렇게 하면 | 이렇게 됩니다 |
|---|---|
| 화면을 가리키고 스틱 좌우 | 크기 |
| 화면을 가리키고 스틱 위아래 | 거리 |
| 화면에서 그립(또는 집기)한 채 움직이기 | 화면 옮기기 |
| 그립(또는 집기)한 채 밀기 · 당기기 | 거리 |
| 양손 그립(또는 양손 집기) 벌리기 · 모으기 | 크기 |
| 컨트롤 바에서 트리거(또는 집기) | 누르기 |
| A | 평면 · 곡면 |
| B | 몰입 켜기 · 끄기 |
| X | 방 밝기 |
| Y | 보는 방향으로 화면 부르기 |
| Meta 버튼 길게 | 정면 다시 맞추기 |

## 동작 방식

- [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng)의 libchiaki가 PS5 리모트 플레이 프로토콜을 처리합니다. 그중 라이브러리 부분만 작은 수정 두 개와 함께 [`chiaki-ng/`](chiaki-ng)에 들어 있습니다.
- MediaCodec이 영상을 OpenXR 스왑체인의 Android 서피스(`XR_KHR_android_surface_swapchain`)에 바로 풀고, 컴포지터가 이를 평면이나 원통 레이어로 보여 줍니다. GL 복사도, 엔진도 없습니다.
- 컨트롤 바는 Jetpack Compose로 그려서 별도 컴포지터 레이어에 올립니다. 컨트롤러 레이와 손 집기는 포인터 이벤트로 들어갑니다.
- PS5는 진동을 DualSense 보이스 코일용 햅틱 오디오로 보냅니다. Android는 블루투스 DualSense로 이를 재생할 수 없어서, RPS가 소리 크기를 진동 세기로 바꿉니다.
- 2D 패널(처음 설정, 홈, 설정 화면)은 일반 Compose 앱입니다.

`quest/`가 앱입니다. Kotlin UI와 네이티브 JNI·OpenXR 코드가 [`quest/app/src/main/cpp`](quest/app/src/main/cpp)에 있습니다(`xr.c`부터 보면 됩니다). `chiaki-ng/`는 엔진입니다.

## 빌드

```sh
git clone --recursive https://github.com/kyu1204/rps
cd rps/quest
./gradlew assembleRelease
```

Android SDK(compile SDK 37), NDK 28.2, CMake 3.22.1이 필요합니다. 빌드는 디버그 키로 서명하고, `~/.gradle/gradle.properties`에 `rps.signing.storeFile`과 `rps.signing.password`(키 별칭 `rps`)가 있으면 그 키로 서명합니다.

## 자주 묻는 질문

**4K나 HDR은?** PS5 리모트 플레이는 최대 1080p이고 HDR은 지원하지 않습니다.

**집 밖에서는?** 아직 안 됩니다. 같은 네트워크 안에서만 연결합니다.

**PS4는?** 지원하지 않습니다.

**마이크나 음성 채팅은?** 아직 안 됩니다.

## 만든 재료와 라이선스

RPS는 기반이 된 chiaki-ng와 같이 [GNU AGPL v3](LICENSE)(OpenSSL 예외 포함)를 따르는 자유 소프트웨어입니다.

- [chiaki-ng](https://github.com/chiaki-ng/chiaki-ng) (AGPL-3.0): 스트리밍 엔진
- [OpenXR SDK](https://github.com/KhronosGroup/OpenXR-SDK-Source) 로더 (Apache-2.0)
- [Oboe](https://github.com/google/oboe) (Apache-2.0): 오디오
- Kyant0의 [AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0): 유리 패널
- [Pretendard](https://github.com/orioncactus/pretendard) 글꼴 (OFL-1.1, [라이선스](LICENSES/OFL-1.1.txt))
- PS5 사진: Osh33m 촬영, Soberian 보정 "[PlayStation 5 and DualSense with transparent background](https://commons.wikimedia.org/wiki/File:PlayStation_5_and_DualSense_with_transparent_background.png)", [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), 잘라내고 크기 조절함

PlayStation, PS5, DualSense는 Sony Interactive Entertainment의 상표이고, Meta Quest는 Meta Platforms의 상표입니다. 이 프로젝트는 Sony, Meta와 관련이 없습니다.

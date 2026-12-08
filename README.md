# Word Grab（取词）

**English** | [中文](README_zh.md)

> **个人定制版**（v3.2.x by [ordossange](https://github.com/ordossange)），基于
> [AhmetCanArslan/TextGrab](https://github.com/AhmetCanArslan/TextGrab) 修改，
> 新增大爆炸取词等中文本地化功能。APK 请从
> [本仓库 Releases](https://github.com/ordossange/QuCi/releases) 下载。

Select, copy and translate the text of anything on your Android screen, like
iOS Live Text or Circle to Search. Recognition runs on your device and needs
no Google Play services.

| Capture any screen | Select like native text | Translate in place |
|---|---|---|
| ![Captured screen shown as an inset preview](screenshots/capture.png) | ![Two lines selected with handles and a copy toolbar](screenshots/select.png) | ![The same screen translated from German to English](screenshots/translate.png) |

## Install

Download the latest APK from
[Releases](https://github.com/ordossange/QuCi/releases).

- **Supported:** Android 8.0 (Oreo) and newer — including Android 12/13/14/15
  and above; the app targets the latest Android version.
- On **Android 11+**, screen capture uses the system screenshot API: no extra
  prompts, no notification.
- On **Android 10 and older**, the first capture asks for the system's
  screen-cast permission and shows a notification while it is on.

## Setup

Only screen capture needs setup; the home screen lists what is still missing,
and a first-launch dialog walks you through it.

1. **Turn on screen capture:** enable *Word Grab screen capture* under
   accessibility settings. The service only takes screenshots — it does not
   read window content or observe your input.
2. **Add the tile:** drag **OCR screenshot** into your quick settings.
3. **Set as assistant app** (optional): pick Word Grab as the digital assistant
   app to capture with a long-press on home. Turn off Circle to Search first.

## Use

- **Screen:** tap the **OCR screenshot** tile or long-press home.
- **Image:** share an image to **Word Grab**, or tap **Choose image**.
- **Camera:** tap **Camera** on the home screen, or long-press the app icon
  and pick **Camera**. Pinch to zoom, tap to focus. Photos are not kept.

Then tap a word, or long-press and drag, to copy, share or search the
selection. The translate button replaces every line in place; tap again for
the original, long-press to pick the target language.

QR codes in the image are outlined next to the text: tap one to read, copy,
share or open what it holds.

## Big Bang capture (floating orb)

Tap **Big Bang** on the home screen to show a floating orb; drop it over any
text and the screen explodes into tappable word chips:

- **Tap** chips to select, **drag** to keep selecting across rows, and press
  elsewhere after lifting to start a new selection there.
- **Fast vertical swipes** trigger "bang it again" — pull in the neighbouring
  paragraph.
- The **refresh button** in the top bar re-runs full OCR (ML Kit plus Paddle
  script refinement for Japanese, Korean, Cyrillic and more) on the current
  screenshot.
- Bottom buttons: copy, search, translate, share.

The orb supports size, opacity, snap-to-edge and one-hand options (fixed
docking side, locked height, release-angle trigger) — all under the gear icon
on the home screen → capture settings.

**OCR whitelist** apps (QQ, WeChat, Taobao and other common apps are
preloaded) always go straight to full-screen OCR instead of the accessibility
node tree — ideal for image-only or accessibility-hostile apps. Edit the list
freely in settings.

**Shizuku capture (optional):** install and start
[Shizuku](https://shizuku.rikka.app/), then enable it under capture settings →
capture source to take screenshots via shell instead of the accessibility
service. Note that Shizuku only replaces the screenshot itself; reading text
from the node tree still needs the accessibility service, and Big Bang falls
back to pure OCR when the service is off.

## Translation engines

Chosen under **Translation engine** on the home screen. Cloud engines need
your own API key.

| Engine | Notes |
|---|---|
| On-device (ML Kit) | The default. Free, private, offline; about 30 MB per language pack. |
| DeepL | Natural wording, strong on European languages. |
| Google Cloud Translation | The widest language coverage. |
| LLM (OpenAI-compatible) | Any `/chat/completions` endpoint: OpenAI, Gemini, DeepSeek, OpenRouter, Groq, Mistral, Together, Ollama, LM Studio. |
| Claude (Anthropic) | Good with interface wording and short labels. |

## Privacy

- Text recognition always runs on the device.
- The on-device engine uses the internet only to download language packs.
- A cloud engine receives the text of the screen you translate, and only when
  you tap translate.
- A circled region goes only to the search app you pick (Google Lens, Bing,
  a shopping app or any other app that searches by image), and circled text to
  your search app only when you tap *Search text*.
- Captures and photos are never saved unless you save a region. The only
  runtime permission is the camera, requested when you first open it.

## Languages

**Recognition:** Latin-script languages, Chinese, Japanese, Korean, Arabic and
Cyrillic. Devanagari is not recognized yet.

Arabic and Cyrillic are read with Tesseract, since ML Kit cannot read them. It
runs in the background on every image; ML Kit's text can be used meanwhile.

**Translation:** about 60 languages on device; cloud engines cover whatever
the service supports.

## adb

```sh
# Capture the screen
adb shell am broadcast --receiver-foreground -a com.wordgrab.action.CAPTURE -p com.wordgrab
# Open the camera
adb shell am start -n com.wordgrab/.CameraActivity
```

## Credits and license

A fork of [notune/TextGrab](https://github.com/notune/TextGrab) that adds
instant screen capture, the assistant gesture, the camera, in-place
translation, CJK recognition, the Big Bang floating orb (word chips, "bang it
again", re-scan), Shizuku capture, an OCR whitelist, one-hand orb options and
a redesigned interface. Its own package name, `com.wordgrab`, lets it install
next to the original.

The Big Bang interaction concept comes from Smartisan OS (Smartisan Tech) and
its open-source
[BigBang](https://github.com/SmartisanTech/packages_apps_BigBang) project;
the chip interaction references the community reforge
[Nova Text](https://github.com/CashewTeam/BigBang_NovaText). See the in-app
About → Credits section for the full list.

The source code is under the [MIT License](LICENSE). The bundled ML Kit SDKs
and models are proprietary Google software, used under the
[ML Kit Terms of Service](https://developers.google.com/ml-kit/terms).
Arabic recognition uses [Tesseract](https://github.com/tesseract-ocr/tesseract)
through [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android)
and the `ara` model from
[tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast), all under the
Apache License 2.0.

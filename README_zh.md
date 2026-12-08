# 取词（Word Grab）

[English](README.md) | **中文**

> **个人定制版**（v3.2.x by [ordossange](https://github.com/ordossange)），基于
> [AhmetCanArslan/TextGrab](https://github.com/AhmetCanArslan/TextGrab) 修改，
> 新增大爆炸取词等中文本地化功能。APK 请从
> [本仓库 Releases](https://github.com/ordossange/QuCi/releases) 下载。

选中、复制、翻译安卓屏幕上的任何文字，类似 iOS 的实况文本或 Circle to
Search。识别完全在设备本地运行，无需 Google Play 服务。

| 截取屏幕 | 像原生文字一样选择 | 原地翻译 |
|---|---|---|
| ![Captured screen shown as an inset preview](screenshots/capture.png) | ![Two lines selected with handles and a copy toolbar](screenshots/select.png) | ![The same screen translated from German to English](screenshots/translate.png) |

## 安装

从 [Releases](https://github.com/ordossange/QuCi/releases) 下载最新
APK。

- **支持范围：** Android 8.0（Oreo）及以上——包括 Android 12/13/14/15 以及
  更新的版本均已适配，应用面向最新 Android 系统开发。
- **Android 11 及以上：** 截屏走系统截屏接口，无需额外授权，也不会出现常
  驻通知。
- **Android 10 及更早：** 首次截屏会请求系统投屏授权，并在使用期间显示通
  知。

## 初始设置

只有截屏需要设置；主页会列出还缺什么，首次打开应用时也会弹窗引导。

1. **开启截屏：** 在系统无障碍设置中启用「取词屏幕捕获」服务。该服务只负责
   截屏，不读取窗口内容，也不监听输入。
2. **添加磁贴：** 把「OCR 截屏识别」拖进快捷设置面板。
3. **设为助手应用（可选）：** 在默认应用设置里把「取词」选为数字助手应用，
   长按主页即可截屏。使用前请先关闭 Circle to Search。

## 使用方法

- **屏幕：** 点击「OCR 截屏识别」磁贴，或长按主页。
- **图片：** 把图片分享给「取词」，或在应用里点「选择图片」。
- **相机：** 点主页的「相机」，或长按应用图标选「相机」。双指缩放、点按对
  焦，照片不会被保存。

然后点击词语或长按拖动即可选择，支持复制、分享、搜索。翻译按钮会原地替
换每一行文字；再点一次恢复原文，长按翻译按钮可选目标语言。

图片中的二维码会在文字旁框出：点按即可读取、复制、分享或打开其中内容。

## 大爆炸取词（悬浮球）

主页点「大爆炸」启动悬浮球，拖到有文字的位置松手即可把屏幕文字「炸开」成
一个个词块：

- **点选** 词块复制，**拖动** 连续跨行选择，松手后在别处按下即在新位置重新
  选择
- **快速上下滑动** 触发「炸了又炸」，拉取相邻段落
- 词块页右上角的**刷新按钮**可对当前截图重新识别（完整管线：ML Kit 加
  Paddle 小语种脚本补充，覆盖日文、韩文、西里尔文等）
- 底部按钮支持复制、搜索、翻译、分享

悬浮球支持大小、透明度、贴边、单手优化（停靠侧锁定、锁定高度、拖动松手角
度触发）等设置，全部在主页右上角齿轮 → 取词设置里调整。

**OCR 白名单**应用（QQ、微信、淘宝等常用应用已预置）会直接全屏 OCR 识别，
不依赖控件树，适合图片类或屏蔽无障碍的应用。白名单可在设置里自由增删。

**Shizuku 截屏（可选）：** 安装并启动
[Shizuku](https://shizuku.rikka.app/) 后，在取词设置 → 截屏来源里开启，可
用 shell 权限截屏，不再依赖无障碍服务的截屏通道。注意 Shizuku 只替代截屏
动作，读取控件树文字仍需无障碍服务；服务失效时大爆炸会自动退化为纯 OCR。

## 翻译引擎

在主页「翻译引擎」里选择。云端引擎需要自备 API Key。

| 引擎 | 说明 |
|---|---|
| 设备端（ML Kit） | 默认。免费、私密、离线；每个语言包约 30 MB。 |
| DeepL | 用词自然，欧洲语言表现出色。 |
| Google 云端翻译 | 语言覆盖最广。 |
| LLM（OpenAI 兼容） | 任意 `/chat/completions` 接口：OpenAI、Gemini、DeepSeek、OpenRouter、Groq、Mistral、Together、Ollama、LM Studio。 |
| Claude（Anthropic） | 对界面文案和短标签处理较好。 |

## 隐私

- 文字识别始终在设备本地运行。
- 设备端引擎仅在下载语言包时联网。
- 云端引擎只在你点翻译时，把当前翻译的屏幕文字发给你选择的引擎。
- 圈选搜图只会把你圈的区域发给所选的搜图应用（Google Lens、Bing、购物应用
  等支持以图搜图的应用），且只在你点「搜索文本」时发送。
- 截屏和照片不会被保存，除非你主动保存某个区域。唯一的运行时权限是相机，
  在你首次打开相机时请求。

## 支持语言

**识别：** 拉丁字母语言、中文、日文、韩文、阿拉伯文、西里尔文。天城文暂不
支持。

阿拉伯文和西里尔文使用 Tesseract 识别（ML Kit 不支持），在后台随图片自动
运行，期间 ML Kit 的识别结果可先直接使用。

**翻译：** 设备端约 60 种语言；云端引擎覆盖服务方支持的全部语言。

## adb

```sh
# 截取屏幕
adb shell am broadcast --receiver-foreground -a com.wordgrab.action.CAPTURE -p com.wordgrab
# 打开相机
adb shell am start -n com.wordgrab/.CameraActivity
```

## 致谢与许可

本项目基于 [notune/TextGrab](https://github.com/notune/TextGrab) fork 而来，
在其基础上新增了即时截屏、助手手势、相机、原地翻译、中日韩识别、大爆炸悬
浮球取词（词块交互、「炸了又炸」、重新识别）、Shizuku 截屏、OCR 白名单、
单手优化与重新设计的界面。独立的包名 `com.wordgrab` 允许它与原版并存安装。

「大爆炸」交互概念来自锤子科技 Smartisan OS 及其开源
[BigBang](https://github.com/SmartisanTech/packages_apps_BigBang) 项目；词
块交互参考了社区重构版
[Nova Text](https://github.com/CashewTeam/BigBang_NovaText)。完整致谢见应
用内「关于 → 致谢名单」。

源代码采用 [MIT 许可证](LICENSE)。内置的 ML Kit SDK 与模型为 Google 专有
软件，按
[ML Kit 服务条款](https://developers.google.com/ml-kit/terms)使用。阿拉伯
文识别通过
[Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) 使用
[Tesseract](https://github.com/tesseract-ocr/tesseract) 及
[tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast) 的 `ara`
模型，均为 Apache License 2.0。

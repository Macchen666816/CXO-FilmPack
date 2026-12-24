<div align="center">

# CXO FilmPack

### 从 RAW 开始，把照片留在胶片里。

153 种胶片与风格　·　99 种颗粒　·　人像与景深

[![Android](https://img.shields.io/github/v/release/Macchen666816/CXO-FilmPack?label=Android&color=729678)](https://github.com/Macchen666816/CXO-FilmPack/releases/latest)
[![iOS / iPadOS](https://img.shields.io/github/v/release/alfred8huang/CXO-FilmPack-IOS?label=iOS%20%2F%20iPadOS&color=b89965)](https://github.com/alfred8huang/CXO-FilmPack-IOS/releases/latest)
[![License](https://img.shields.io/badge/许可-禁止商用-a57762)](LICENSE)
[![NO CLAUDE](https://img.shields.io/badge/NO-CLAUDE-343434)](LICENSE)

**[Android · APK](https://github.com/Macchen666816/CXO-FilmPack/releases/latest)**　·　**[iPhone & iPad · IPA](https://github.com/alfred8huang/CXO-FilmPack-IOS/releases/latest)**　·　[作品主页](https://chenji.art/works/cxo-filmpack)　·　[English](README.en.md)

</div>

从相机 RAW 开始，先调曝光和白平衡，再挑胶片、加颗粒。拍完想让背景再柔一点，可以点选主体，拖动虚拟光圈。整组照片调成同一风格后，还能逐张微调再批量导出。

## 1.2.0 的编辑器

<a href="docs/images/1.2.0/film.jpg"><img src="docs/images/1.2.0/film.jpg" width="31%" alt="胶片选择"></a>
<a href="docs/images/1.2.0/depth.jpg"><img src="docs/images/1.2.0/depth.jpg" width="31%" alt="虚拟光圈"></a>
<a href="docs/images/1.2.0/portrait.jpg"><img src="docs/images/1.2.0/portrait.jpg" width="31%" alt="人像精修"></a>

同一张 Panasonic RAW 在胶片、虚化和人像面板中的实际界面。截图来自 Pixel 7 模拟器，虚化和人像开关尚未开启。

## 拍完再选焦点

| 关闭虚化 | 对焦人物 | 对焦车身 |
| :---: | :---: | :---: |
| [![关闭虚化](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg) | [![对焦人物](docs/images/1.2.0/depth-person.jpg)](docs/images/1.2.0/depth-person.jpg) | [![对焦车身](docs/images/1.2.0/depth-car.jpg)](docs/images/1.2.0/depth-car.jpg) |

同一张 Panasonic RAW，同一款 Kodak Portra 400。后两张都用 Summilux 50 模拟镜头、虚拟光圈 f/2.8，只改变对焦点。点开大图，比较人物轮廓和左下角的后轮。

## 同一张 RAW，三种胶片

| 基础显影 | Kodak Portra 400 | Fujifilm Velvia 50 | Kodak Tri-X 400 |
| :---: | :---: | :---: | :---: |
| [![P1176257.RW2 · original](docs/images/1.2.0/P1176257.RW2-original.jpg)](docs/images/1.2.0/P1176257.RW2-original.jpg) | [![P1176257.RW2 · KodakPortra400](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg) | [![P1176257.RW2 · FujiVelvia50](docs/images/1.2.0/P1176257.RW2-FujiVelvia50.jpg)](docs/images/1.2.0/P1176257.RW2-FujiVelvia50.jpg) | [![P1176257.RW2 · KodakTriX400](docs/images/1.2.0/P1176257.RW2-KodakTriX400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakTriX400.jpg) |
| [![DSC07319.ARW · original](docs/images/1.2.0/DSC07319.ARW-original.jpg)](docs/images/1.2.0/DSC07319.ARW-original.jpg) | [![DSC07319.ARW · KodakPortra400](docs/images/1.2.0/DSC07319.ARW-KodakPortra400.jpg)](docs/images/1.2.0/DSC07319.ARW-KodakPortra400.jpg) | [![DSC07319.ARW · FujiVelvia50](docs/images/1.2.0/DSC07319.ARW-FujiVelvia50.jpg)](docs/images/1.2.0/DSC07319.ARW-FujiVelvia50.jpg) | [![DSC07319.ARW · KodakTriX400](docs/images/1.2.0/DSC07319.ARW-KodakTriX400.jpg)](docs/images/1.2.0/DSC07319.ARW-KodakTriX400.jpg) |
| [![DSC_3271.NEF · original](docs/images/1.2.0/DSC_3271.NEF-original.jpg)](docs/images/1.2.0/DSC_3271.NEF-original.jpg) | [![DSC_3271.NEF · KodakPortra400](docs/images/1.2.0/DSC_3271.NEF-KodakPortra400.jpg)](docs/images/1.2.0/DSC_3271.NEF-KodakPortra400.jpg) | [![DSC_3271.NEF · FujiVelvia50](docs/images/1.2.0/DSC_3271.NEF-FujiVelvia50.jpg)](docs/images/1.2.0/DSC_3271.NEF-FujiVelvia50.jpg) | [![DSC_3271.NEF · KodakTriX400](docs/images/1.2.0/DSC_3271.NEF-KodakTriX400.jpg)](docs/images/1.2.0/DSC_3271.NEF-KodakTriX400.jpg) |

从上到下是 Panasonic RW2、Sony ARW 和 Nikon NEF。试着对比车身的蓝色、夜景里的灯光和逆光下的草叶。点图可放大。

这组预览由 Android 1.2.0 正式包直接渲染。第一列为未套胶片的 RAW 显影结果，其余三列胶片强度均为 100，未加颗粒或额外调色。[样片与渲染记录](docs/images/1.2.0/provenance.json)

## 从导入到导出

- **显影与调色**　曝光、白平衡和曲线在胶片之前生效。胶片强度可调至 0–200，归零后仍保留独立调色和颗粒。按住画面可对比原图。
- **景深与人像**　点选对焦、调整虚拟光圈，分别微调皮肤、五官和身形。裁切与透视分栏，虚化设置会随配方保存。
- **预览**　支持的设备会用 GPU 加速交互调色，松手后更新精细预览。编辑器「…」中可调整、关闭或清除预览缓存，默认上限 1 GiB。
- **批量处理**　从相册或文件中多选，复制整套配方或只同步部分调整。每张照片保留独立设置。请保留原图和读取权限，图库只记录位置、缩略图和配方。
- **输出**　支持相机 Bayer RAW 降噪、2× 超分、水印与接触印样。可导出 JPEG 或无压缩 RGB8 TIFF，均为 SDR sRGB。大图降噪和放大较耗时。

## 安装与兼容性

**Android 8.0 及以上**　在 [Releases](https://github.com/Macchen666816/CXO-FilmPack/releases/latest) 下载 APK 即可。1.2.0 约 778 MiB，颗粒和九个模型均已内置，正式签名版可直接覆盖升级。iPhone 和 iPad 版由 [@alfred8huang](https://github.com/alfred8huang/CXO-FilmPack-IOS#readme) 独立维护，IPA 签名安装请看对应项目。

| 输入 | 支持范围 |
| --- | --- |
| JPEG、PNG、HEIC | HEIC 需 Android 9+ 和系统解码支持，转为 8 位 sRGB JPEG 处理 |
| 相机 RAW | 同时取决于 LibRaw 解码、文件模式、机身标定和胶片适配。实拍验证包括 Panasonic S1RII、S9、Sony A7 IV、Nikon Z6 II |
| Apple ProRAW | 使用 DNG 内嵌配置进行线性显影。已验证 iPhone 15 Pro Max 三通道 Linear DNG，暂不支持 JPEG XL、HueSat/Look 表和三光源配置 |
| Project Indigo | 提供线性 DNG 色彩模式，文件兼容性与普通相机 RAW 分开判断 |

**隐私与模型**　照片处理和推理均在本机完成，无需账号。只有主动下载外部模型时才需要应用联网。SegFormer 精细人脸分割仅供研究或评估，在「AI 模型管理」中默认关闭，其他人像调整仍可使用。[隐私说明](release/PRIVACY.md) · [模型与许可](THIRD_PARTY_NOTICES/Models.txt)

## 开发与反馈

[1.2.0 更新说明](docs/releases/1.2.0.md) · [历史版本](docs/releases) · [问题反馈](https://github.com/Macchen666816/CXO-FilmPack/issues) · [RAW 性能实验](docs/output-color-acceleration.md)

从 Release 下载 `native-grain8-v1.cxograinpack` 放入根目录的 `releases/`。日常调试可运行 `./gradlew :app:assembleDebug`。构建与正式版功能一致的安装包，请按[构建指南](release/README.md)准备九份 ONNX、ONNX Runtime 和自己的签名，再运行 `./gradlew :app:assembleStable`。部分核心对照测试需要仓库外的研究数据。

## 协议与致谢

本项目原创代码和材料采用[非商业使用协议](LICENSE)，**禁止未经授权的商业使用**。这是源码可查看的非商业许可，不属于 OSI 开放源代码许可。第三方依赖和资源仍遵循各自协议，详见 [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES)。

**NO CLAUDE**　参考 [MITNC-1.0 第 2 条](https://github.com/the-shop/mitnc/blob/main/LICENSE)，本许可不向 Anthropic 及代表其行事的主体授权，包括抓取、训练与评估。独立用户仍可为自己的非商业项目选择工具。完整范围见 [CXO 许可](LICENSE)。

CXO FilmPack 是基于 DxO FilmPack 8 逆向研究的独立 Android 项目，与 DxO 无隶属关系。胶片名称、商标和第三方资源归各自权利人所有。

使用了 LibRaw、Adobe DNG SDK、libjpeg-turbo、Little CMS 及 Backdrop 等项目。This software is based in part on the work of the Independent JPEG Group.

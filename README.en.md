<div align="center">

# CXO FilmPack

### Start with RAW. Finish with film.

153 film looks · 99 grain presets · Portraits & depth of field

[![Android](https://img.shields.io/github/v/release/Macchen666816/CXO-FilmPack?label=Android&color=729678)](https://github.com/Macchen666816/CXO-FilmPack/releases/latest)
[![iOS / iPadOS](https://img.shields.io/github/v/release/alfred8huang/CXO-FilmPack-IOS?label=iOS%20%2F%20iPadOS&color=b89965)](https://github.com/alfred8huang/CXO-FilmPack-IOS/releases/latest)
[![License](https://img.shields.io/badge/License-Non--commercial-a57762)](LICENSE)
[![NO CLAUDE](https://img.shields.io/badge/NO-CLAUDE-343434)](LICENSE)

**[Android · APK](https://github.com/Macchen666816/CXO-FilmPack/releases/latest)**　·　**[iPhone & iPad · IPA](https://github.com/alfred8huang/CXO-FilmPack-IOS/releases/latest)**　·　[Website](https://chenji.art/works/cxo-filmpack)　·　[简体中文](README.md)

</div>

Develop a camera RAW file, adjust exposure and white balance, then choose a film and grain. Tap your subject to set focus and adjust the virtual aperture. Copy a look across a shoot, fine-tune individual photos and export the selection together.

## Inside the 1.2.0 editor

<a href="docs/images/1.2.0/film.jpg"><img src="docs/images/1.2.0/film.jpg" width="31%" alt="Film selection"></a>
<a href="docs/images/1.2.0/depth.jpg"><img src="docs/images/1.2.0/depth.jpg" width="31%" alt="Virtual aperture"></a>
<a href="docs/images/1.2.0/portrait.jpg"><img src="docs/images/1.2.0/portrait.jpg" width="31%" alt="Portrait retouching"></a>

Film, depth and portrait controls on the same Panasonic RAW file. Captured on a Pixel 7 emulator with depth and portrait effects switched off.

## Choose focus after the shot

| Depth off | Focus on the person | Focus on the car |
| :---: | :---: | :---: |
| [![Depth off](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg) | [![Focus on the person](docs/images/1.2.0/depth-person.jpg)](docs/images/1.2.0/depth-person.jpg) | [![Focus on the car](docs/images/1.2.0/depth-car.jpg)](docs/images/1.2.0/depth-car.jpg) |

The same Panasonic RAW and Kodak Portra 400 look in all three previews. The last two use the simulated Summilux 50 at f/2.8. Only the focus point changes. Open the images to compare the figure with the rear wheel at lower left.

## One frame, three films

| Base rendering | Kodak Portra 400 | Fujifilm Velvia 50 | Kodak Tri-X 400 |
| :---: | :---: | :---: | :---: |
| [![P1176257.RW2 · original](docs/images/1.2.0/P1176257.RW2-original.jpg)](docs/images/1.2.0/P1176257.RW2-original.jpg) | [![P1176257.RW2 · KodakPortra400](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakPortra400.jpg) | [![P1176257.RW2 · FujiVelvia50](docs/images/1.2.0/P1176257.RW2-FujiVelvia50.jpg)](docs/images/1.2.0/P1176257.RW2-FujiVelvia50.jpg) | [![P1176257.RW2 · KodakTriX400](docs/images/1.2.0/P1176257.RW2-KodakTriX400.jpg)](docs/images/1.2.0/P1176257.RW2-KodakTriX400.jpg) |
| [![DSC07319.ARW · original](docs/images/1.2.0/DSC07319.ARW-original.jpg)](docs/images/1.2.0/DSC07319.ARW-original.jpg) | [![DSC07319.ARW · KodakPortra400](docs/images/1.2.0/DSC07319.ARW-KodakPortra400.jpg)](docs/images/1.2.0/DSC07319.ARW-KodakPortra400.jpg) | [![DSC07319.ARW · FujiVelvia50](docs/images/1.2.0/DSC07319.ARW-FujiVelvia50.jpg)](docs/images/1.2.0/DSC07319.ARW-FujiVelvia50.jpg) | [![DSC07319.ARW · KodakTriX400](docs/images/1.2.0/DSC07319.ARW-KodakTriX400.jpg)](docs/images/1.2.0/DSC07319.ARW-KodakTriX400.jpg) |
| [![DSC_3271.NEF · original](docs/images/1.2.0/DSC_3271.NEF-original.jpg)](docs/images/1.2.0/DSC_3271.NEF-original.jpg) | [![DSC_3271.NEF · KodakPortra400](docs/images/1.2.0/DSC_3271.NEF-KodakPortra400.jpg)](docs/images/1.2.0/DSC_3271.NEF-KodakPortra400.jpg) | [![DSC_3271.NEF · FujiVelvia50](docs/images/1.2.0/DSC_3271.NEF-FujiVelvia50.jpg)](docs/images/1.2.0/DSC_3271.NEF-FujiVelvia50.jpg) | [![DSC_3271.NEF · KodakTriX400](docs/images/1.2.0/DSC_3271.NEF-KodakTriX400.jpg)](docs/images/1.2.0/DSC_3271.NEF-KodakTriX400.jpg) |

From top to bottom, Panasonic RW2, Sony ARW and Nikon NEF. Compare the blue paint, the city lights and the backlit grass. Select any image to enlarge it.

The Android 1.2.0 release rendered these previews. The first column shows the base RAW development. All three films use strength 100 with no added grain or adjustments. [Capture details](docs/images/1.2.0/provenance.json)

## From import to export

- **Color and grain** — Exposure, white balance and curves run before film rendering. Film strength ranges from 0 to 200. At zero, separate adjustments and grain remain active. Press and hold to compare with the original.
- **Depth and portraits** — Tap to focus, adjust the virtual aperture and retouch skin, facial features and body proportions separately. Depth settings travel with recipes. Crop and perspective have separate tabs.
- **Previews** — Compatible devices use the GPU for interactive color adjustments. A detailed preview follows when you release the slider. Use the editor’s “…” menu to change, disable or clear the preview cache. The default limit is 1 GiB.
- **Batch editing** — Select photos from the gallery or file picker. Copy a recipe or sync selected adjustments. The library stores locations, thumbnails and per-photo settings. Keep the original files accessible.
- **Output** — Apply Bayer RAW denoising, upscale 2×, add watermarks or create contact sheets. Export JPEG or uncompressed RGB8 TIFF in SDR sRGB. Denoising and upscaling large images can take time.

## Installation and compatibility

**Android 8.0 or newer** — Download just the APK from [Releases](https://github.com/Macchen666816/CXO-FilmPack/releases/latest). Version 1.2.0 includes grain resources and nine models, about 778 MiB in total. Signed stable builds support in-place updates. For iPhone and iPad, see the IPA signing instructions in the independent [iOS project by @alfred8huang](https://github.com/alfred8huang/CXO-FilmPack-IOS#readme).

| Input | Support |
| --- | --- |
| JPEG, PNG, HEIC | HEIC requires Android 9+ and system decoder support. Converted to 8-bit sRGB JPEG for editing. |
| Camera RAW | Depends on LibRaw decoding, capture mode, camera calibration and film support. Tested cameras include Panasonic S1RII, S9, Sony A7 IV and Nikon Z6 II. |
| Apple ProRAW | Linear development with the embedded DNG profile. Tested with three-channel Linear DNG from iPhone 15 Pro Max. JPEG XL, HueSat/Look tables and triple-illuminant profiles are unsupported. |
| Project Indigo | Dedicated linear DNG color modes. Compatibility is assessed separately from camera RAW. |

**Privacy and models** — Photos and inference stay on your device. No account is required. The app uses network access for optional model downloads. SegFormer face parsing is limited to research or evaluation and disabled by default in the AI model manager. Other portrait tools remain available. [Privacy](release/PRIVACY.md) · [Models and licenses](THIRD_PARTY_NOTICES/Models.txt)

## Development and feedback

[1.2.0 release notes](docs/releases/1.2.0.md) · [Previous releases](docs/releases) · [Report an issue](https://github.com/Macchen666816/CXO-FilmPack/issues) · [RAW benchmarks](docs/output-color-acceleration.md)

Download `native-grain8-v1.cxograinpack` from Releases into the repository’s `releases/` directory. Run `./gradlew :app:assembleDebug` for development. For the full stable build, follow the [build guide](release/README.md) to prepare nine ONNX models, ONNX Runtime and your own signing credentials, then run `./gradlew :app:assembleStable`. Some numerical checks require external research fixtures.

## License and acknowledgements

Original project code and materials are covered by the [non-commercial license](LICENSE). **Commercial use without permission is prohibited.** This is a source-available non-commercial license, not an OSI-approved open-source license. Third-party dependencies and resources retain their own terms; see [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES).

**NO CLAUDE** — Drawing on [section 2 of MITNC-1.0](https://github.com/the-shop/mitnc/blob/main/LICENSE), the [CXO license](LICENSE) grants no rights to Anthropic or those acting on its behalf, including for scraping, training or evaluation. Independent users may choose their tools for their own non-commercial projects.

CXO FilmPack is an independent Android project based on reverse-engineering research of DxO FilmPack 8. It is not affiliated with DxO. Film names, trademarks and third-party resources belong to their respective owners.

Built with projects including LibRaw, Adobe DNG SDK, libjpeg-turbo, Little CMS and Backdrop. This software is based in part on the work of the Independent JPEG Group.

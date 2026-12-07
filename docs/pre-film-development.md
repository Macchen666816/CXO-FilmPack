# 调整前置与 RAW 精度

2026-12-03，本地开发修改，基于正式 `stable` 线。本专题初次改号为 **1.0.2 / 34**（下述功能回归在改号前的1.0.1／33完成）；这次修改尚未推送 GitHub，也未替换已发布的 1.0.1 安装包。

截至2026-12-04，当前开发基线已升为1.1.0／35，见 [图库工作台记录](workbench-1.1.0.md)；下述RAW实验与验收保留原执行日期和版本，不算1.1.0重新回归。

## 为什么修改

群友反馈：先套胶片，再压曝光或调高光，会发现层次已经丢失。旧实现确实按“胶片 → 颗粒 → 输出 CMM → 8 位 ARGB → 调色 → 边缘缺陷”执行。胶片曲线和输出裁剪一旦把不同的高光值变成同一个白色，末端降低曝光只能把这个白色一起变暗。

本次采用固定的前置调整节点。界面沿用“后处理”名称，节点位置由处理顺序决定，与操作面板名称、用户点击先后无关。

## 当前处理顺序

```mermaid
flowchart LR
    A[原始照片与解码缓存] --> B[参数调整]
    B --> C[机身颜色与胶片渲染]
    C --> D[颗粒]
    D --> E[输出色彩转换与8位打包]
    E --> F[边框与漏光等边缘缺陷]
    F --> G[整图缩小与编码]
```

- 相机 RAW：LibRaw 保留白平衡余量的线性 RGB16 ＋ 缩放元数据 → Double 中恢复定标并应用曝光／相对 WB → Q15 与其余参数调整 → 原有 sensor 肩部／机身矩阵 → RAW 胶片。
- Apple ProRAW：原有 SDK 解码得到线性 ProPhoto Q15 → 参数调整 → 原有 ProRAW Original／RAW 胶片分支。
- 普通图片：系统解码／色彩管理后的 sRGB → RGB16 参数调整 → 普通图片胶片入口。

曝光、亮度、对比度、相对色温／色调、色相、饱和度、自然饱和度、高光／阴影／黑白场和曲线均前移。颗粒继续使用原有源坐标，边框与漏光继续作为输出装饰，避免被曝光或色相再次调色。

`PostProcessTransform` 增加 RGB16 与线性 Q15 接口。RAW 通过数学感知整形函数查表，再回到线性值；不经过 Bitmap 或 8 位 ARGB。默认调整参数旁路；本轮相机解码由旧裁剪方式切换为保留余量方式，默认成片不承诺与旧解码逐位一致。普通图片的原始解码精度仍受文件和系统解码器限制，RGB16 计算不会把 JPEG 变成真正的 16 位来源。

## 预览、缓存和保存

`PreviewKey` 包含 development 设置。调整参数后重新计算胶片结果，只有边缘装饰仍能复用已有胶片底图；松手后生成完整精度预览，期间保留进度、耗时及错误反馈。原始解码缓存不被改写，重置或换胶片都从原始中间数据重新计算。

RAW 场景统计使用调整后的线性源，已有胶片资源／机身矩阵按原规则复用。1.1.0为减少拖动延迟，互动帧使用有界原始16位样本估计统计；精确终帧与导出仍使用全源统计，两个缓存域隔离。逐码gain查表与共享LUT减少重复计算，数学顺序不变。见 [可靠性与预览优化](1.1.0-reliability-preview.md)。整尺寸保存仍按行／分块并行处理。

## 仍需区分的边界

本轮同时修复相机 LibRaw 白平衡放大时的提前裁剪，详见下节。曝光及相对 WB 在首次 Q15 限幅前执行；高光／曲线等其余创意控制目前仍在有界 Q15 输入上工作。相机感光单元本身已饱和的信号无法由此还原，较强正曝光仍可能在胶片输入边界裁剪。Apple ProRAW 走独立 Adobe DNG SDK 路径，其 Stage3 → ProPhoto Q15 的裁剪边界本轮未改；不能把 LibRaw 的修复结论套到 ProRAW 上。

调色仍是 CXO 的独立算法，不是恢复的 DxO 冲洗数值。RAW 调整保留输入源的线性 RGB 基色；相对色温不等于重新计算 RAW Kelvin／机身 WB，HSL 等权重也不代表完整的色域适配。相同旧滑块值在新顺序下会有不同外观，既有已导出的图片不会受影响。

## 相机 RAW 高光：精度与值域是两回事

这里的 RGB16 是 **16 位无符号整数**，不是 float16；Q15 则以 0–32767 表示 0–1。问题出在先把超出范围的值截平，增加浮点小数精度不能自动把丢掉的差异找回来。

旧 `decodeCamera` 使用 `highlight=0`。LibRaw 的 `scale_colors()` 把 WB 系数除以最小系数后放大各通道，`scale_colors_loop()` 再用 `CLIP(val)` 写入 unsigned 16-bit。假设两个通道值经 WB 后是 80000 与 100000，旧缓存都变成65535；事后压2EV仍是同一个值。`no_auto_bright=1` 只禁止自动提亮，并不禁用这一步限幅。

当前 `decodeCamera` 改用 `highlight=1`，把 WB 系数按最大值归一后存入 RGB16。这个 LibRaw 模式保留可用通道余量，不是凭空重建传感器饱和数据。缓存附带：

```text
cameraLinearEncoding = wb_max_v2
cameraLinearScale = 1 / min(1, preMul[0], preMul[1], preMul[2], preMul[3])
```

这里用解码结束后的实际 `pre_mul`，不直接拿 `cam_mul` 猜比例。相机原有 post-black maximum、bit depth、机身 profile、矩阵与胶片 provider 继续参与处理。预览、整尺寸保存和场景统计使用相同的还原与调整顺序：

```text
normalization = maximumAfterProcess × 2^(15 - rawBps) / 65535 / 32767
linear = unsignedCacheCode × normalization × cameraLinearScale
filmInputQ15 = roundToEven(clamp(linear × 2^userExposureEv × relativeWbGain, 0, 1) × 32767)
```

计算使用 Double，最后才写入 Q15。实现先合并 Q15 缩放常数再相乘，以保持旧无缩放载体的 ties-to-even 舍入；不会先恢复到有界 Q15、截平后再降曝光，也不会在剩余 LUT 中重复曝光或相对 WB。原始缓存始终只读。未知编码、缺失或非法缩放元数据会被拒绝；旧无编码载体按原单位处理。

保留 RGB16 可以继续使用每像素6字节的行式缓存，避免整幅 float32 RGB 使缓存翻倍。本次样本的余量缩放约1.84–2.20，数值精度与相机12／14位来源相适配；这不是“任意范围 RAW 已全部转为浮点”的实现。

### 真实文件的新旧解码对照

同一份 LibRaw、同一张源文件，除 `highlight=0/1` 外保持参数相同，分别完整解码。以下计数限定在 **旧解码等于65535的通道位置**，各 RGB 通道合并统计；级数不是照片动态范围的档数：

| 样片 | 缩放还原系数 | 旧截平通道数 | 旧数据压2EV后的级数 | 新数据压2EV后的Q15级数 |
|---|---:|---:|---:|---:|
| S9 `P1035087.RW2` | 2.042969 | 569321 | 1 | 9884 |
| S1RII `P1040758.RW2` | 2.125000 | 170978 | 1 | 8816 |
| S1RII `P1176257.RW2` | 2.203125 | 464893 | 1 | 4765 |
| Z6II `DSC_3271.NEF` | 1.839844 | 69308 | 1 | 5927 |

前三张避开高光邻域后的非高光新旧均值比分别为0.9996124／0.9998061／0.9999369，说明没有因载体缩小而遗留整图约1EV变暗。AHD 插值会受到缩放／限幅改变的影响，特别是旧饱和邻域，不能据此承诺原图逐像素不变，也没有在本轮重新完成 DxO 整图颜色一致性验收。

解码实验、逐图 JSON、有限像素样本及复现工具保存在 `/Users/chenyixuan/ReverseWork/DxOFilmPack/evidence/raw-headroom-20261203/`；工具为 `tools/raw_headroom_probe.cpp`。

## 高光修复后的回归

2026-12-03，ARM64 API33 `emulator-5554` 上使用正式签名、非调试 `stable` 包完成 **26 个不同用例**，版本仍为1.0.1／33：

- 19项产品回归重新通过：前置调整、预览缓存、拖动、RAW完整尺寸保存、缓存重开／取消／重新导入，以及4项既有 Apple ProRAW 回归。
- 4项 camera boundary 通过：S9／S1RII metadata与RGB16精度、Sony A7IV 原图及胶片入口、色域隔离和取消。
- 3项新增真实文件高光回归通过：S9、S1RII、Z6II。检查 native 的编码及缩放元数据、缓存重开单位、曝光先于Q15限幅、源缓存不被修改和实际高光仍有多个层次。

实际行采样在负2EV后，S9／S1RII／Z6II分别保留6845／3251／1871个高于旧“先限幅再降2EV”上限的Q15级数。此处列采样步长为13，与上面host全幅旧裁剪位置统计口径不同。

`:core:check` 与正式／测试包构建通过，包含独立曝光／WB公式、余量反例、分块／inplace、残余控制不重复曝光和无缩放旧载体的舍入一致性。新增格式校验覆盖未知编码、v2缺缩放字段和非法比例。

首轮 NEF 高光测试误选了 `LJM_0900.NEF`，当前 LibRaw 在 unpack 阶段不支持它；host旧 `highlight=0` 也同样失败。后续改用项目已支持的 Z6II `DSC_3271.NEF` 完成验证，不把前一个文件登记为支持。本轮未进行K40／OPPO真机及全部机型逐一实拍验收。

日志与APK哈希保存在上述 `raw-headroom-20261203` 证据目录；首次失败日志也保留。正式构建已安装模拟器，GitHub发布包未变。

## 调整前置的首次验证

- `:core:check` 通过（73 个 Gradle 任务，37 秒）；包含原有数值回归和新增 RGB16／Q15 恒等、独立曝光公式、分块、精度检查。
- 新增合成高光反例：2048级 RAW 渐变先经2倍裁剪胶片再压2EV仅剩1级；先压2EV再过同一裁剪胶片保留超过400级。该实验说明执行顺序，不是某个真实胶片的动态范围测量。
- ARM64 API33 模拟器 `emulator-5554`，正式签名、非调试 `stable`：后处理产品、预览缓存和拖动产品测试共 **12 项通过**。包含真实 S9 `P1035087.RW2`、Apple `IMG_3046.DNG`、非线性胶片顺序反例、默认参数、边框不重复调色，以及整尺寸 JPEG 保存抽样对照。
- 同一模拟器 Apple ProRAW 原有回归 **4 项通过**：普通导入、Original／胶片、JPEG／TIFF全尺寸保存、颗粒与旋转、缩小保存和取消清理。
- RAW 缓存额外回归 **3 项通过**：关闭后重开、取消与色域隔离、缩图与完整行采样一致、同 URI 替换机型后重新核验。初跑缺少 NEF 测试样片，补齐后该组3项全部通过。

合计 **19 个不同模拟器用例通过**；重复运行不重复计数。

本轮一次拖动观测：普通图片调色首帧164ms，胶片强度95ms，S9 RAW调色1116ms。这些是上述模拟器单次记录，不是手机性能结论。前置调整会使胶片及RAW场景统计重算，不能沿用旧版“只改成片即可”的低耗时预期。K40／OPPO 本轮未测试。

正式构建和测试包构建通过。设备中应用确认为1.0.1 / 33，正式包覆盖安装成功。签名不匹配只发生在旧辅助测试包，已更换为同证书测试包，主应用无需卸载。

## 代码与证据

主要代码：`core/.../PostProcessTransform.kt`，`app/.../RawRenderPipeline.kt`、`PhotoProcessor.kt`、`MainActivity.kt`、`PreviewBaseCache.kt`、`post/PostEditingSettings.kt`。

复验入口：

```sh
./gradlew :core:check
./gradlew -PcxoTestBuildType=stable :app:assembleStable :app:assembleStableAndroidTest
adb -s emulator-5554 shell am instrument -w -r -e class dev.cxo.filmpack.app.PostEditingProductTest,dev.cxo.filmpack.app.PreviewBaseCacheTest,dev.cxo.filmpack.app.LivePreviewProductTest dev.cxo.filmpack.app.test/android.test.InstrumentationTestRunner
```

真实测试样片由本地 ADB 暂存至 `/data/local/tmp`，不打进 APK。原始测试日志、正式APK哈希及本轮核验记录保存在 `/Users/chenyixuan/ReverseWork/DxOFilmPack/evidence/prefilm-development-20261203/`。

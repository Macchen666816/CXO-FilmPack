# 输出色彩转换与 RAW 导出加速

> 当前为基于 1.1.0 的本地开发实现，尚未发布。默认使用原生 CPU 输出转换，GPU 仅供显式开启的独立实验构建使用。精确场景统计另见 [RAW 统计与交互验证](history/2026-12-14-raw-scene.md)。实测数据与设备记录见 [阶段验证](history/2026-12-14-output-acceleration.md)。

机身矩阵与高光计算另见 [ARM64 预览对照](history/2026-12-14-sensor.md)。

## 加速发生在哪里

RAW 依旧按“解码 → 前置调整 → 机身标定与胶片 → 颗粒 → 输出色彩转换 → 8 位打包 → 边缘装饰 → 编码”处理。相机 RAW 继续使用 LibRaw 的 `highlight=1` 与 `wb_max_v2` 余量载体，Apple ProRAW 继续使用 Adobe DNG SDK。此次加速没有替换解码器或移除机身标定，也没有扩大 HDR 与输出位深。

原实现先由 Kotlin CMM 把工作 RGB 转成 sRGB Float，再逐像素变成 ARGB。新 `cxo_output` 原生库把这两步合并，减少 Kotlin 像素循环与中间数组搬运。RAW 导出的胶片与颗粒计算仍在最多四个 CPU worker 内执行，worker 紧接着完成原生 CMM 和打包，再复制各自的不重叠输出区域。预览按多行组成有界小块，复用转换缓冲。

普通 sRGB 图片强度为 0 时仍走原有旁路。透明图片的白底合成规则、RAW Original、颗粒源坐标、前置调整和边缘装饰顺序均沿用原契约，参见 [前置调整与 RAW 精度](pre-film-development.md)。

## 如何保持颜色一致

输出表仍是资产中的 `widegamut-to-srgb.lcmsbin`。Kotlin 入口通过既有读取器核验表头、尺寸和 SHA-256，随后用只读 direct buffer 提供给原生转换。原生与 GLES 两条路径复现 33³ LCMS 整数四面体插值，保留 Q15 ties-to-even 量化、32 位溢出和有符号移位行为，再按相同规则打包为不透明 ARGB。没有用普通浮点三线性 LUT 近似原变换。

单次原生或 GPU 调用最多处理 65536 像素，大块分段执行并检查取消。导出 worker 只共享不可变表，各自拥有输入、计算与打包缓冲。任务结束或异常时先等齐 worker，再关闭 RAW 缓存与输出资源。原生库无法加载时保留 Kotlin 转换路径。

## GPU 实验与回退

`GlesOutputTransform` 使用 OpenGL ES 3.1 compute shader、SSBO 和独立 pbuffer EGL context，仅承担输出 CMM 与 ARGB 打包。输入浮点块上传后读取整数像素，源数组保持不变。每次操作还原调用线程原有 EGL 状态，等待 fence 时检查取消并设置超时。

首次 GPU 块逐像素对照 CPU，随后三次热块也作核验与计时。若不支持 ES 3.1、初始化或执行失败、结果不同、或上传计算回读总耗时不优，则禁用该实例 GPU。发生失败时整块从未修改的源数据交给 CPU 重算，不对已转换像素再次做 CMM。当前照片保留既定执行路线，后续照片在 GPU 禁用后改回 worker 内原生打包。

此计时比较的是单块 GPU 与单线程 CPU 内核，不能据此证明 GPU 比完整的四 worker 导出快。K40 已验证单块 GPU 更快，但 S9 整段导出仍慢于原生 worker，因此正式构建和普通实验构建均默认关闭 GPU。后续应先减少传输与串行衔接成本，再以物理设备整段导出、互动响应和持续负载结果决定是否推广。

## 构建与复验

独立实验包为 `dev.cxo.filmpack.app.rawbench`，显示名 **CXO RAW Bench**，debug 签名，可与正式版并存。Android Studio 需使用其自带 JBR，示例先设置 `JAVA_HOME`，设备通过 `ANDROID_SERIAL` 指定。

```sh
export JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
./gradlew --offline -PcxoRawBenchmark=true -Pandroid.injected.build.abi=arm64-v8a :app:assembleDebug :app:assembleDebugAndroidTest
adb install -t -r app/build/intermediates/apk/debug/app-debug.apk
adb install -t -r app/build/intermediates/apk/androidTest/debug/app-debug-androidTest.apk
```

当前 AGP 构建实际 APK 位于上述 `intermediates/apk`。旧 `outputs/apk/debug` 可能残留早期 preview 包，勿仅凭文件名安装。若要让独立包的正常界面也尝试 GPU，构建时另加 `-PcxoGpuOutput=true`。该开关只有与 `cxoRawBenchmark=true` 同时使用时才有效。稳定包仍用 `assembleStable`，版本号未变。

将 `P1035087.RW2` 与 `IMG_3046.DNG` 放入设备 `/data/local/tmp` 后运行。

```sh
adb shell am instrument -w -e class dev.cxo.filmpack.app.OutputAccelerationTest,dev.cxo.filmpack.app.RawOutputAccelerationTest dev.cxo.filmpack.app.rawbench.test/android.test.InstrumentationTestRunner
```

`RawOutputAccelerationTest` 默认比较原四 worker Kotlin 输出基准与原生 worker 输出。添加 `-e outputGpu true` 则比较自适应 GPU 输出。`OutputAccelerationTest` 对支持 compute 的设备实际运行 GPU，否则核验明确回退；添加 `-e requireGpu true` 可要求 GPU 必须执行，避免把回退误算作 GPU 通过。

主要代码为 `OutputColorTransform.kt`、`GlesOutputTransform.kt`、`output_bridge.cpp`、`ParallelFilmTransform.kt`、`PhotoProcessor.kt` 与 `RawRenderPipeline.kt`。四种 ABI 均包含 `cxo_output`，ELF LOAD 对齐为 16 KiB，无额外 GPU 原生动态依赖。

# 坚果 JmGO X3 播放优化目标

本分支面向 2018 年款坚果 X3 4K 投影仪。首要目标是在 Android 6.0 和 2 GB 内存条件下稳定播放体育直播和电影。优先验证 1080p50/60 的流畅度，再确认这台机器能够持续硬解的 4K 档位。

- 开发分支为 [JMGO-X3](https://github.com/jxzy999/TVBoxOS/tree/JMGO-X3)，基于 `main` 的 [89ec1b7](https://github.com/jxzy999/TVBoxOS/commit/89ec1b7504426b3ff5e9d0996c3bbf50c9d2eff0)。
- 首选构建为 `python32Release`，延续原有 Python 3.8 和 32 位 ARM 插件环境。最低系统为 Android 6.0（API 23）。
- 当前状态为已构建、待 X3 真机验证。以下指标是验收目标，记录结果时需注明片源、网络和系统状态。

## 安装与共存

| 应用 | Android 安装包名 | 用途 |
| --- | --- | --- |
| TVBox | `com.github.tvbox.osc.jun` | 保留原应用、配置、收藏和播放历史 |
| TVBox X3 | `com.github.tvbox.osc.jun.x3` | 本分支所有 Debug / Release、Java / Python 构建 |

Android 为两个包分别分配应用数据目录。首次安装 X3 需要单独设置配置地址。已装上一版 X3 测试包时，使用相同签名、版本号不低于已安装版本的 X3 包即可覆盖更新。不同签名不能互相覆盖。X3 的 Java 和 Python 版本共用包名，一次只装一种。

外部备份保存到 `TVBoxX3/Backup`，局域网上传保存到 `TVBoxX3/Transfer`。旧目录保持原样。局域网服务从 9978 起尝试可用端口，使用 X3 页面显示的实际地址。2 GB 设备上测试播放时建议先退出另一应用。

## 设备基线

| 项目 | 目标机读数 | 依据与解读 |
| --- | --- | --- |
| 型号 | 坚果 JmGO X3，2018 年购入 | 购买记录，4K 款 |
| 设备名称 | JMGO | 当贝设备信息，系统上报名称可能不含 X3 |
| Android | **6.0，对应 API 23** | 当贝设备信息，运行时以 `Build.VERSION.SDK_INT` 为准 |
| 系统固件 | LUNA OS 1.1.31 | 关于本机。固件号和 Android 版本分别记录 |
| UI / 设置版本 | 5.8.1.004 / 2.1.342 | 关于本机 |
| MCU / DLP 版本 | 1.0.3 / 1.0.7 | 关于本机 |
| CPU | Maxim，四核，1.5 GHz | 当贝工具显示的名称，具体 SoC 料号还需核实 |
| GPU | Mali-T820，工具标注八核 | 当贝设备信息。GPU 型号无法单独证明视频解码能力 |
| 运行内存 | 标称 2.00 GB，当贝显示 1.83G | 两个页面的统计口径不同。拍摄时可用 367 MB，随系统负载变化 |
| 内置存储 | 共 16 GB，拍摄时可用 5.33 GB | 内置 SD 卡和系统存储不能重复相加 |
| 综合跑分 | 当贝 7097 | 仅用于辨认测试环境，不作为播放质量指标 |
| ABI | 原用 APK 为 armeabi-v7a | 设备支持的 ABI 列表和系统位数需在应用中复核 |
| 显示与解码 | 标称 3840 × 2160，DLP | 需分别确认系统显示模式、视频轨道分辨率与实际输出 |

[中关村在线参数页](https://detail.zol.com.cn/1244/1243207/param.shtml)列出四核 MStar、2 GB + 16 GB 和 4K DLP。[AndroidPCtv 资料](https://androidpctv.com/jmgo-x3-projector-4k/)提到 6A838 和 Android 5.1，版本与本机读数不同。本工程以本机 Android 6.0 为兼容基线，不依赖猜测的芯片料号，也不按品牌强制开启 4K60、HDR 或异步队列。

## 播放策略

在「设置 → 播放方案」选择「坚果 X3」。本分支所有构建默认预选此项。「自动」会检查品牌和型号，识别不到 X3 时使用通用快速缓冲。「原版缓冲」使用 ExoPlayer 默认时长。切换后重新进入播放。已保存的渲染、预览、弹幕及单片播放器选择优先。

| 场景 | 起播目标 | 卡顿后恢复 | 最小 / 最大缓冲 | X3 缓冲字节目标上限 |
| --- | ---: | ---: | ---: | ---: |
| 体育及其他直播 | 800 ms | 2,000 ms | 8 / 15 秒 | 32 MiB |
| 电影、剧集等点播 | 1,200 ms | 3,000 ms | 15 / 30 秒 | 48 MiB |

每次创建 EXO 实例时取表中上限、应用堆上限的四分之一、系统可用内存的十分之一三者中的较小值。系统报告低内存时再限制到 12 MiB，最低保留 4 MiB。这是 ExoPlayer 的加载目标，解码器、画面缓冲、音频和应用自身还会占用内存。缓冲时长与首帧耗时需要分开测量。

- 界面的 EXO 使用 [AndroidX Media3 1.11.2](https://developer.android.com/jetpack/androidx/releases/media3) 的 ExoPlayer 与 SurfaceView。保留系统解码器优先、解码器回退、HLS、DASH、RTSP、RTMP 和字幕延迟控制。Jellyfin Media3 FFmpeg 1.9.0+1 用于音频解码补充，视频仍取决于系统解码器。首次使用 IJK 时再加载其原生库。默认关闭窗口预览和弹幕以减轻额外负担。
- 「EXO 解码队列 → 自动」在 X3 方案中使用同步队列。API 23 及以上可手动试异步。发生黑屏、音画不同步或连续掉帧时切回同步，再单独尝试 TextureView 或 IJK 硬解。
- 播放方案实现见 [PlaybackProfile.java](../app/src/main/java/com/github/tvbox/osc/player/PlaybackProfile.java) 与 [ProjectorSettings.java](../app/src/main/java/com/github/tvbox/osc/player/ProjectorSettings.java)。不强制降低正常片源的分辨率。

## 真机验收

1. 在「设置 → 设备与解码能力」核对包名和 EXO 内核版本，记录实际 Android API、ABI、可用内存、堆上限、显示模式、刷新率及 H.264 / HEVC 解码器声明。驱动缺报时记为未知。
2. 在 X3 的设备页选择「测 1080p60」或「测 4K30」。两段内置无声测试片各 8 秒，彩条上有左右移动的白块，分别为 H.264 和 HEVC。无需配置或联网，播放结束显示本地首帧与帧计数，按返回键可提前退出。可用 `bash scripts/make-playback-samples.sh` 重新生成。
3. 同一片源分别测试原版缓冲、X3 同步、X3 异步。测试时固定网络和投影仪运动补偿设置，每次只改一个变量。短测试片用于排查兼容性，持续性能另用长片测量。
4. 播放后返回设备页，记录最近一次 EXO 首帧、解码器、渲染和丢弃帧数。首帧从设置媒体地址开始计时，不包括选片和站点解析。数值只在当前进程内保留，切换轨道或重新初始化解码器可能重置计数。
5. 优先使用有线或信号稳定的 5 GHz 网络，在同一局域网里验证配置服务。对比本地与网络播放，区分解码和传输瓶颈。

| 测试 | 通过条件 | 实测 |
| --- | --- | --- |
| 安装与冷启动 | 原应用保留，新包可用遥控器进入设置，重启后选择仍有效 | 待测 |
| 点播首帧 | 固定可直连的 1080p 片源，10 次中位数低于 2 秒 | 待测 |
| 直播换台 | 可用直播线路切换 10 次，按键到首帧中位数低于 1.5 秒 | 待测 |
| 体育运动 | 1080p50 / 60 连播 10 分钟，无音画漂移，丢弃帧占渲染与丢弃总帧数低于 0.1% | 待测 |
| 超高清 | HEVC 4K30 连播 10 分钟，无黑屏、重启或持续卡顿。4K60、HDR 分开记录 | 待测 |
| 内存压力 | 切换 30 次点播和直播，无内存溢出、解码器耗尽或明显恶化 | 待测 |
| 网络与恢复 | 断网、错误配置更新可回退，局域网文件可以拖动或续传 | 待测 |
| 长时稳定性 | 通过短测后连续播放 24 小时，无崩溃或卡死 | 待测 |

## 构建和离线检查

使用 JDK 17、Android SDK 36、Build Tools 35.0.0 和项目自带的 Gradle 8.11.1 Wrapper。Python32 构建另需 Python 3.8。为兼容 API 23，保留 Chaquopy 15 系列，在 pyramid 模块用 AGP 的生成资源接口打包 Python 资源。旧 Cling Maven 仓库不可用时，以下脚本从官方 Cling 2.1.2 和 Seamless 1.1.2 的固定提交构建依赖，不会向工程提交本地 JAR。

```bash
export TVBOX_BUILD_PYTHON="$(command -v python3.8)"
bash scripts/build-with-cling.sh :app:assemblePython32Release :app:assembleJavaDebug :player:testDebugUnitTest
bash scripts/test-playback.sh
bash scripts/test-lan.sh
bash scripts/test-config.sh
```

Release 构建输出到 `app/build/outputs/apk/python32/release/`，默认未签名。用自己的固定密钥签名后安装，后续更新保留同一签名。可用 `bash scripts/test-x3-apk.sh <已签名的 Python32 APK>` 检查包名、清单、Media3 和原生库。

播放器测试使用 Robolectric 的 API 23 环境，覆盖离线准备、续播、重置与释放、协议选择、字幕解析和 HLS 错误重试。测试不验证投影仪的硬解、掉帧或音画同步。

Gradle、Python 及 Robolectric 依赖缓存完备时，在构建脚本名后加 `--offline`。首次离线构建需要以 `CLING_DIR` 和 `SEAMLESS_DIR` 提供含相应提交的本地 Git 仓库。配置测试可追加自动化工程生成的 `config.json` 和 `sites.json` 路径。测试记录中只需保留上表信息，不要提交设备标识或订单原图。

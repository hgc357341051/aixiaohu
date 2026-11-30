# 实现摘要（Android 工程师）

## 落地范围

- **工程基线**：Gradle 8.7 Wrapper（jar/properties/gradlew 已入库）+ Version Catalog；AGP 8.5.2 / Kotlin 2.4.20 / Compose Compiler 2.4.20 / Compose BOM 2024.09.03 / Navigation 2.8.3 / DataStore 1.1.1 / Kadb 1.3.0 / TFLite 2.16.1。namespace 与 applicationId 均为 `com.aixiaohuadb`，minSdk 29 / targetSdk 35 / compileSdk 35，Java 17 toolchain。
- **flavor**：dev / gray / release；`BuildConfig.DEBUG_PAGE_VISIBLE` 仅 dev 为 true，用于隐藏调试页入口与路由。
- **分层**：`config → inference(api/demo/tflite) → audio → machine → domain → exec → service → ui`，手写 `AppContainer` 依赖容器，无 Hilt/Koin。
- **内嵌 ADB**：`adb/` 包直接实现 ADB 客户端核心；`ui/adb/` 承载连接引导；项目不再包含任何外部辅助应用的依赖、权限、 provider、AIDL 或包名查询。

## 核心实现

1. **可插拔推理**：`InferenceEngine` / `WakeDetector` / `CommandClassifier` / `ControlClassifier` / `SpeakerVerifier` / `InferenceFactory` + `DelegateChain`。`Demo*` 全部可运行且分数确定性；`Tflite*` 从 `assets/models/manifest.json` 读张量规格，按 GPU → NNAPI → CPU try/catch 降级，模型缺失时 `loadAll()` 返回明确错误，`AppContainer` 自动回落 Demo。
2. **状态机**：`VoiceStateMachine` 覆盖 10 态 + UNLOAD_WAKE 过渡态，实现完整迁移表、C1 真退出（UnloadModels + StopCapture + 仅 ManualResume 可恢复 + 首次二次确认）、C2/C3/C4、ERROR 连续 3 次真退出、30s 暂停超时与 3s 指令窗自动超时；UiStateMapping 逐字映射原型 states 的 chip/title/desc/bottom/notif 文案。
3. **执行层**：`CommandLibrary` 完整落地 COORDS（6+6+7）与 CMD_LIST（14 指令 + 切换位置），`CoordinateMapper` 按 1080×2340 换算，`AccessibilityExecutor` 派发手势点击；备用链路为 `AdbInputExecutor`：强类型 `InputCommand` 经 `CommandValidator` 校验后由 `AdbClient` 调用 Kadb shell。执行链按 A11y → 内嵌 ADB → 只读提示降级；无字符串命令入口、不注入/Hook；某执行器已派发过点击后失败则禁止降级重放，避免重复操作。
4. **ADB 客户端**：`AdbClient` 封装 Kadb 的 `pair/create/shell/connectionCheck`，证书与主机私钥持久化在 `filesDir/adb_host_cert.der` 和 `filesDir/adb_host_key.der`。配对页只收集配对端口与 6 位配对码，不保存配对码；连接时使用 `echo __adb_ok__` 验证 shell。`AdbNetwork` 取活动网络 `LinkProperties` 的 IPv4 作为地址默认值，失败时遍历网卡、最后降级 `127.0.0.1`；`AdbErrors` 把 refused/timeout 转为可操作提示（端口每次开关无线调试都会变），并把 TLS 握手的 `SSLV3_ALERT_CERTIFICATE_UNKNOWN` / `AdbPairAuthException("Pairing required or trust missing")` 映射为“重新配对 / 区分配对端口与连接端口”的指引（配对路径 raw SSL 异常不经 TlsErrorMapper，失败 Result 也返回友好消息而非 BoringSSL 原文）。状态分为 NOT_READY / DISCONNECTED / PAIRED / CONNECTED / ERROR / UNSUPPORTED；`AdbStatus` 把「当前连接端点」与「已配对端点」分离，连接失败会清理 `kadb` 与端点，`execute()` 必须 shell 探活通过才执行，杜绝“显示已连接但自检报未连接”的矛盾。
5. **数据层**：Preferences DataStore 持久化开关、模式、灵敏度、delegate、阈值、声纹与反馈；`LabelBook` 完整定义 6 唤醒标签、15 指令标签、ACTION×OBJECT、C0–C4；assets 内置 manifest.json / labels.json。
6. **服务**：`VoiceForegroundService`（常驻通知 + 暂停/退出/恢复 action）、`VoiceAccessibilityService`（手势点击 + XML 配置）、`FloatingBallService`（悬浮窗拖拽/单击/双击/长按，无权限自动不可用）。
7. **UI**：15 个导航项全部实现（9 screens，home 参数化 7 态）；7 态深色状态卡含呼吸/脉冲/波形/倒计时动画并遵循 reduce-motion；底部 TabBar、通知栏覆盖层、C1 退出确认框、声纹删除确认框；颜色 token 与原型 CSS 一一对应。
8. **测试**：`VoiceStateMachineTest`、`CoordinateMapperTest`、`LabelBookTest`、`FeatureWindowTest`、`ExecutorChainFallbackTest`、`CommandValidatorTest`、`AdbInputExecutorTest`、`AdbNetworkTest`、`AdbErrorsTest`、`AdbStatusTest`，以及宏 codec / 延迟 / 控制模式 / 悬浮配置 / 备份包 / 宏级传输 / 录制去重 / 零训练识别核心 / 别名预加载 / 内置下载的 JVM 单测；本地 `testDevDebugUnitTest` 通过 62 套件 / 338 用例，0 失败、0 跳过。CI 配置 `testDevDebugUnitTest`。
9. **CI/文档**：`.github/workflows/build.yml` 任意 push 触发，Temurin JDK 17 + setup-android + assembleDevDebug + testDevDebugUnitTest，上传带 commit sha 的 APK 并发布 prerelease Release；`README.md` 含构建、模型替换、内嵌 ADB 连接引导、脚本备份与安全声明。
10. **App 内置备份与还原**：`OverlayBackupCodec` 使用 `voice-control-script-bundle` / `schemaVersion=3` 整包格式，包含按钮、悬浮球、宏、宏级按键绑定、控制模式与悬浮开关；校验语义字段 SHA-256、计数、未知字段、重复 id、孤立按钮引用和按键绑定引用；`BackupAccess` + `BackupManager` 提供设置页内的导出、系统文件选择器多文件批量导入、整包校验与一次性替换；`BackupSettingsStore` 保存 WebDAV 配置，`WebDavClient` 基于 GitHub 开源库 sardine-next 1.0.2 实现目录探测、PUT、GET 与抢占式 Basic Auth；`BackupScreen` / `BackupViewModel` 给出结果明细与失败原因。不依赖 Python 脚本、adb 广播或外部 Receiver。
11. **独立宏列表与宏级传输**：`macros` 与 `panel` 路由统一落到 `MacrosScreen` / `MacroLibraryViewModel`，支持多选、导出所选/当前、导入新宏、导入到此、整包备份、WebDAV、宏开关、运行/编辑/删除。`MacroTransferCodec` / `MacroTransferManager` 使用 `voice-control-macro-bundle` v1，只携带选中宏和指向它们的按键绑定；导入前整批校验，目标 id 冲突自动重映射，不覆盖无关宏。
    - **选位置导出**：所有导出入口（宏级导出所选/当前/单条、整包备份、设置页导出）经系统 SAF `CreateDocument` 让用户自选目录与文件名，默认名 `macro-/backup-{时间戳}.json`；`BackupAccess.writeToUri` 写入选定 Uri，编码与内部目录导出共用唯一真源。`BackupExportInfo.uri` 记录 content Uri，「分享上次导出」优先用它、兼容旧绝对路径。SAF 只能给建议文件名，目录必须由用户在系统界面选择。
12. **按键与延迟策略**：按键绑定从步骤移到宏级 `MacroKeyBindings`，音量加/减与媒体键单击/双击各绑定一个目标宏；命中时由 `VoiceAccessibilityService.onKeyEvent()` 返回 true 拦截系统原行为，删除或停用目标宏视为未绑定。`ExecStep` 不再带 `keyTrigger`；延迟按步保存，宏编辑器提供“当前脚本全局延迟覆盖”，二次确认后只批量改当前脚本内存步骤，仍需点“保存宏”落盘。
13. **录制去重与严格兼容**：`AccessibilityRecorder` 的 `GestureOnce` 保证 UP/CANCEL 只入账一次；`ForwardingGuard` 在 `dispatchGesture` 转发期间屏蔽回灌手势，避免同一次点击被重复记录或递归转发；宏/悬浮编解码器拒绝未知字段、版本不符和校验和篡改，v2 整包与含步骤级 `key` 的宏不会迁移。
14. **零训练语音指令识别**：新增 `RecognitionConfig` / `AsrBackend` / `TextNormalizer` / `CommandGrammar` / `IntentResolver` / `AsrSessionController` 纯 Kotlin 核心；`VoskAsrBackend` 对接 `com.alphacephei:vosk-android:0.3.75`，只在 `CMD_WINDOW` 开会话，端点或超时后提交一次，离开指令窗/暂停/关语音/C1 立即取消。Grammar 由控制词 + 用户宏短语 + 唤醒词 + `[unk]` 动态生成；中文短语写入 Vosk 前按单字/数字空格分词，避免小中文模型因整段词不在词表而忽略别名。用户说出的短语直接映射回宏槽位，不再依赖训练数据。模型未安装或会话失败时自动回退原分类头；设置页支持 SAF 导入 ZIP，导入前真实关闭语音。埋点只记录 `asr/*` 事件名，不记录转写文本。
15. **红脚本名称指令词预加载**：`AliasNameNormalizer` 从脚本文档名/文件名派生候选短语；`ScriptAlias` / `ScriptAliasCodec` / `ScriptAliasStore` 以 DataStore 持久化别名状态；`AliasValidator` 做停用、非法词、保留词（唤醒/控制）与重复冲突校验；`AliasPreloadPlanner` 纯函数完成状态机（QUEUED → READY / SKIPPED_* / FAILED）与 0..13 槽位分配；`AliasPreloader` 落盘并把 READY 别名写入语音绑定表。宏级导入后自动生成候选，宏面板提供可编辑短语、确认、取消与状态展示；停用宏立即撤销 Grammar 绑定；同分优先级为控制词 > 用户输入别名 > 脚本名派生别名。
16. **内置自动多线程下载**：`ModelDownloadManager` 以 `HttpURLConnection` HEAD 探测 Content-Length/ETag/Last-Modified/Accept-Ranges，`DownloadPlanner` 分片，`DownloadMetadata(Codec)` 持久化每片字节数支持断点续传；多协程并发写 `.part-N`，暂停/恢复/取消/重试与聚合进度 StateFlow；完成后按序合并并交由 `VoskModelInstaller.installLocalZip` 校验安装，安装前关闭语音避免文件竞争。SAF 手动 ZIP 导入保留为兜底与离线来源。
17. **调试页真实观测**：`DebugViewModel` 只暴露真实来源：`Telemetry.recent`、`Diagnostics.recent`、`ScriptAliasStore`、`MacroBindingStore`、`VoskModelStatus`、`ModelDownloadManager.progress` 与配置流；`DebugScreen` 删除示意波形和常驻强制分数，主面板展示语音状态/生命周期/识别源/ASR 模式/模型状态/麦克风/ADB、最近真实判决、READY 别名与绑定、下载进度、真实遥测与诊断日志。Demo 事件注入保留在默认收起的“开发注入（非真实语音）”区，并明确不可作为语音识别验收依据。无真实判决时统一显示「—」，不生成模拟置信度。
18. **真机 ASR 命中修复（Vosk 音频链路）**：ADB 真机验证发现两处导致 `asr/unknown` / `asr/final_empty` 的集成缺陷。① `RecognitionPipeline.processFrame` 的 `wakeStrideMs` 降频原本作用于所有状态，导致指令窗内每 100ms 只向 Vosk 送 25ms PCM（丢 75% 音频），声学解码丢字；修复为 `CMD_WINDOW + VOSK` 分支逐帧连续送 PCM，唤醒判决仍保留降频。② Vosk 端点检测在开口前就因前导静音触发提交，空转写被记为一次判决并拦掉后续真实语音；修复为先用帧 RMS 越过 `ASR_VOICE_START_RMS=0.012` 判定“已开口”才建立会话并启动端点计时，`setEndpointerDelays` 词尾容忍由 0.2s 放宽到 0.5s 容纳字间停顿。真机连续 5 次口播“换名刀”均产生 `asr/macro_hit → command/id_1 → exec/ok_1`，其中一次仅识别“名刀”经编辑距离 1 模糊匹配（score 0.667）仍正确命中。临时 dev-only 转写日志已在定位后移除，正式埋点只保留 `asr/*` 事件名与 `audio/cmd_peak_rms_*` 标量，不落转写文本。
19. **开关状态同步 / 去噪抗干扰 / 新宏重载 / 反馈落地**：① 开关三处同源——设置页总开关绑定 `voiceLifecycle.state`（RUNNING/PAUSED 为开），不再读持久 `voiceEnabled`；`AppViewModel` 新增 `voiceEffectivelyOn` 由 lifecycle 派生，作战台据此覆盖静态机态文案与引擎徽标（未运行时显示“引擎未加载/语音未开启”，运行时显示“Vosk 中文小模型”）；关闭时 DataStore `voice_enabled_v1` 翻 `08 00`、遥测 `voice/disable_SETTINGS_TOGGLE → voice/disabled`，开启翻 `08 01` 并 `voice/enable_SETTINGS_TOGGLE`，冷启动 `restorePersistedState()` 只进 STOPPED、不 attach 麦克风/不起常驻通知。② 去噪抗干扰——`FrontEnd` 重写为纯 Kotlin 自适应噪底跟踪 + 逐样本谱减 + 平滑增益 + AEC/AGC/VAD，处理后的 PCM 真正送入 Vosk 与 RMS 峰值统计；相对 WebRTC APM/RNNoise/SpeexDSP 原生方案的取舍为“零依赖、可 JVM 单测、<1ms 延迟，对稳态环境音/游戏音有效，对强突发与重叠人声频谱音乐有限”，`FrontEndTest` 5 例覆盖学习/保留/VAD/reset/AEC。③ 新宏重载——`AppNavHost` 改名保存、`OverlayControlViewModel.renameMacro/saveMacro`、`OverlayControlService` 录制命名、导入三条入口统一调用 `preloadNewMacro`；该方法整体 replaceAll 但按原 phrase/origin 保留既有别名（USER 编辑不被覆盖），关闭宏由 planner 标 `SKIPPED_DISABLED` 不进 Grammar，宏面板开关 `setMacroEnabled` 触发 `revalidateAliases` 即时撤销/恢复绑定。④ 反馈落地——`FeedbackDispatcher` 真实消费 TTS/震动/悬浮三开关，holder 捕获修复 TTS 异步初始化语言丢失；`AppViewModel.runMacro()` 改走 `emitFeedback()` 使手动回放也遵守悬浮开关。真机（emulator-5554 + devDebug APK）验证：三方开关一致、冷启动无服务无遥测、遥测 `alias/new_macro_SKIPPED_DISABLED`、DataStore 新宏 `1001|换明刀|GENERATED|READY|slot=0` 与绑定 `0,1001,换明刀` 落盘；全量 60 套件 / 324 用例通过、`assembleDevDebug` 成功并安装。
20. **预载词汇数字后缀与宏开关联动**：① 数字后缀误删——`AliasNameNormalizer` 原 `Regex("[-_ ]?\\d+$")` 把「换名刀2/换复活甲1」紧贴汉字的编号当噪声删除，导致多个宏归一化为同一短语、后者被判 `SKIPPED_CONFLICT`（截图 READY 仅 3/4）；改为 `Regex("[\\s_-]+\\d+$")`，只删带空格/-/_ 分隔的副本序号，名称内在编号保留。② 加载/匹配/冲突逻辑——Grammar 只读 READY 别名并按单字分词写入；Vosk 转写经 `TextNormalizer` 去空格后按 phrase 反查 slot（优先级 控制词 > USER 别名 > GENERATED）；`AliasValidator` 三闸（停用/非法/与保留词或已用短语冲突）先到先得。③ 宏开关接入预载——新增 `AliasPreloader.syncMacroEnabled` 与 `AppContainer.setMacroEnabled`：开关切换先落盘 OverlayStore，再以当前宏名为真源全量重规划——GENERATED 别名按当前名重派生（修复旧错误词「换名刀」在开关切换后被继承）、USER 别名保留用户编辑、关闭宏标 `SKIPPED_DISABLED` 且 unbind 槽位、开启按当前名恢复 READY；新建/改名/导入统一入口 `preloadNewMacro`，整体 replaceAll 按 macroId 去重不残留；`aliasSyncMutex` 串行锁避免开关/新建/编辑并发触发时基于同一快照各自 replaceAll 的竞态。④ 执行反馈去重——`ExecutorChain` 把只读提示从降级循环排除、末尾只生成一次，修复「当前无可用执行链路」重复两次；语音执行动作名改用 binding.phrase（用户说出的别名），与「识别到 X·执行中」同源，避免别名指向另一宏时识别名与失败名出现两个名字。`AliasNameNormalizerTest` / `AliasPreloadPlannerTest` / `ExecutorChainTest` 共新增 7 例回归；全量 60 套件 / 330 用例通过、`assembleDevDebug` 成功安装。真机 UI 开关联动受模拟器 ADB 坐标漂移影响未做端到端点击，逻辑由纯函数单测覆盖。
21. **UI 防抖与长时间持续监听**：① 抖动根因是 `AppViewModel` 每帧把完整 `VoiceMetrics`（coarse/fine/lastUpdateMs/asrScore 高频变化）合进主 `UiState`，导致作战台等页面持续重组。修复为 `VoiceMetrics.runtimeSnapshot()` 只抽取 `audioCapturing/modelVersion/adbConnected`，主 `UiState` 用 `map + distinctUntilChanged` 订阅该低频快照；调试页由 `DebugViewModel.metrics` 直接订阅原始高频指标，既不丢真实判决数据，也不让主页面抖动。② 新增 `VoiceState.CONTINUOUS_LISTEN` 与 `VoiceEvent.ContinuousListeningEnabled/Disabled`：作战台主按钮在「开启一直监听 / 退出一直监听」间切换，3s 指令窗保留为小按钮；持续监听下唤醒词不再打开 3s 窗，命中执行 → 冷却结束自动回到持续监听，未识别/空转写只记遥测并 700ms 后重新武装，避免同一句话被重复消费；C1/C2、游戏离开、生命周期关闭、切手动模式都会清模式。③ 长时间会话边界：退出监听只回到唤醒词监听，不卸载模型/不停麦克风；彻底退出仍走 C1 与语音总开关。`RecognitionPipeline` 在 CMD_WINDOW/CONTINUOUS_LISTEN 都逐帧连续送 PCM，持续模式判决后自动 rearm。`VoiceStateMachineContinuousTest` 6 例 + `VoiceMetricsUiTest` 2 例回归；全量 62 套件 / 338 用例通过、`assembleDevDebug` 成功。

## 文件统计

- Kotlin 源文件与工程文件以工作区实际状态为准；旧的外部辅助执行链路相关源码、AIDL、依赖与文档描述已删除。

## 构建命令

```bash
./gradlew :app:assembleDevDebug
./gradlew :app:testDevDebugUnitTest
```

## 已知风险点

- CI 需能下载 Gradle 8.7 发行版与 Maven 依赖；若网络受限，构建会在依赖解析阶段失败。
- TFLite GPU delegate 在部分机型不兼容，已在 `TfliteEngine` 内 try/catch 降级；实际生效档位需真机调试页确认。
- `owner.spk` 真实加密格式未定，当前按自定义 float32 头格式读取；替换加密容器时需同步调整 `TfliteSpeakerVerifier.loadTemplateIfExists()`。
- 无线 ADB 配对要求目标设备 Android 11+ 且系统提供 TLS 1.3/TLS exporter；本工程 minSdk 29，配对能力按真机环境实时判断，不支持时页面显示 UNSUPPORTED。
- 当前不接受 v2 整包或步骤级 `key` 字段；项目未发布，这是刻意保持的严格兼容边界，旧导出只能重新录制后再导出。
- 命令下发使用 `input tap/swipe/keyevent`，不同 ROM 的设备端实现可能有差异；页内自检只验证 shell 可用，完整点击序列需在目标设备实测。
- Vosk 中文小模型约 50MB，支持 SAF 导入或内置自动下载；AAR 包含 arm64-v8a / armeabi-v7a / x86 / x86_64 的 native 库，真机需验证冷启动加载耗时与首次识别延迟。Grammar 只约束词表，不保证声学误识为零；声纹门控仍独立生效。
- 内置下载依赖 `alphacephei.com` 可用与 HTTP Range 支持；服务端不支持 Range 时退化为单块下载（无分片续传），仍可用 SAF 导入兜底。下载超时/校验失败保留分片，可重试。断点元数据以磁盘分片长度为权威，暂停时最多损失一个 flush 周期（512KB）的进度显示。

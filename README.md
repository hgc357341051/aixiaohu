# 小胡 · 语音控制（Android 自用测试版）

**规格以场控校正为准**：[docs/RUNTIME.md](docs/RUNTIME.md) · 原型 [docs/prototypes/index.html](docs/prototypes/index.html)。旧 ARCHITECTURE / IMPLEMENTATION 文档不作规格。

端侧短指令驱动宏：开听 / 一直听 → 离线 ASR → 执行宏；标准录制工作室；无障碍回放；可选特权增强（Shizuku / 无线 ADB）。
**仅限自有设备与测试账号、学习研究使用，不发布市场、不牟利，风险自担。**

## 功能说明（现行）

- **首页准备度**：悬浮窗 / 无障碍 / 麦克风 / ASR 模型诚实 checklist；未就绪禁止假装「语音运行中」。
- **语音会话**：`VoiceSessionMachine` + 进程级 `VoiceCoordinator`；控制词仅「退出 / 暂停 / 继续」。
- **ASR**：可插拔 `AsrEngine`（Vosk 候选）；`IntentLexicon` 将说法映射到 `macroId`。
- **HUD**：`ControlOrbService` 安全角 Orb（Rail 状态占位，持续迭代）。
- **录制**：`RecordStudio` 五段 Arm→Countdown→Capture→Review→Commit；坐标归一化。
- **回放**：`PlaybackRouter`（自动 / 仅无障碍 / 仅特权）；M1 无障碍可用，特权为增强。
- **安全**：语音真退出卸识别+停麦；强类型输入；不 Hook / 不读内存。

## 构建方式

环境：JDK 17 + Android SDK 35 + Gradle Wrapper 8.7（AGP 8.5.2 / Kotlin 2.4.20 / Compose Compiler 2.4.20）。

```bash
./gradlew :app:assembleDevDebug      # 生成 app/build/outputs/apk/dev/debug/app-dev-debug.apk
./gradlew :app:testDevDebugUnitTest  # JVM 单测：状态机 / 坐标 / 词表 / ADB 命令边界
```

flavor：`dev`（调试页可见）、`gray`、`prod`（隐藏调试页）。

**日常构建请在本地执行**（勿依赖每次 push 的 CI，以节省 GitHub Actions 额度）：

```bash
./gradlew :app:assembleDevDebug
./gradlew :app:testDevDebugUnitTest
```

**CI 仅在发版时触发**：推送匹配 `v*` 的 tag（例如 `v0.2.0` / `v0.2.0-m1`），或在 Actions 里手动 `workflow_dispatch`。  
Tag 构建会上传 APK 并以 **tag 名** 发布 Release（含 `-` 的 tag 标为 prerelease）。手动触发默认只上传 artifact，不发 Release。

## 模型替换说明

1. 将 `wake_l1.tflite`、`wake_l2.tflite`、`cmd.tflite`、`spk.tflite`、`owner.spk` 放入 `app/src/main/assets/models/`。
2. 按真实张量规格修改 `manifest.json`（输入长度、输出维度、dtype），并把 `demo` 改为 `false`。
3. 输出张量顺序约定见各 `Tflite*Classifier.kt` 注释：指令 23 维 = ACTION(3) + OBJECT(14) + CONTROL(5) + REJECT(1)，控制头取第 17–21 维。
4. `owner.spk` 默认格式：`int32 count + int32 dim + count*dim 个 float32`（后续可替换为加密容器）。模板缺失自动走非声纹路径。
5. 若模型加载失败（文件缺失/不兼容/delegate 异常），自动回落到 Demo 引擎，不会崩溃。

## 零训练指令识别（Vosk）

无需训练数据。设置 → 语音识别 → 「零训练指令识别（Vosk）」选择 `Vosk`，并导入 `vosk-model-small-cn-0.22.zip`。应用把模型解压到 `filesDir/vosk-model-small-cn-0.22/`，模型与音频均留在本机。

- Grammar 由控制词、唤醒词和已启用宏短语动态生成；识别结果精确/有限模糊匹配后映射回宏槽位。
- 默认只在唤醒后的 3s 指令窗内开启识别会话；执行、暂停、C1 真退出、关语音立即取消会话。
- 作战台可开启「一直监听」：直接说指令词，命中执行并冷却后自动继续监听，无需反复唤醒或点指令窗；点「退出一直监听」回到唤醒词模式（不卸载模型、不停麦克风），彻底退出仍用「退出」/C1/语音总开关。长时间对局会增加耗电与发热，建议休息时退出监听。
- 高频识别分数只供调试页观测，主页面只订阅低频运行时状态，避免开启指令窗或持续监听时作战台等页面抖动。
- 模型缺失、导入失败或会话异常时自动回退原分类头，Demo/TFLite 行为不变。
- 导入 ZIP 会先关闭语音，避免替换模型文件与 native 模型竞争。
- 内置自动下载：设置页「内置自动下载」用多线程分片下载模型，支持断点续传、暂停/继续、失败重试、取消；完成后点「安装已下载模型」。服务端不支持 Range 时退化为单块下载；SAF 手动导入始终可用作兜底。下载文件仅存于 app 私有目录。
- 不上传音频；埋点只记录 `asr/*` 事件名，不记录转写文本。

## 红脚本名称语音指令词

导入红脚本（宏文件）后，应用按脚本文档名/文件名自动生成语音指令词并预加载：用户在宏面板确认或编辑短语，唤醒后说出该指令词即调用对应宏。

- 预加载只在本地准备 Grammar 与绑定，不会提前打开识别器或麦克风。
- 停用的宏跳过预加载并撤销其 Grammar 绑定；宏重新启用后按槽位情况恢复。
- 与唤醒词/控制词冲突、短语重复、名称非法的候选会被跳过并给出原因；语音槽位 0..13 用尽时标记失败。
- 匹配优先级：控制词 > 用户编辑的别名 > 脚本名派生别名；精确匹配优先于有限模糊匹配。
- 取消某条别名会释放其槽位；删除宏会联动清理别名。

## 内嵌 ADB 输入链路

应用使用 `com.flyfishxu:kadb:1.3.0` 直接实现 ADB 客户端协议，**不依赖任何外部辅助应用，也不依赖 PC 上的 adb**。

1. 在目标设备开启「开发者选项 → 无线调试」。
2. 通过「使用配对码配对设备」取得**配对端口**与 6 位配对码，在本应用「设置 → 无线 ADB 连接」中发起配对。
3. 配对成功后回到无线调试主页，读取「IP 地址:端口」中的**连接端口**（与配对端口是两个不同端口；每次开关无线调试或重连 WiFi 后都会变化），填入后点「连接」。连接时用 `echo __adb_ok__` 验证 shell 可用，再点「自检」发送一次 HOME 键确认。
4. 配对/连接地址默认取本机局域网 IPv4（通过 `ConnectivityManager` 的 `LinkProperties` 获取，失败时遍历网卡，最后才降级 `127.0.0.1`），可手动修改。
5. 应用把 ADB 证书与主机私钥持久化在 `filesDir/adb_host_cert.der` 和 `filesDir/adb_host_key.der`，配对成功后跨重启仍可重连；配对码本身不保存。
6. 连接失败会清理连接对象与端点，页面「当前连接端点」只在 shell 探活通过时显示；「已配对端点」单独展示，不代表链路可用。

| 强类型命令 | 下发模板 | 约束 |
|---|---|---|
| `Tap(x, y)` | `input tap x y` | x/y 必须在真实屏幕范围内 |
| `Swipe(..., durationMs)` | `input swipe x1 y1 x2 y2 durationMs` | 时长 0–10000ms |
| `KeyEvent(keyCode)` | `input keyevent keyCode` | 仅 HOME(3) / BACK(4) / ENTER(66) |

安全边界：没有字符串命令入口；命令动词由固定模板决定，参数均为校验后的整数；不提供 `sh -c`、不 Hook、不注入代码、不反射隐藏 API、不读取设备私有数据。执行器一旦真正派发过点击，失败时标记 `attempted=true`，执行链停止降级重放，避免重复点击。

## App 内置批量导出 / 导入 / WebDAV 备份

项目未正式发布，当前只接受下列格式：

| 用途 | `format` | 版本 | 说明 |
|---|---|---|---|
| 整包备份 / 还原 | `voice-control-script-bundle` | `schemaVersion=3` | 全部悬浮按钮、悬浮球、宏、按键绑定、控制模式与悬浮窗开关 |
| 宏级导出 / 导入 | `voice-control-macro-bundle` | `schemaVersion=1` | 只含选中的宏及指向它们的按键绑定 |

宏编辑数据使用 `MacroDocument` v3。旧 v2 备份、旧宏 token、步骤级 `key` 字段、旧按钮 token、旧 DataStore key、旧控制模式和旧版本备份一律拒绝，不执行迁移或降级。

入口：

- **宏列表**：勾选导出、导出当前、导入新宏、导入到此、整包备份、WebDAV 备份、宏开关、按键绑定、运行/编辑/删除。
- **设置 → 高级 → 脚本备份 / 还原**：整包导出、批量导入、WebDAV 备份/校验/还原。

功能完全在 App 内完成，不依赖 Python 脚本、adb 广播或外部接收器。

### 宏级导出与导入

- **导出所选 / 导出当前 / 单项导出**：按 `voice-control-macro-bundle` v1 写出选中宏和指向它们的按键绑定，不影响其它宏。
- **导入新宏**：可一次选择多个宏文件；所有文件先逐个校验，任一失败则整批取消。目标宏 id 冲突时自动分配新 id，并把该宏的按键绑定一起重映射。
- **导入到此**：每个文件必须只含 1 个宏；保留目标宏 id 与悬浮按钮位置，只替换名称、步骤、启用状态和绑定。
- 宏文件落在 `Android/data/com.aixiaohuadb/files/backups/export/`，导入前会复制到 `.../backups/import/` 再校验，不读取应用私有目录之外的路径。

### 整包备份与批量导入

- **整包备份**：把全部宏、悬浮按钮、悬浮球、按键绑定、控制模式和悬浮窗开关写成一个 v3 JSON 备份包。
- **批量导入备份文件**：通过系统文件选择器一次选择多个 `.json` 备份。所有文件先逐个解码校验；任意一个失败则整批取消，不改动当前数据。全部通过后按选择顺序恢复，最后一个备份包生效（整包格式无法按宏合并）。

### WebDAV

WebDAV 使用 GitHub 开源库 [sardine-next](https://github.com/XayahSuSuSu/sardine-next) `1.0.2`（OkHttp WebDAV 客户端，基于 sardine-android 的维护分支），依赖通过 JitPack 引入。推荐选择它的原因是 API 覆盖 `MKCOL` / `PUT` / `GET` / Basic Auth、接入成本低，且比原 sardine-android 分支更新更集中。

页面字段：

| 字段 | 说明 | 默认值 |
|---|---|---|
| WebDAV 目录 URL | http(s) 绝对地址，填写目录本身 | 无 |
| 用户名 / 密码 | Basic Auth；使用抢占式认证；密码不写诊断日志 | 可为空 |
| 远端文件名 | 支持 `{timestamp}` 占位符 | `latest.json` |

配置保存在应用私有 DataStore。操作按钮：

- **备份到 WebDAV**：先按当前格式生成本地导出，再尝试 `MKCOL`（目录已存在会忽略 405），最后 `PUT`。
- **仅校验远端**：`GET` 后只做格式、checksum、计数与引用校验，不覆盖当前配置。
- **从 WebDAV 还原**：校验通过后一次性替换内存状态、立即落盘，并按备份中的开关重建/停止悬浮服务。
- 宏列表中的 **WebDAV** 按钮在未配置时会跳转到设置页填写配置。

### 结果与一致性

页面用状态条和操作明细展示每个文件的宏数、按钮数、错误原因以及是否最终应用；失败原因同时写入诊断日志，但不含密码或备份正文。

一致性保证：备份包包含语义字段 SHA-256 校验和与按钮/宏计数；格式为当前版本且不允许未知字段；宏 id 不得重复；按钮引用的宏必须存在；按键绑定必须指向包内存在的宏；宏开关、控制模式与布尔字段类型严格校验。宏编辑页拒绝未知字段，包括已废弃的步骤级 `key`。导入先整包校验，再一次性替换内存状态并立即落盘，避免半量导入。

### 验证

```bash
./gradlew :app:testDevDebugUnitTest
./gradlew :app:assembleDevDebug
```

单元测试覆盖整包备份、宏级传输、旧格式拒绝、篡改检测、按键绑定引用校验、延迟覆盖、录制去重（含转发回灌屏蔽）与 WebDAV 地址/文件名处理；真机需验证导出分享、系统文件选择器多选导入、WebDAV 备份/仅校验/还原、还原后的悬浮服务状态，以及按键映射是否拦截系统音量/媒体键。

## 安全与合规声明

- 模拟点击可能违反游戏协议导致封号；仅限自有设备、测试账号、学习研究，风险自担。
- 不读内存、不注入、不 Hook、不绕反作弊；不模拟透视/自瞄/走位。
- 退出语音（`C1`）为真实退出：模型卸载、麦克风释放，任何语音都无法恢复；只能通过悬浮球/通知栏/设置页手动恢复。
- 声纹模板与语音数据仅存本机、不上传；删除模板即退回非声纹路径。

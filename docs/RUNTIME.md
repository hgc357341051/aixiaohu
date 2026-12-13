# 小胡运行时规格（唯一真源）

旧 README 宣称、ARCHITECTURE / IMPLEMENTATION / REBUILD_PLAN、注释里的「已接入」、
未接线的 VoiceCoordinator / PlaybackRouter / ControlOrb 空动作 **一律不作规格**。
以本文件 + 当前可调用代码为准。

## 产品目标

短指令 → 执行宏；能录宏、改宏、回放。ADB 注入为可选增强。音频默认不出设备。

## 单轨架构

| 模块 | 职责 |
|------|------|
| `OverlayHost` | 唯一游戏内悬浮宿主（FGS）：Orb + 控制面板 + 每个脚本/组合各自的悬浮按钮（pin）+ 录制条 + 语音状态条；每个窗口都有独立开关 |
| `RunDispatcher` | 悬浮按钮 / 脚本列表 / 组合共用的串行执行队列；再点同一按钮 = 停止，最多排 3 个，任一失败清空队列 |
| `RecordSession` | 唯一录制会话：Idle→Arming→Countdown→Capturing⇄Paused→Review→Idle |
| `MacroRepository` | 宏真源：`MacroDocument`/`MacroStep`（归一化）+ 说法；无产品层 14 槽 |
| `OverlayPinStore` | 悬浮窗唯一真源：pin（脚本/组合 × 轨上/独立）、组合、总开关与各窗口开关 |
| `VoiceRuntime` | 唯一语音会话：Off / ListenWindow / Continuous / Executing / Paused；命中 `macroId` |
| `PlaybackEngine` | 回放：与 `ExecutorChain` 一致（自动 ADB→无障碍 / 仅无障碍 / 仅 ADB） |
| `AdbClient` | 无线配对与连接；不与「已配对」混淆为「可注入」 |

## 悬浮窗（OverlayHost）

- **每个脚本/组合各自一个按钮**（`OverlayPin`）。宏库里每个脚本三态：不显示 / 轨上 / 独立。
  - 轨上：出现在 Orb 控制面板的「轨上脚本」区；独立：游戏里一个独立的小悬浮窗，点一下直接运行。
  - 组合（`MacroCombo`）：多个脚本按顺序执行，每项后可设间隔毫秒，适合王者荣耀换装等连续操作；同样可设为轨上/独立。
- Orb：可拖动；单击展开面板，长按进入**布局编辑**（拖动改位置、轻点切换大小、长按移出）。
- 面板：录制 / 语音 / 脚本列表 / 编辑布局 / 打开小胡 / 停止脚本 + 轨上脚本。内容超出高度时可**滚动**；横屏自动 4 列、竖屏 2 列；点面板外部自动收起。
- 「脚本列表」抽屉：列出全部可运行脚本与组合，点一下直接运行，不必先设置悬浮按钮。
- **所有悬浮窗都有开关**：总开关、Orb、录制条、语音状态条、每个脚本按钮各自一个（App「悬浮窗管理」页，也可游戏内长按移出）。关总开关 = 全部隐藏，服务退出。
- 执行：`RunDispatcher` 串行；同一按钮再点 = 停止；运行中点别的 = 排队（≤3）；失败清队列。回放期间 `PlaybackGate` 只让与脚本点击区域相交的悬浮窗临时不可触摸，其余仍可点。
- 状态来源：`OverlayPinStore.prefs`（开关）+ `RecordSession.draft`（录制）+ `RunDispatcher`（运行）+ 语音生命周期；服务按这些状态渲染，无第二套 UI。
- 录制中不显示 Orb/脚本按钮，也禁止运行脚本。权限丢失 / 总开关关闭 → 服务停止。
- 前台通知为最低重要度（无状态栏图标），提供「隐藏悬浮窗」「停止脚本」动作。

## 录制（RecordSession）

- App「宏→录制」与 Orb「录」调用同一 `start()`。
- **首选：ADB `getevent` 旁路采集**（`AdbGeteventCaptureSession`）：不放任何覆盖层、不转发，手指触摸直达游戏，点商店就立刻打开商店；录制条（暂停 / 完成 / 取消）是独立小窗，其区域通过 `RecordExclusion` 排除，不会把「完成」录成一步。
- **备用：无障碍实时转发**（`AccessibilityRecorder`）：按下即用 `willContinue` 笔画实时注入给游戏，不再「吞触摸、抬手后补点」；暂停 = 录制层不可触摸、不记步。
- `PreferredCaptureSession` 先试 ADB，不可用时自动降级并提示「ADB 采集不可用…已切换到兼容模式」。
- Review **只在 App**：步骤列表 + 名称 + 说法 → 写入 MacroRepository。
- 无悬浮命名窗、无 pending 双路径、无未接线 HiFi 占位冒充能力。

## 宏库

- 列表 / 底栏（运行·编辑·说法·导出·删除）/ 步骤精修；每行自带悬浮窗三态（不显示 / 轨上 / 独立）。
- 「组合」页签：新建/编辑/删除组合（有序脚本 + 间隔），同样可设为轨上/独立。
- 说法：`phrase → macroId`；控制词仅「退出 / 暂停 / 继续」。
- 废除产品层 14 槽与按键映射混装 Tab；备份仅设置高级。
- 步数软提示 40，硬截断 200。
- 导入后强制确认说法或显式跳过。
- 落盘以 `MacroStep` 为编辑真源；回放时再映射执行坐标。

## 语音（VoiceRuntime）

- 过渡引擎：Vosk small-cn（收编为 `AsrEngine` 实现）；**默认识别源 Vosk**，未装模型时「开听/一直听」硬阻断并引导下载。
- 下一代候选：Sherpa-ONNX Zipformer 中文流式（端侧）。
- 淘汰对 TFLite 23 维分类头 / 槽位绑定的产品依赖；Demo/分类头仅 debug。
- **禁止**因语音态变化强制 `navigate` 回首页。
- 状态可见性：语音启动后出现常驻通知（状态栏图标）与游戏内语音状态条，下拉快捷开关里有「小胡语音」磁贴；
  **退出语音**（会话 Off）会同步关闭生命周期，通知 / 状态条 / 磁贴立即消失。
- 产品面：`VoiceSessionMachine`（Off / IdleReady / ListeningWindow / Continuous / Executing / Paused）。
  首页「开听 / 一直听」**只**推进会话机；`RecognitionPipeline` 经 `RecognitionListenMode`
  （会话态映射）武装 ASR。ASR 命中 → `VoiceCoordinator.onMacroHit` → Executing →
  `executeMacro` → ExecFinished。控制词优先会话协调器（暂停/继续/退出）。
  单次听窗超时对齐 `DecodeConfig.cmdWindowS`（回 IdleReady，不停麦）。
- **遗留 `VoiceStateMachine`（quarantined，未删）**：生命周期 `enterVoiceMode`、
  CLASSIFIER/debug 唤醒→窗（仅当会话 Idle 时 OR 进听窗）、`ControlActionHandler`
  槽位 `SideEffect.Execute` 回退、AppViewModel/通知调试注入。**禁止**产品 CTA 再双写
  `WakeVerified` / `ContinuousListeningEnabled`。删机条件：生命周期与 debug 副作用
  迁出会话协调器、槽位 Execute 退役后。

## 宏步骤节奏

- **真源**：每步 `MacroStep.delayBeforeMs`（编辑器文案「步后间隔」）→ 回放映射为 `ExecStep.delayAfterMs`（本步派发成功后的间隔）。字段名历史遗留，语义是步后而非步前。
- **开场等待**：用显式 Wait 步；不要依赖首步「步后间隔」（它等在首点之后）。
- **编辑器批量**：顶部快捷芯片 / 自定义秒数可统一改写**当前脚本**各步间隔，二次确认后只改内存步骤，需点「保存」落盘；其它宏不变。
- **禁止**跨宏静默运行时延迟覆盖；不设全局 Settings 延迟旋钮。若将来做宏级 `playbackSpeed`，须在本文件写明默认 1.0、只缩放等待、与预算的关系——当前未实现。
- **单字段上限**：`MAX_DELAY_MS` = 60s（编解码 / UI / 执行器共用）。
- **整段预算**：`executionBudgetMs` = Σ(步延迟 + 手势时长) + 5s，保底 10s，默认上限 10 分钟（`DEFAULT_EXECUTION_BUDGET_CAP_MS`）；调用方可传入更大 `maxBudgetMs`。合法长宏按求和计时，不再被 60s 硬顶杀掉。

## ADB / 回放

- 设置「增强注入」三态：未配对 / 已配对未连接 / 已连接（探活通过）。
- 向导：配对 → 读取**连接端口** → 连接 → 自检 HOME。
- 回放策略必须驱动真实执行链；删除不接线的 PlaybackRouter 策略面与 Shizuku 假优先文案。

## App IA

三 Tab：首页（准备度 + 开听/录制）· 宏 · 设置（模型 / 悬浮窗管理 / 增强注入 / 权限；备份进高级）。
App 浅色工具风；游戏内深色半透明 HUD（OverlayHost 独立色，不跟 Compose Theme）。
增强注入页为分步向导（准备 → 配对 → 连接 → 验证），高级区收起 raw/审计/环境。
声纹在设置「高级」且默认关；未注册不挡语音；UI 不展示未标定接受率/冒认率等假指标。
WebDAV 密码以 AES-GCM（AndroidKeyStore）密文存 DataStore，明文不落盘。

## CI

仅 `v*` tag 或 `workflow_dispatch`。

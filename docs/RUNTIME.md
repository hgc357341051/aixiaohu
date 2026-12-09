# 小胡运行时规格（唯一真源）

旧 README 宣称、ARCHITECTURE / IMPLEMENTATION / REBUILD_PLAN、注释里的「已接入」、
未接线的 VoiceCoordinator / PlaybackRouter / ControlOrb 空动作 **一律不作规格**。
以本文件 + 当前可调用代码为准。

## 产品目标

短指令 → 执行宏；能录宏、改宏、回放。ADB 注入为可选增强。音频默认不出设备。

## 单轨架构

| 模块 | 职责 |
|------|------|
| `HudHost` | 唯一游戏内悬浮（FGS）：Orb + 竖轨 + 收藏 Peek≤4；无大面板、无第二套球 |
| `RecordSession` | 唯一录制会话：Idle→Arming→Countdown→Capturing⇄Paused→Review→Idle |
| `MacroRepository` | 宏真源：`MacroDocument`/`MacroStep`（归一化）+ 说法 + 收藏；无产品层 14 槽 |
| `VoiceRuntime` | 唯一语音会话：Off / ListenWindow / Continuous / Executing / Paused；命中 `macroId` |
| `PlaybackEngine` | 回放：与 `ExecutorChain` 一致（自动 ADB→无障碍 / 仅无障碍 / 仅 ADB） |
| `AdbClient` | 无线配对与连接；不与「已配对」混淆为「可注入」 |

## 悬浮窗（HudHost）

- 角标 Orb：拖拽吸附；单击展开竖轨，再点收起。
- 竖轨固定：听 / 录 / 跑（当前或首个收藏）/ 回 App。
- 收藏 Peek：宏库星标最多 4 个。
- 禁止游戏内完整宏管理；管理只在 App「宏」Tab。
- 状态：`Stopped → Ready → RailOpen → (RecordingChrome|RunningFeedback) → Ready`；权限丢失 → `Stopped`。
- 录制中禁止跑宏；回放时透传避免点到自身。

## 录制（RecordSession）

- App「宏→录制」与 Orb「录」调用同一 `start()`。
- 默认通道：无障碍覆盖层（`AccessibilityRecorder`：记步+转发+暂停透传）。
- 增强通道：ADB `getevent` 仅显式开启且探测成功；同一 Session 禁止双实例。
- Review **只在 App**：步骤列表 + 名称 + 说法 → 写入 MacroRepository。
- 无悬浮命名窗、无 pending 双路径、无未接线 HiFi 占位冒充能力。

## 宏库

- 列表 / 底栏（运行·编辑·说法·收藏·导出·删除）/ 步骤精修。
- 说法：`phrase → macroId`；控制词仅「退出 / 暂停 / 继续」。
- 废除产品层 14 槽与按键映射混装 Tab；备份仅设置高级。
- 步数软提示 40，硬截断 200。
- 导入后强制确认说法或显式跳过。
- 落盘以 `MacroStep` 为编辑真源；回放时再映射执行坐标。

## 语音（VoiceRuntime）

- 过渡引擎：Vosk small-cn（收编为 `AsrEngine` 实现）。
- 下一代候选：Sherpa-ONNX Zipformer 中文流式（端侧）。
- 淘汰对 TFLite 23 维分类头 / 槽位绑定的产品依赖。
- **禁止**因语音态变化强制 `navigate` 回首页。

## ADB / 回放

- 设置「增强注入」三态：未配对 / 已配对未连接 / 已连接（探活通过）。
- 向导：配对 → 读取**连接端口** → 连接 → 自检 HOME。
- 回放策略必须驱动真实执行链；删除不接线的 PlaybackRouter 策略面与 Shizuku 假优先文案。

## App IA

三 Tab：首页（准备度 + 开听/录制）· 宏 · 设置（模型 / HUD / 增强注入 / 权限；备份进高级）。
App 浅色工具风；游戏内深色半透明 HUD。

## CI

仅 `v*` tag 或 `workflow_dispatch`。

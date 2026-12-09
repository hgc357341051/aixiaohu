# 小胡运行时规格（以代码与本文件为准）

旧 `ARCHITECTURE.md` / `IMPLEMENTATION.md` / `REBUILD_PLAN.md` / game-ops HTML **不作规格**。

## 产品目标

说出短指令 → 执行宏；能录宏、改宏、回放。特权注入可选增强。

## 分期

| 阶段 | 内容 |
|------|------|
| M1 | Orb HUD、指令窗/一直听、可插拔 ASR、进程级 VoiceCoordinator、标准录制五段、无障碍回放 |
| M2 | PrivilegedInput（Shizuku 优先 / Kadb 备选）+ PlaybackRouter |
| M3 | 唤醒词、ASR 引擎升级 |
| M4 | 高保真录制、备份打磨 |

## 核心模块

- `voice.session.VoiceSessionMachine` + `voice.VoiceCoordinator`（Application scope 消费副作用）
- `asr.AsrEngine` + `asr.IntentLexicon`（phrase → macroId；控制词：退出/暂停/继续）
- `hud`：Control Orb + Session Rail；收藏来自宏库（最多 4）
- `recordstudio`：Arm → Countdown → Capture → Review → Commit；标准捕获 = 无障碍覆盖层（`AccessibilityRecorder`），暂停=透传不记步；M4 高保真另入口
- `playback.PlaybackRouter` + `link.PrivilegedInput`
- **宏库**：列表 / 底栏操作（运行·编辑·说法·收藏·导出·删除）/ 步骤精修；无 14 槽、无按键映射混装、无备份 Tab

## 宏管理

- 真源：`OverlayStore.macros` + `ScriptAlias`（说法）+ `MacroFavoritesStore`
- UI 编辑用 `MacroStep`（归一化），落盘仍经 `MacroAdapter` ↔ `ExecStep`
- 步数软提示 40，硬截断 200（防失控，非产品神话）
- 导入后强制确认说法或显式跳过

## 坐标

宏步骤使用归一化坐标 `0..1`，回放按当前 Display 还原。

## CI

仅 `v*` tag 或手动 `workflow_dispatch`。日常本地 `./gradlew assembleDevDebug testDevDebugUnitTest`。

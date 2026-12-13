# 小胡 · 语音控制（Android 自用测试版）

**唯一规格**：[docs/RUNTIME.md](docs/RUNTIME.md) · 原型 [docs/prototypes/index.html](docs/prototypes/index.html) · ASR [docs/ASR.md](docs/ASR.md)

端侧短指令驱动宏：开听 → 离线 ASR → 执行宏；唯一录制会话；无障碍回放；可选 ADB 增强注入。
**仅限自有设备与测试账号、学习研究使用，不发布市场、不牟利，风险自担。**

## 现行能力（以代码为准）

- **HudHost**：唯一游戏内 Orb + 竖轨（听/录/跑/App）；收藏 Peek 未实现，不以产品能力宣称
- **RecordSession**：Idle→倒计时→采集→回看→保存；App 与 Orb 同事
- **宏库**：列表 / 说法 phrase→macroId / pin 三态；无产品层 14 槽
- **回放**：`ExecutorChain`（自动 ADB→无障碍 / 仅无障碍 / 仅 ADB）
- **ASR 过渡**：产品默认 Vosk small-cn；分类头仅 debug；下一代候选 Sherpa-ONNX Zipformer

## 构建

JDK 17 + Android SDK 35 + Gradle Wrapper。CI 仅 `v*` tag 或 `workflow_dispatch`。

```bash
./gradlew :app:assembleDevDebug
./gradlew :app:testDevDebugUnitTest
```

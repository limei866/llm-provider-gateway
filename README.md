# LLM Provider Gateway

应用开发者通过统一 CLI 提交消息，由网关选择 Provider、控制时间预算、转换协议，得到统一响应或明确错误。基础能力是本地 Mock；独立扩展 completion 把 messages 转成 prompt，调用 HTTP 上游并归一化结果。

版本：0.1.0 开发候选。仓库：https://github.com/limei866/llm-provider-gateway 。

A 侧基线为 main 的 `75b5fa3`（PR #23）；B 侧在此基础上实现 Provider、模拟上游和扩展验证。A 侧基线的真实 CI 成功记录：[run 47827489741](https://github.com/limei866/llm-provider-gateway/actions/runs/47827489741)。该记录不代表新增 B 侧代码已通过远端 CI；本分支需提交后重新运行。

## 用户、场景与范围

目标用户是需要在脚本中切换模型服务协议的应用开发者。输入为一条文本或 messages JSON；核心校验、选路并调用 Provider；输出 text、finishReason、usage、providerId、latencyMs、requestId。失败输出 code、message、retriable、providerId 和非零退出码。

Mock 在本地根据消息生成确定性回复；completion 通过真实 HTTP 请求适配另一种协议。本地模拟上游按输入 prompt 生成可核对的回复，用于验证协议，不提供真实模型推理。

本次不做真实模型鉴权、流式输出、HTTP 网关入口、多轮工具调用、数据库、热加载、多租户、计费、复杂路由、管理后台或云部署。

## A 侧 / B 侧负责范围

A 为同伴，B 为本次扩展开发者；姓名和学号由成员本人填写。下面是模块责任边界，不代替实际 Commit、Review 和 AI 核验记录。

| 范围 | A 侧：核心与入口 | B 侧：Provider 与扩展验证 |
| --- | --- | --- |
| 公开接口 | gateway-spi 的数据结构、LlmProvider、ProviderContext、错误约定及兼容策略 | 根据公开 SPI 实现扩展；接口问题提交 A 侧审查，不自行改签名 |
| 核心实现 | gateway-core：配置、PluginLoader、ProviderRegistry、GatewayService、超时及重试 | 不引用 core 内部类；通过公开接口接入和验证 |
| 用户入口 | gateway-cli：参数解析、输入文件、渲染、日志、退出码 | 提供真实 Provider、请求样例和完整调用验收；必要时补充 CLI 集成测试 |
| 基础 Provider | 核心提供发现与调用能力 | gateway-provider-mock：补齐内置基础能力、故障注入及测试 |
| 独立扩展 | 提供插件目录装配机制 | gateway-provider-completion：messages→prompt、HTTP、响应/错误映射、SPI 注册和测试 |
| 本地上游 | — | mock-upstream-server：normal/slow/malformed/error500，独立可执行 JAR |
| 测试 | 原有配置、加载、注册、调度和 CLI 测试 | gateway-provider-contract-test、两个 Provider 测试、HTTP 集成测试、发行物验收及故意错误实验 |
| 构建与质量 | 父 POM、Checkstyle、Maven Wrapper、Shade、CI、scripts/build-dist.ps1、bin 启动器 | 四个 B 侧模块 POM、samples、scripts/build-b-dist.ps1、verify-b-side.mjs、mutation-b-side.ps1 |
| 文档与交付 | 核心和 CLI 设计说明、最终发布组织 | README 的 B 侧接入/演示/验证说明、扩展行为说明；双方共同核对最终文档与发行物 |
| 交叉审查 | 审查 B 的协议映射、失败处理、测试和依赖边界 | 审查 A 的参数边界、超时、错误处理或插件接口，并留下具体意见 |

本次 B 侧保持 gateway-core/src/main、gateway-spi/src/main、gateway-cli/src/main 不变。CLI 的 ProvidersCommandTest 做了接入配套调整：原有列表测试显式禁用真实 Mock，并增加通过既有 CLI 调用真实 Mock 的断言；不是修改生产路由来接入扩展。

## 快速开始

环境：JDK 17+、Maven 3.9+。确保终端的 `java -version` 与 Maven 使用的 Java 都满足要求；Windows 可先将 JAVA_HOME/bin 放到 PATH 首位。运行发行物只需 JDK，不需要 IDE 或 Maven。首次构建需要下载依赖，本地样例运行不需要外网。

以下命令在工程根目录的 PowerShell 执行：

```powershell
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
mvn -B -ntp clean verify
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-b-dist.ps1
.\dist\b-side\bin\gateway.cmd providers --json
.\dist\b-side\bin\gateway.cmd chat --message "hello" --json
.\dist\b-side\bin\gateway.cmd chat --request samples/request.json --provider mock --json
```

打包器复用 A 侧的 scripts/build-dist.ps1，再补入模拟上游 JAR、样例和许可说明；输出限定在项目 dist 的子目录，重建时只替换指定的子目录。默认发行目录 dist/b-side 包含：

```text
bin/       gateway.cmd、gateway.sh
lib/       gateway-cli-0.1.0-all.jar、mock-upstream-server-0.1.0-all.jar
plugins/   gateway-provider-completion-0.1.0.jar
config/    gateway.yml
samples/   request.json、timeout.json
README.md、LICENSE、THIRD-PARTY-NOTICES.md
```

单条 hello 的 Mock 输出 text 为 `[mock] 收到 1 条消息，最后一条：hello`，finishReason 为 stop，providerId 为 mock。两次回复文本一致，requestId 和 latencyMs 可以不同。

`--message` 与 `--request` 必须且只能提供一个。生成参数写在请求 JSON 中：maxTokens、temperature、timeoutMs；当前 A 侧 CLI 没有 `--max-tokens` 或 `--timeout-ms` 参数。role 支持 SYSTEM、USER、ASSISTANT。成功 JSON 写 stdout，运行错误 JSON 写 stderr。用法错误返回 2，请求非法 3，Provider 不存在/禁用 4，上游失败/畸形响应 5，超时 6，配置/内部错误 7。

## 核心与独立扩展

| 模块 | 职责 | 依赖边界 |
| --- | --- | --- |
| gateway-spi | 公开数据结构和接口 | 不依赖任何实现 |
| gateway-core | 配置、发现、注册、调度 | spi 和公共库 |
| gateway-cli | 用户入口和输出 | core、spi、运行时 Mock |
| gateway-provider-mock | 本地确定性基础能力 | spi；测试依赖契约库 |
| gateway-provider-completion | 独立 HTTP 协议适配器 | 生产依赖只有 spi、Jackson，均由宿主提供；不依赖 core |
| gateway-provider-contract-test | ProviderContract 共用测试 | spi、JUnit；不随运行制品发布 |
| mock-upstream-server | 本地 completion 协议模拟服务 | JDK HttpServer、Jackson |

设计背景见 [docs/DESIGN.md](docs/DESIGN.md) 与 [docs/DESIGN.docx](docs/DESIGN.docx)。原设计中的 Mock 用量估算应以当前公开 Usage 契约和本文为准：未知为 0。最终设计文档由 A/B 共同同步核对。

独立构建扩展（不构建 core 或 CLI；会构建 SPI、契约库和测试使用的模拟服务）：

```powershell
mvn -B -ntp -pl gateway-provider-completion -am package
```

扩展提供 `META-INF/services/io.llmgw.spi.LlmProvider`，核心使用 ServiceLoader 发现。扩展 JAR 不打入宿主，放入 plugins 后下次启动生效。允许重启，不需要改核心源码或重新打包宿主；不支持热加载。独立 JAR 由当前宿主提供 SPI 1 和 Jackson 2.17.1。

### 同一请求的接入前后演示

打包后默认已经放入 completion，先暂时移出发现范围：

```powershell
Move-Item dist/b-side/plugins/gateway-provider-completion-0.1.0.jar dist/b-side/plugins/completion.disabled
.\dist\b-side\bin\gateway.cmd providers --json
.\dist\b-side\bin\gateway.cmd chat --request samples/request.json --provider mock --json
# 列表只有 mock；text 为 [mock] 收到 2 条消息，最后一条：Explain gateway
Move-Item dist/b-side/plugins/completion.disabled dist/b-side/plugins/gateway-provider-completion-0.1.0.jar
```

终端一在工程根保持模拟上游运行：

```powershell
java -jar dist/b-side/lib/mock-upstream-server-0.1.0-all.jar --port 8099 --mode normal
```

终端二在工程根运行：

```powershell
.\dist\b-side\bin\gateway.cmd providers --json
.\dist\b-side\bin\gateway.cmd chat --request samples/request.json --provider completion --json
```

列表出现 mock、completion；同一份 request.json 通过另一协议得到 text `[completion] SYSTEM: Be concise.\nUSER: Explain gateway`（JSON 中的换行为转义形式），finishReason 为 stop，usage 为 7 / 5。

适配器发送 `model`、将每条消息折为 `ROLE: content` 并以换行连接成 `prompt`，可选映射 maxTokens→max_tokens 和 temperature。响应映射 choices[0].text→text、finish_reason→finishReason、usage 的两个字段；缺失用量为 0，字段错误、负数或溢出视为 INVALID_RESPONSE。上游 429/5xx 可重试，其他非 2xx 不可重试。

### 禁用和失败行为

将发行目录 config/gateway.yml 中 providers.completion.enabled 设为 false：列表隐藏它，显式调用报 PROVIDER_DISABLED（4）。移除 JAR 后报 PROVIDER_NOT_FOUND（4）。默认 mock 仍然可用。

停止模拟上游后，换模式启动：

| --mode | 调用方式 | 预期 |
| --- | --- | --- |
| normal | --request samples/request.json --provider completion | 成功，exit 0 |
| slow | --request samples/timeout.json --provider completion | TIMEOUT，exit 6；请求预算 500ms，上游默认等待 5000ms |
| malformed | --request samples/request.json --provider completion | INVALID_RESPONSE，exit 5 |
| error500 | --request samples/request.json --provider completion | UPSTREAM_ERROR，retriable=true，exit 5 |

模拟服务只监听 127.0.0.1；支持 --port 0，首行打印 PORT=实际端口。其回复根据 prompt 变化，usage 7/5 是协议测试用模拟值，不代表真实模型计费。

Mock 支持 providers.mock.delayMs 和 failMode（none/timeout/malformed/error500）。Mock 没有真实分词器：usage 两项为 0 表示未知，maxTokens 仅按 Unicode 字符截断并置 finishReason=length。

## 测试、质量检查与 B 侧验收

```powershell
mvn -B -ntp clean verify
# 先打包，再运行真实 JAR 验收；该辅助脚本需要 Node.js 22+
node scripts/verify-b-side.mjs
# 故意错误实验：只修改 dist 内的临时副本
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/mutation-b-side.ps1
```

A 侧已有 66 条测试。B 侧补充 Mock 的契约/确定性/截断/Unicode/故障测试、completion 的契约与真实 HTTP 集成测试、模拟上游输入校验测试，以及真实 Mock 的 CLI 接入测试。所有 JUnit 测试均通过 Surefire 随 verify 执行；目前没有 Failsafe 测试执行配置。

ProviderContract 被两个 Provider 的测试继承，实际检查元信息、统一成功响应、上游错误和耗尽预算。completion 集成测试启动随机端口 HTTP 服务，断言真实收到的 prompt、model、max_tokens、temperature 和实际解析的文本、结束原因、usage；覆盖 400/401/429/500、慢响应、畸形 JSON、缺失/非法字段和未知用量。

verify-b-side.mjs 在隔离副本中启动实际 CLI JAR 与模拟上游 JAR，核对同一样例两种 Provider、单行中文 JSON、接入/禁用/移除、上游 500/畸形/超时；装卸前后比较宿主 JAR 的 SHA-256。副本保留在 dist/b-acceptance-*，不会改原发行目录。

mutation-b-side.ps1 在临时副本中把 finish_reason 映射改成固定 done，要求 successfulCallUsesUnifiedResponse 的具体断言失败；恢复后重跑通过。它核对实际测试报告，不把网络或编译失败误当作实验成功，不修改生产源码。

Checkstyle 已由 A 侧绑定 verify：缩进、行宽、无通配 import、末尾换行、无 tab、类型/文件名、空 catch，以及 core/spi 禁控制台输出。当前 CI 执行 verify 和 CLI --help；新增 B 侧代码的远端成功状态需在本分支提交后确认。

本次 B 侧本地核验（2026-12-07，Windows / Maven 3.9.10 / JDK 21）：

| 核验 | 实际结果 |
| --- | --- |
| Maven verify | 88 条测试通过，0 失败；所有模块 Checkstyle 0 违规 |
| 独立构建 completion | 通过；构建链为父工程、SPI、契约库、模拟上游、completion，不含 core/CLI |
| 故意错误实验 | finish_reason 改为 done 后指定契约断言失败，恢复后通过 |
| 真实发行物验收 | Mock/HTTP 扩展、同一样例、接入/禁用/移除、500/畸形/超时全部通过 |
| 宿主不变核验 | 插件装卸前后宿主 JAR SHA-256 不变；core/SPI/CLI 生产源码 diff 为空 |

以上是本地自动验证，不能代替成员本人核验、实际 Review 或当前分支的远端 CI。
## 协作、成员贡献与 AI 核验

主要修改经“问题→分支→PR→实际 Review→处理/回应→复核→合并”。A 审查 B，B 审查 A；至少一条具体意见涉及行为、边界、失败、测试或扩展接口。不能仅以“注释清楚”或 LGTM 代替。遵守仓库已有分支保护，不直接推 main。

A 侧已有 [PR #23](https://github.com/limei866/llm-provider-gateway/pull/23)（`LeafyHeart` Approve 后合入，`75b5fa3`）和基线 CI；B 侧工作通过 [PR #26](https://github.com/limei866/llm-provider-gateway/pull/26)（`feat/gw-b-providers`，commit `a862667`）提交，经 `limei866` 逐项核对依赖边界、协议/错误映射与契约测试并 Approve 后合入 `main`（`ed5848d`，CI [run 47837919141](https://github.com/limei866/llm-provider-gateway/actions/runs/47837919141) 通过）。此前 PR #25 的重复集成已通过 `4ac33a1` 显式回退，确保 `main` 上完整保留双向真实互审记录。

| 成员 | 负责模块与实际记录 | 审查他人的改动 | AI 使用与本人核验 |
| --- | --- | --- | --- |
| 周一帆 / 2024302111356（A 侧） | SPI v1、core（配置/插件加载/调度/硬超时/重试）、CLI、Checkstyle/dist/CI；[PR #23](https://github.com/limei866/llm-provider-gateway/pull/23)（`75b5fa3`）、回退重复集成 `4ac33a1` | 审查田本涛的 PR #24（指出 5 处具体问题）与 [PR #26](https://github.com/limei866/llm-provider-gateway/pull/26)（逐项核对依赖边界、HTTP 429/5xx 重试与畸形响应映射、契约测试，提出 `connectTimeout` 观察并 Approve 合入 `ed5848d`） | 建议「先冻结 SPI v1，扩展只依赖契约并行开发」→ 采用 → 验证：`git diff base-w0..v0.1.0 -- gateway-core/src/main gateway-spi/src/main gateway-cli/src/main` 为空、88 条测试全绿 → 结论：扩展未改核心 |
| 田本涛 / 2024302111442（B 侧） | `MockProvider`、`CompletionProvider`、`ProviderContract` 契约库、`mock-upstream-server`、请求样例及 B 侧验证/故意错误脚本；[PR #26](https://github.com/limei866/llm-provider-gateway/pull/26)（`a862667`） | 审查周一帆的 [PR #23](https://github.com/limei866/llm-provider-gateway/pull/23)（核对 `GatewayConfig` 字段含义与中文注释可读性，确认无逻辑问题并 Approve 合并） | 采用 AI 辅助实现与测试；本人已复跑 `mvn clean verify`（88 条全绿）、独立扩展构建、故意错误实验与 `verify-b-side.mjs` 发行物验收 → 结论：协议映射、失败路径与宿主不变性均符合契约 |

平台不可用时在本节补充实际作者、实际审查人、被审 SHA、具体意见、处理/回应、更新 SHA 和最终结论。AI 辅助代码与自动测试不能代替真实成员审查，也不能将未进行的人工核验写为已完成。

## 发布与最终提交

当前发布状态：**RELEASE（v0.1.0）**。已完成双向真实互审（PR #23 / PR #26）、远端 GitHub Actions CI 全绿、最终发行物构建与新目录解压验收。

发布顺序：提交并合并最终代码→CI 成功→确认工作区干净→打版本 Tag→从最终版本构建→运行实际制品并计算 SHA-256。最终 Commit、Tag 目标和制品摘要写入仓库外并列 release/RELEASE.md，不用旧 Commit 标识未提交代码。

最终 ZIP 含 project（包括隐藏 .git、源码、测试、CI、README、LICENSE、docs/DESIGN.docx）与并列 release（实际交付物、RELEASE.md）。不要用 git archive 代替 Git 历史；排除 target、dist、缓存、秘密。解压到新目录按 README 自检。可将 dist/b-side 的已验证内容复制为交付物，正式发布前须基于最终版本重建和重新验收。

## 许可与已知限制

项目采用 MIT，保留原声明。Jackson、picocli、AssertJ 等依赖及许可说明见 THIRD-PARTY-NOTICES.md；发布时保留必要许可证和 NOTICE。JUnit/契约库只用于测试，不进入 CLI 或模拟上游运行包。

当前仅验证本地上游，不包含真实模型鉴权、流式、热加载和多版本并行。SPI 主版本不同的插件会跳过；添加 record 字段会改变构造签名，不能自动认为二进制兼容。超时会取消等待并尝试中断，忽略中断的 Provider 仍可能继续占用后台线程，不提供不可信插件隔离。

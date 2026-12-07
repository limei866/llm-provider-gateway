# LLM Provider Gateway

应用开发者通过统一 CLI 提交消息，由网关选择 Provider、控制超时、转换协议，获得统一响应和错误。基础 Mock 不联网；独立 completion 扩展通过 HTTP 调用本地模拟上游。

当前为 0.1.0 开发候选版。代码闭环已补齐；最终提交状态为 HOLD：成员实际贡献与互审、当前版本远端 CI 成功记录、最终 Commit/Tag 和提交 ZIP 尚待完成。不能把本地验证写成正式发布。

## 用户、场景与范围

目标用户是需要在脚本中切换模型协议的应用开发者。输入为 messages 或一条文本，输出为 text、finishReason、usage、providerId、latencyMs、requestId；失败输出统一错误并返回非零退出码。

当前仓库 remote：https://github.com/limei866/llm-provider-gateway 。起点来自原仓库 yifanzhou-hub/llm-provider-gateway；原有代码仅含 SPI、配置加载与 14 条配置测试。本次补充插件加载、调度、两个 Provider、CLI、模拟上游、契约及集成测试、发行脚本。保留原 Git 历史和 MIT 声明。

本次不做真实模型鉴权、流式输出、HTTP 网关入口、数据库、热加载、多租户、计费、管理后台或云部署。本地模拟上游用于检验协议适配，不产生真实模型回答。

## 快速开始

环境：JDK 17+、Maven 3.9+；发行物运行只需 JDK 17+。开发验收脚本另外需要 PowerShell 和 Node.js 22+。Windows 应设置 JAVA_HOME 指向 JDK 17+；仅修改 Maven 使用的 Java 而不修改启动环境，会造成版本不一致。本次使用 Maven 3.9.10 / JDK 21 验证，CI 配置使用 JDK 17。

以下命令均在工程根目录的 PowerShell 执行：

```powershell
mvn -B -ntp verify
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/package.ps1
.\dist\gateway\bin\gateway.cmd providers --json
.\dist\gateway\bin\gateway.cmd chat --message "hello" --json
.\dist\gateway\bin\gateway.cmd chat --request examples/request.json --json
```

第一条调用 Mock 的 text 为 `[mock] 收到 1 条消息，最后一条：hello`，providerId 为 mock，finishReason 为 stop。requestId 和 latencyMs 随调用变化，回复文本确定。Mock 没有分词器，usage 为 0，表示未知；maxTokens 在 Mock 中按字符截断，仅用于本地边界验证。

`--message` 与 `--request` 必须且只能选一个。JSON 消息 role 使用大写 SYSTEM / USER / ASSISTANT；可选字段见 examples/request.json。`--max-tokens`、`--timeout-ms` 可覆盖请求文件字段。成功 JSON 输出到 stdout；运行错误 JSON 输出到 stderr。CLI 用法错误返回 2，其他错误码见设计文档。

发行目录可以整体复制，无需 IDE 或 Maven。Linux 可运行 `sh bin/gateway.sh chat --message hello --json`；模拟上游使用 `java -cp 'lib/*' io.llmgw.upstream.Main --port 8099`。

## 核心与扩展

| 模块 | 实际职责 | 依赖边界 |
| --- | --- | --- |
| gateway-spi | 9 个公开数据类型、接口与错误约定 | 不依赖实现 |
| gateway-core | YAML 配置、PluginLoader、GatewayService 内的注册/调度/校验/超时/重试/脱敏 | spi 与公共库 |
| gateway-provider-mock | 内置确定性基础能力及故障注入 | spi |
| gateway-provider-completion | messages→prompt，HTTP 调用，响应和错误映射 | spi、Jackson；测试依赖契约库；不依赖 core |
| gateway-provider-contract-test | 可复用 ProviderContract 测试基类 | spi、JUnit |
| mock-upstream-server | normal/slow/malformed/error500 四模式本地 HTTP 服务 | JDK HttpServer |
| gateway-cli | picocli 参数、JSON 文件输入、UTF-8 输出和退出码 | core、内置 mock 与公共库 |

详细接口、流程与取舍见 [设计说明](docs/DESIGN.md) 和 [Word 设计文档](docs/DESIGN.docx)。

接入演示（工程根目录；先完成打包）：

```powershell
# 独立构建：构建 SPI 和契约测试依赖，不编译 core 或 CLI
mvn -B -ntp -pl gateway-provider-completion -am package
Copy-Item gateway-provider-completion/target/gateway-provider-completion-0.1.0.jar dist/gateway/plugins/
# 终端一，保持运行；Ctrl+C 停止
.\dist\gateway\bin\upstream.cmd --port 8099 --mode normal
# 终端二
.\dist\gateway\bin\gateway.cmd providers --json
.\dist\gateway\bin\gateway.cmd chat --request examples/request.json --provider completion --json
```

接入前 providers 仅 mock，接入后多出 completion。completion 返回 `[completion] local protocol response`，usage 为 7 / 5。适配器实际发送 HTTP 请求，不是复制 Mock 或仅更换模型名称。

移除插件 JAR，或将发行目录 config/gateway.yml 的 providers.completion.enabled 设为 false 即可禁用；每条 CLI 命令都是新进程，因此下次调用生效。无需改核心源码或重打包宿主。禁用后列表不显示该 Provider；显式调用返回 PROVIDER_DISABLED（4）；移除后为 PROVIDER_NOT_FOUND（4）。默认 Provider 仍为 mock。

上游停掉后换 `--mode slow` / `malformed` / `error500` 启动，再调用 completion，预期分别 TIMEOUT（6）/ INVALID_RESPONSE（5）/ UPSTREAM_ERROR（5）。slow 模式演示请加 `--timeout-ms 1000`。错误 JSON 位于 stderr。

## 测试与基础检查

```powershell
mvn -B -ntp verify
node scripts/smoke.mjs
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/mutation-check.ps1
```

smoke 需要先打包且发行目录尚未装入 completion JAR，脚本自行接入并清理插件；本机需要允许回环 HTTP 和 Java 子进程。首次构建需要联网下载依赖，运行本地样例不需要外网。

- ConfigLoaderTest：14 条配置正常及边界断言。
- GatewayServiceTest：6 条，覆盖元数据、脱敏、参数边界、未找到/禁用、空响应、异常、超时、重试、默认 Provider 缺失与重复 ID。
- CompletionProviderTest：4 条（含继承的契约测试），真实启动随机端口 HttpServer，断言 prompt/max_tokens/temperature、响应和 usage，验证畸形数据、500、超时。
- MainTest：1 条，验证 CLI 成功及错误退出码。
- smoke.mjs：独立 Java 进程运行实际发行物，检查中文 JSON、同一请求调用两个 Provider、装卸/禁用、四模式和核心 JAR SHA-256 不变。

故意错误实验仅操作 dist 下临时副本：将 ConfigLoader 的 `timeoutMs <= 0` 改成 `< 0`，nonPositiveTimeout_isRejected 应失败；恢复副本后 14 条配置测试应通过，不修改生产源码。

基础检查选择 Java 编译器静态诊断：父 POM 启用 `-Xlint:all -Werror`，`mvn clean verify` 强制重新编译并执行。当前没有 Checkstyle 或 Failsafe；集成测试通过 Surefire 随 verify 执行。

CI 配置在 .github/workflows/ci.yml：main push / PR 执行 verify、打包与发行物 smoke。本次版本尚无已核验的远端成功记录；旧仓库早期成功运行不能证明本次代码。提交后补充当前 Commit 对应的真实 Actions 链接。

## 协作、两人分工与 AI 核验

建议 A 负责 SPI/core、基础 Mock、CLI 与核心/CLI 测试；B 依据公开 SPI 独立负责 completion、模拟上游、契约/集成测试与发行验收脚本。两人均须理解完整调用流程，B 不承担核心内部实现开发，以满足独立扩展要求。

每人先确认一个具体行为问题，建分支并完成实质代码或测试修改，通过 PR 或本地分支交给对方 Review。至少一条意见必须涉及程序行为、边界、失败或接口，并保留意见、处理和复核结果；作者处理后由实际审查人核对，再合并。接口不兼容变更由两人共同审查。AI 辅助不算实际审查人。

保留的历史包含配置加载 PR #22 相关提交；尚未核验其实际作者、审查者或 Review 内容，不能据此证明当前两人满足协作要求。平台不可用时，在本节记录：作者、实际审查人、被审完整 SHA、具体意见、处理/回应、更新 SHA 与最终结论。

| 姓名/学号 | 本人实质改动及 Commit/PR | 审查他人的改动及结果 | 关键建议与 AI 核验 |
| --- | --- | --- | --- |
| 成员 A（本人填写） | 待实际完成 | 待对 B 的实际审查 | 记录一条建议、采用/拒绝、验证命令和结论 |
| 成员 B（本人填写） | 待实际完成 | 待对 A 的实际审查 | 记录一条建议、采用/拒绝、验证命令和结论 |

本次 AI 辅助补齐的代码和验证不能倒填为任一成员已独立完成的贡献。成员应阅读后进行自己的实质改进并留下真实记录。

## 发布与提交

scripts/package.ps1 生成 dist/gateway；该目录默认只装 Mock，completion JAR 单独交付。dist 为忽略的构建产物，不提交进 Git。

正式发布前：真实互审完成→提交代码→CI 成功→确认工作区干净→附注 Tag 指向最终 Commit→从该版本构建并运行制品→记录 SHA-256。仓库外并列 release/RELEASE.md 应填写最终身份、制品摘要、命令、实际结果及 RELEASE/HOLD；不得用当前旧 HEAD 代表未提交代码。

最终 ZIP 应含并列 project（含隐藏 .git、源码、测试、CI、文档、LICENSE）和 release（实际制品及 RELEASE.md）。不要用 git archive 代替完整 Git 历史；排除 target、dist、缓存和秘密。将 ZIP 解压至新目录，按本文件自检后再提交。

## 许可与限制

项目使用 MIT，便于复用和修改，保留原作者声明。运行依赖保持独立 JAR，保留各 JAR META-INF 中的原许可证/NOTICE；来源说明见 THIRD-PARTY-NOTICES.md。本项目没有修改这些依赖。

当前不保证跨主版本插件二进制兼容，SPI 版本不匹配跳过并告警。添加 Java record 字段会改变构造方法签名，不能自动视为二进制兼容。扩展使用宿主提供的 Jackson 2.17.1。

超时通过共享预算和 Future.cancel(true) 控制；Provider 忽略中断时线程仍可能继续，线程池不提供恶意插件隔离，不用于不可信代码。Mock 的 maxTokens 是字符限制；真实模型、流式、鉴权和限流未经验证。Word 设计文档的最终逐页版式检查仍待在具备文档渲染环境的机器完成。

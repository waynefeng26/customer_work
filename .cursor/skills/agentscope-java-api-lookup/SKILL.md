---
name: agentscope-java-api-lookup
description: Look up AgentScope Java (io.agentscope) API signatures and usage from the official docs site and the resolved jars before writing or fixing code. Use when code touches agentscope-java (ReActAgent, HarnessAgent, Toolkit, @Tool/@ToolParam, Model/ChatModel/Formatter, Middleware, Msg, RuntimeContext, ModelRegistry, extensions-*), when a compile error mentions io.agentscope packages or symbols, or when upgrading the agentscope version.
---

# AgentScope Java API 查询

**不要凭记忆写 agentscope API。** 2.x 的包名/方法名在小版本间仍会变（本项目已踩过：`tool.annotation` 移包、`maxIterations` 改名、`@ToolParam.name` 变必填）。写之前先查，写完用**干净编译**验证。

## 版本

以根 `pom.xml` 的 `<agentscope.version>` 为准（当前 2.0.5），文档用 **v2** 站点。

## 查询顺序（由快到准）

1. **项目内先查**：`docs/MIGRATION-2.0.md`（1.x→2.0 映射、RC4→GA 变更）和 `CLAUDE.md` 里的踩坑记录。同类问题通常已有结论。
2. **jar 里的真相（签名以它为准）**：
   ```bash
   powershell -NoProfile -File .cursor/skills/agentscope-java-api-lookup/scripts/find-api.ps1 <类简名> [-Member <成员名关键字>]
   # 例：find-api.ps1 ToolParam      find-api.ps1 'ReActAgent$Builder' -Member iter
   ```
   脚本会在本地 Maven 仓库里已解析的 `io.agentscope` jar 中定位类（给出完整包名）并 `javap -public` 打印成员。找不到类 = 已改名/移包，转第 3 步。
3. **官方文档（用法、语义、示例）**：
   - 索引：`https://java.agentscope.io/llms.txt`（列出所有页面，英文 `/v2/en/...`）。
   - 每页都能以 Markdown 直取：在页面 URL 后加 `.md`，**中文把 `/en/` 换成 `/zh/`**，例如
     `https://java.agentscope.io/v2/zh/docs/building-blocks/model.md`。
   - 常用页（`/v2/zh/docs/` 下）：`building-blocks/{agent,model,tool,middleware,message-and-event,context,permission-system}`、`harness/*`、`change-log`（V1 迁移）、`others/release-notes`、`others/faq`。
   - 不知道在哪页：下载 `https://java.agentscope.io/llms-full.txt`（约 2.4MB，全站正文）到临时文件，用 `rg` 搜符号，**不要整份读入上下文**。
4. **Javadoc 兜底**：`https://javadoc.io/doc/io.agentscope/agentscope-core/<version>/index.html`。

文档与发布版可能有出入（示例代码偶有过时）；**文档说的与 jar 里签名冲突时，信 jar**。

## 验证（必做）

```bash
mvn -q -pl <模块> -am test-compile
```

- 看到 `Unresolved compilation problem` 或"明明改了还报旧错" → 是 IDE(ECJ) 遗留的坏 class / 增量编译误判，**删掉该模块 `target/` 再编译**，否则会得到"编译通过"的假象。
- PowerShell 下 `-D` 参数要加引号：`mvn test "-Dtest=Foo*" "-Dsurefire.failIfNoSpecifiedTests=false"`。
- 离线 `-o` 可能缺 surefire 的 junit-launcher，跑测试时去掉 `-o`。

## 已知迁移坑（2.0.x）

| 现象 | 正确写法 |
|---|---|
| `io.agentscope.core.tool.annotation` 不存在 | `io.agentscope.core.tool.Tool` / `ToolParam`（已无 annotation 子包） |
| `@ToolParam` 报"缺少默认值 name" | 必须写 `@ToolParam(name = "jobId", description = "...")` |
| `ReActAgent.Builder.maxIterations(int)` 不存在 | `maxIters(int)` |
| `io.agentscope.core.model.DashScopeChatModel` 等不存在 | 模型实现在 `io.agentscope.extensions.model.<provider>.*`，formatter 在 `...<provider>.formatter.*`，需引入对应 `agentscope-extensions-model-<provider>` 依赖 |
| Mockito `agent.call(anyString(), any())` "引用不明确" | `ReActAgent.call` 有多个双参重载，写 `any(RuntimeContext.class)` |
| MyBatis-Plus `updateById(argThat(j -> ...))` "引用不明确" | `argThat((XxxDO j) -> ...)` 带显式类型 |
| 测试里 `reactor.test` 不存在 | test 作用域依赖不传递，模块自己声明 `io.projectreactor:reactor-test`（test） |

新踩到的坑，补进上表或 `CLAUDE.md`。

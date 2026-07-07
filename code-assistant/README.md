# AgentScope Java · 代码助手（MiniMax 版）

基于 [AgentScope Java v1 (1.0.12)](https://java.agentscope.io/v1/zh/docs/quickstart/installation.html)
构建的**代码助手**示例项目。它把 AgentScope 的 `ReActAgent` 与一组"文件 / 编辑 / Shell"工具组合起来，
并通过 `OpenAIChatModel` 的 OpenAI 兼容协议接入 **MiniMax** 大模型，
让模型可以在一个本地仓库内**读、看、搜、改、跑测试**。

## 特性

- 🤖 **ReAct 循环**：模型先推理（`ReActAgent`），需要时调用工具，工具结果再喂回模型
- 🌊 **流式输出**：基于 `agent.stream(...)` 的 Reactor Flux，token-by-token 打印
- 🧰 **9 个内置工具**，覆盖代码助手的常见动作
  - `read_file` / `write_file` / `list_directory` / `search_text`
  - `apply_patch`（unified diff）/ `replace_block`（精确替换）/ `insert_at_line`
  - `run_shell`（白名单命令）+ `list_allowed_commands`
- 🛡️ **HITL 工具审批**：默认对破坏性工具（写文件 / 改文件 / 跑命令）要求 `y/N` 确认；可通过 `MINIMAX_APPROVE_MODE=auto` 一键放行
- 🔒 **路径沙箱**：所有写操作都校验必须落在 `--workspace` 之内
- ⚡ **Shell 白名单**：禁掉 `rm -rf /`、`sudo` 等高危操作；命令超时 60s 自动 kill
- 🪄 **MiniMax 适配**：默认 `baseUrl https://api.minimax.chat/v1`，默认模型 `MiniMax-Text-01`
- ⌨️ **JLine 3 REPL**：行编辑、↑↓ 历史、Tab 补全工具名、Ctrl+C 清行、Ctrl+D 退出

## 目录结构

```
code-assistant/
├── pom.xml
├── README.md
├── scripts/
│   ├── build.sh              # 无需 Maven 的备用构建脚本（javac + 自制 fat-jar）
│   └── build-fat-jar.py      # 把 classes 与 repo 中的依赖打成可执行 jar
└── src/main/
    ├── java/io/agentscope/demo/
    │   ├── CodeAssistantApp.java   # CLI 主入口（含 CliConfig / REPL / 流式订阅）
    │   ├── model/
    │   │   └── MiniMaxChatModel.java   # MiniMax (OpenAI 兼容) 适配
    │   ├── tools/
    │   │   ├── FileSystemTools.java    # 读 / 写 / 列 / 搜
    │   │   ├── CodePatchTools.java     # apply_patch / replace_block / insert_at_line
    │   │   └── ShellTools.java         # 白名单 shell 执行 + list_allowed_commands
    │   └── ui/
    │       ├── MiniMaxCliUi.java       # 颜色 / 横幅 / 工具标签等小工具
    │       └── ToolApproval.java       # 工具调用前的 HITL 审批策略
    └── resources/
        └── logback.xml
```

## 环境要求

- JDK 17+（AgentScope 1.0.12 要求）
- Maven 3.8+（标准构建路径）
- 一个 MiniMax API Key（在 [https://api.minimax.chat](https://api.minimax.chat) 申请）

## 准备 API Key

```bash
export MINIMAX_API_KEY=eyJhbGciOi...
# 可选：覆盖默认模型 / baseUrl
export MINIMAX_MODEL=MiniMax-Text-01
export MINIMAX_BASE_URL=https://api.minimax.chat/v1

# 可选：工具审批（见下"工具审批"章节）
export MINIMAX_APPROVE_MODE=ask        # ask (默认) / auto
export MINIMAX_APPROVE_TOOLS=run_shell # 自定义需要审批的工具名，逗号分隔
```

## 构建 & 运行

```bash
# 1. 进入项目
cd code-assistant

# 2. 编译并打包
mvn -q -DskipTests package

# 3. 启动（默认工作区为当前目录）
java -jar target/code-assistant.jar --workspace /path/to/your-project
```

也可以直接用 `mvn exec:java`：

```bash
mvn -q exec:java \
    -Dexec.mainClass=io.agentscope.demo.CodeAssistantApp \
    -Dexec.args="--workspace /path/to/your-project"
```

如果当前环境拉 Maven 依赖很慢，也可以用备用构建脚本（javac + 自制 fat-jar）：

```bash
bash scripts/build.sh          # 产物仍是 target/code-assistant.jar
```

### 命令行参数

| 参数 | 说明 | 默认值 |
| --- | --- | --- |
| `--workspace DIR` / `-w` | 工作区根目录，所有文件操作都会被限制在这里 | `.` |
| `--model NAME` / `-m` | 模型名 | `MiniMax-Text-01`（可被 `$MINIMAX_MODEL` 覆盖） |
| `--base-url URL` | MiniMax 网关 baseUrl | `https://api.minimax.chat/v1`（可被 `$MINIMAX_BASE_URL` 覆盖） |
| `--help` / `-h` | 打印帮助 |  |

### 环境变量

| 变量 | 说明 | 默认 |
| --- | --- | --- |
| `MINIMAX_API_KEY` | 必填，API 密钥 | — |
| `MINIMAX_MODEL` | 可选，覆盖模型 | `MiniMax-Text-01` |
| `MINIMAX_BASE_URL` | 可选，覆盖网关 | `https://api.minimax.chat/v1` |
| `MINIMAX_APPROVE_MODE` | `ask` / `auto` | `ask` |
| `MINIMAX_APPROVE_TOOLS` | 自定义需要审批的工具列表（逗号分隔） | 写文件 / 改文件 / 跑命令 这五项 |

## 使用示例

启动后会进入交互式 REPL，直接对模型说需求即可。破坏性工具会先弹 `y/N` 让你确认。

```text
== AgentScope Java Code Assistant (MiniMax) ==
工作区  : /Users/me/projects/myapp
模型    : MiniMax-Text-01
BaseURL : https://api.minimax.chat/v1
审批模式: ask (破坏性工具会高亮提示)

工作目录已固定为 workspace，所有工具访问将被沙箱化。
输入 /help 查看可用命令。Tab 补全工具名，↑↓ 翻历史。

>>> 帮我看一下这个项目里有哪些 main 类，并把它们列出来
🔧 list_directory(...)
   📁 src
   📁 pom.xml
🔧 search_text(query="public static void main", file_glob="*.java")
   命中 3 条：
   src/main/java/com/example/App.java:5: public static void main(String[] args) {
   ...
项目里有 3 个 main 类：App.java、Starter.java、CliRunner.java。...

>>> 在 src/main/java/com/example/App.java 里加一个 printBanner() 方法，
    在 main 第一行调用它，并写一个 JUnit 测试
🔧 read_file(...)
🔧 replace_block(...)        ⚠  [破坏性操作]
   Approve run_shell? [y/N]: y
   Approve replace_block? [y/N]: y
🔧 write_file(...)           ⚠  [破坏性操作]
   Approve write_file? [y/N]: y
🔧 run_shell(command="mvn -q -Dtest=AppTest test")  ⚠  [破坏性操作]
   Approve run_shell? [y/N]: y
   命令: mvn -q -Dtest=AppTest test
   退出码: 0
   ...
   Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
已经加了 printBanner()、main 中调用、JUnit 测试也写好并跑通了。...

>>> /tools
已注册工具 (共 9 个):
  apply_patch   [破坏性]
  insert_at_line [破坏性]
  list_allowed_commands [只读]
  list_directory [只读]
  read_file     [只读]
  replace_block [破坏性]
  run_shell     [破坏性]
  search_text   [只读]
  write_file    [破坏性]

>>> /approve-mode auto
已切换到 auto 模式（不再提示审批）。需要重启生效。

>>> /bye
再见。
```

### REPL 内置命令

| 命令 | 说明 |
| --- | --- |
| `/help` / `/?` | 显示帮助 |
| `/tools` | 列出当前已注册的工具及是否破坏性 |
| `/approve-mode [auto\|ask]` | 切换 / 显示审批模式（修改需重启生效） |
| `/history` | 显示历史输入 |
| `/workspace` | 显示当前工作区路径 |
| `/reset` | 提示"重置对话上下文需要重启 CLI" |
| `/bye` / `/quit` / `/exit` | 退出 CLI |
| `<任意文本>` | 把任务发给 Agent |

> 重置 Agent 上下文、审批模式这类"运行时状态"目前都需要重启 CLI 才能生效（构造时读取一次性配置）。

## 关键设计

### 1. 接入 MiniMax（OpenAI 兼容）

```java
// src/main/java/io/agentscope/demo/model/MiniMaxChatModel.java
public class MiniMaxChatModel extends OpenAIChatModel { ... }

MiniMaxChatModel model = MiniMaxChatModel.builder()
        .apiKey(System.getenv("MINIMAX_API_KEY"))
        .modelName("MiniMax-Text-01")
        .baseUrl("https://api.minimax.chat/v1")
        .stream(true)
        .defaultOptions(GenerateOptions.builder()
                .temperature(0.2).topP(0.9).maxTokens(4096).build())
        .build();
```

`MiniMaxChatModel` 继承自 `OpenAIChatModel`（来自 AgentScope `agentscope-extensions-model-openai`），
只覆写 baseUrl 和 modelName；消息格式继续用标准的 `OpenAIChatFormatter`，
因为 MiniMax 的 `/v1/chat/completions` 与 OpenAI 协议 1:1 兼容。

> 文档中也有同款用法（v1 文档 §"兼容 API"）：
> `OpenAIChatModel.builder().apiKey(...).baseUrl("https://api.deepseek.com").modelName("deepseek-chat").build();`

### 2. 三组工具 + 沙箱

- `FileSystemTools`：`read_file` / `write_file` / `list_directory` / `search_text`
  - 所有路径在 `resolve()` 中校验必须 `startsWith(root)`，越界直接返回 ERROR
- `CodePatchTools`：`apply_patch`（unified diff）/ `replace_block`（唯一匹配）/ `insert_at_line`
  - `apply_patch` 自己解析 hunk header，应用多 hunk 替换并倒序处理避免行号偏移
- `ShellTools`：`run_shell` + `list_allowed_commands`
  - 白名单（`mvn / gradle / git / ls / cat / grep / find / python3 / npm / java / javac / ...`）
  - 拦截 `rm -rf /`、`sudo`、`dd if=`、`mkfs` 等高危操作
  - 60s 超时 + 16KB 输出截断

### 3. 工具审批（HITL）

`io.agentscope.demo.ui.ToolApproval` 决定哪些工具调用前要先经过 `y/N` 确认：

```java
public static final Set<String> DEFAULT_NEEDS_APPROVAL = Set.of(
        "write_file", "apply_patch", "replace_block",
        "insert_at_line", "run_shell"
);
```

- `MINIMAX_APPROVE_MODE=auto`：关闭所有审批（CI / 批跑场景）
- `MINIMAX_APPROVE_TOOLS=run_shell,apply_patch`：自定义审批清单，覆盖默认
- 运行期可以通过 `/approve-mode auto|ask` 切换（重启生效）

### 4. 流式 REPL

```java
agent.stream(List.of(userMsg), StreamOptions.defaults())
     .doOnNext(event -> {
         switch (event.getType()) {
             case REASONING   -> System.out.print(event.getMessage().getTextContent());
             case TOOL_RESULT -> System.out.println("🔧 " + event.getMessage()...);
         }
     })
     .blockLast();
```

- `REASONING` 事件：模型的流式 token 输出（用 `print` 不换行）
- `TOOL_RESULT` 事件：把 `ToolUseBlock` 单独打印一行"🔧 调用工具: name(args)"
- `SUMMARY` 事件：超过 `maxIters` 时框架给出的总结

REPL 用 JLine 3 提供 `↑↓` 历史、`Tab` 补全（已注册的工具名 + `/` 命令）、`Ctrl+C` 清当前行、
`Ctrl+D` 退出，提示符渲染与工具标签由 `MiniMaxCliUi` 统一处理。

## 常见问题

**Q: 报错 "401 Unauthorized"？**
A: 检查 `MINIMAX_API_KEY` 是否正确，并确认 baseUrl 与控制台一致（部分租户可能在专属网关）。

**Q: 报错 "MiniMax apiKey 不能为空"？**
A: 启动前先 `export MINIMAX_API_KEY=...`，或通过 `--base-url` / `--model` 覆盖。

**Q: 工具里要执行的命令不在白名单？**
A: 可以在 `ShellTools.ALLOWED_COMMANDS` 里追加；或重新打包。**注意评估风险**。

**Q: 想关掉每次审批提示？**
A: 启动时 `export MINIMAX_APPROVE_MODE=auto`，或在 REPL 内 `/approve-mode auto` 后重启。

**Q: 想自定义"哪些工具要审批"？**
A: `export MINIMAX_APPROVE_TOOLS=run_shell,write_file`，覆盖默认的 5 个破坏性工具。

**Q: 想换其他 OpenAI 兼容模型（DeepSeek / GLM / vLLM / 自建网关）？**
A: `MiniMaxChatModel` 就是 `OpenAIChatModel` 的特例。换成其他模型时，把 `DEFAULT_BASE_URL` / `DEFAULT_MODEL_NAME`
   改掉即可，或者直接用官方 `OpenAIChatModel.builder().baseUrl(...).build()`。

**Q: `/reset` 之后对话没清空？**
A: 当前实现里 `/reset` 只打印提示，真正的上下文重置需要重启 CLI（未来可补"热重置"）。

## 参考

- AgentScope Java 文档：<https://java.agentscope.io/v1/zh/docs/quickstart/installation.html>
- 模型集成：<https://java.agentscope.io/v1/zh/docs/task/model.html>
- 工具系统：<https://java.agentscope.io/v1/zh/docs/task/tool.html>
- 创建 ReActAgent：<https://java.agentscope.io/v1/zh/docs/quickstart/agent.html>
- Human-in-the-Loop：<https://java.agentscope.io/v1/zh/docs/task/tool.html>

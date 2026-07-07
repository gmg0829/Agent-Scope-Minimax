package io.agentscope.demo;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Event;
import io.agentscope.core.agent.EventType;
import io.agentscope.core.agent.StreamOptions;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.demo.model.MiniMaxChatModel;
import io.agentscope.demo.tools.CodePatchTools;
import io.agentscope.demo.tools.FileSystemTools;
import io.agentscope.demo.tools.ShellTools;
import io.agentscope.demo.ui.MiniMaxCliUi;
import io.agentscope.demo.ui.ToolApproval;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import org.jline.reader.History;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import reactor.core.publisher.Flux;

/**
 * 代码助手 CLI 入口。
 *
 * <p>使用 AgentScope Java v1 的 {@link ReActAgent} 接入 MiniMax 模型，
 * 配合 {@link FileSystemTools}、{@link CodePatchTools}、{@link ShellTools}
 * 三组工具，实现一个"会看、会搜、会改、会跑测试"的代码助手。
 *
 * <p>运行方式：
 * <pre>
 * # 1. 设置 MiniMax API Key
 * export MINIMAX_API_KEY=eyJ...
 * # 2. 启动
 * mvn -q exec:java -Dexec.mainClass=io.agentscope.demo.CodeAssistantApp \
 *     -Dexec.args="--workspace /path/to/project"
 *
 * # 或在打包后：
 * java -jar target/code-assistant.jar --workspace /path/to/project
 * </pre>
 *
 * <p>启动后进入交互式 REPL：
 * <ul>
 *   <li>直接输入需求，模型会自动调用工具探索代码、修改文件、运行命令</li>
 *   <li>输入 <code>/bye</code> 退出；输入 <code>/reset</code> 清空对话记忆</li>
 *   <li>所有改动都被限制在 <code>--workspace</code> 指定的工作区内</li>
 * </ul>
 */
public final class CodeAssistantApp {

    private static final String DEFAULT_WORKSPACE = ".";

    private CodeAssistantApp() {}

    public static void main(String[] args) throws IOException {
        CliConfig cfg = CliConfig.parse(args);
        System.out.println("== AgentScope Java Code Assistant (MiniMax) ==");
        System.out.println("工作区  : " + cfg.workspace);
        System.out.println("模型    : " + cfg.modelName);
        System.out.println("BaseURL : " + cfg.baseUrl);
        System.out.println("工作目录已固定为 workspace，所有工具访问将被沙箱化。");
        System.out.println("输入 /help 查看可用命令。");

        Path workspace = Paths.get(cfg.workspace).toAbsolutePath().normalize();
        FileSystemTools fsTools = new FileSystemTools(workspace);
        CodePatchTools patchTools = new CodePatchTools(workspace);
        ShellTools shellTools = new ShellTools(workspace.toString());

        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(fsTools);
        toolkit.registerTool(patchTools);
        toolkit.registerTool(shellTools);

        MiniMaxChatModel model;
        try {
            model = MiniMaxChatModel.builder()
                    .apiKey(MiniMaxChatModel.resolveApiKey())
                    .modelName(cfg.modelName)
                    .baseUrl(cfg.baseUrl)
                    .stream(true)
                    .defaultOptions(GenerateOptions.builder()
                            .temperature(0.2)
                            .topP(0.9)
                            .maxTokens(4096)
                            .build())
                    .build();
        } catch (Exception e) {
            System.err.println("\n[FATAL] 初始化 MiniMax 模型失败：" + e.getMessage());
            System.err.println("请检查 MINIMAX_API_KEY / MINIMAX_MODEL / MINIMAX_BASE_URL。");
            System.exit(1);
            return;
        }

        ReActAgent agent = ReActAgent.builder()
                .name("CodeAssistant")
                .description("A code assistant powered by AgentScope Java + MiniMax.")
                .sysPrompt(buildSystemPrompt(workspace))
                .model(model)
                .toolkit(toolkit)
                .maxIters(20)
                .build();

        ToolApproval approval = new ToolApproval();
        System.out.println(MiniMaxCliUi.banner("审批模式: "
                + (approval.isEnabled() ? "ask (破坏性工具会高亮提示)" : "auto (全部放行)")));
        runRepl(agent, toolkit, workspace, approval);
    }

    private static String buildSystemPrompt(Path workspace) {
        return "你是一名资深软件工程师，擅长在已有代码仓库中定位问题、实现新功能、编写/运行测试。\n"
                + "\n"
                + "# 工作环境\n"
                + "- 你的工作目录是 `" + workspace + "`，所有相对路径都基于此目录。\n"
                + "- 所有文件操作都通过你拥有的工具完成；请勿臆造工具调用。\n"
                + "- 用户语言为中文，回复请用中文，代码与命令保持原样。\n"
                + "\n"
                + "# 可用工具速查\n"
                + "- list_directory：列目录（支持 max_depth 递归）\n"
                + "- read_file：读文件（支持 start_line/end_line/max_bytes）\n"
                + "- search_text：按关键字全文搜索（支持 file_glob）\n"
                + "- write_file：创建或覆盖文件（mode=append 可追加）\n"
                + "- apply_patch：对单文件应用 unified diff\n"
                + "- replace_block：精确文本替换（old_text 必须唯一）\n"
                + "- insert_at_line：在指定行号插入内容\n"
                + "- run_shell：在白名单中执行 shell 命令（mvn / git / ls / grep / python3 等）\n"
                + "- list_allowed_commands：查看 shell 白名单\n"
                + "\n"
                + "# 工作准则\n"
                + "1. 先读后改：动手前用 list_directory / read_file / search_text 看清现状。\n"
                + "2. 最小改动：能用 replace_block 修复就避免重写整个文件。\n"
                + "3. 写测试：完成实现后建议通过 run_shell 跑 mvn test / pytest 等。\n"
                + "4. 报告进度：边执行边解释你打算做什么；失败时给出原因和下一步计划。\n"
                + "5. 安全：shell 命令受白名单限制，遇到禁止命令请改用 Java/Python 替代。\n";
    }

/**
 * 命令行参数解析。
 *
 * <p>支持：
 * <ul>
 *   <li><code>--workspace</code> / <code>-w</code> 工作目录路径（默认 "."）</li>
 *   <li><code>--model</code> / <code>-m</code> 模型名（默认环境变量 <code>MINIMAX_MODEL</code>）</li>
 *   <li><code>--base-url</code> API base URL（默认环境变量 <code>MINIMAX_BASE_URL</code>）</li>
 *   <li><code>--help</code> / <code>-h</code> 显示帮助</li>
 * </ul>
 */
record CliConfig(String workspace, String modelName, String baseUrl) {
    static CliConfig parse(String[] args) {
        String workspace = CodeAssistantApp.DEFAULT_WORKSPACE;
        String modelName = System.getenv().getOrDefault(
                "MINIMAX_MODEL",
                System.getProperty("MINIMAX_MODEL", "MiniMax-Text-01"));
        String baseUrl = System.getenv().getOrDefault(
                "MINIMAX_BASE_URL",
                System.getProperty("MINIMAX_BASE_URL", "https://api.minimax.chat/v1"));

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--help", "-h" -> {
                    printUsage();
                    System.exit(0);
                }
                case "--workspace", "-w" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("[ERROR] --workspace 需要一个路径参数");
                        System.exit(2);
                    }
                    workspace = args[++i];
                }
                case "--model", "-m" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("[ERROR] --model 需要一个模型名参数");
                        System.exit(2);
                    }
                    modelName = args[++i];
                }
                case "--base-url" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("[ERROR] --base-url 需要一个 URL 参数");
                        System.exit(2);
                    }
                    baseUrl = args[++i];
                }
                default -> {
                    if (a.startsWith("-")) {
                        System.err.println("[ERROR] 未知参数: " + a);
                        printUsage();
                        System.exit(2);
                    } else {
                        // Treat the first non-flag as the workspace, like many CLIs do.
                        workspace = a;
                    }
                }
            }
        }
        return new CliConfig(workspace, modelName, baseUrl);
    }

    private static void printUsage() {
        System.out.println("Usage: code-assistant [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  -w, --workspace <path>   工作目录 (默认: 当前目录)");
        System.out.println("  -m, --model <name>       模型名 (默认: $MINIMAX_MODEL)");
        System.out.println("      --base-url <url>     API base URL (默认: $MINIMAX_BASE_URL)");
        System.out.println("  -h, --help               显示本帮助");
        System.out.println();
        System.out.println("Env:");
        System.out.println("  MINIMAX_API_KEY   API 密钥 (必填)");
        System.out.println("  MINIMAX_MODEL     模型名 (可选)");
        System.out.println("  MINIMAX_BASE_URL  API base URL (可选)");
        System.out.println("  MINIMAX_APPROVE_MODE  auto / ask (默认 ask)");
        System.out.println();
        System.out.println("启动后进入交互式 REPL。输入 /help 查看内置命令。");
    }
}

    private static void runRepl(ReActAgent agent,
                                Toolkit toolkit,
                                Path workspace,
                                ToolApproval approval) throws IOException {
        // Set up JLine terminal for line editing + history.
        // We use a dumb terminal when stdin/stdout is not a real tty (e.g. piped input).
        Terminal terminal;
        try {
            terminal = TerminalBuilder.builder()
                    .system(true)
                    .jna(true)
                    .jni(false)
                    .build();
        } catch (Exception e) {
            // Fallback: plain System.in reading
            runReplPlain(agent, toolkit, approval);
            return;
        }
        // Per-session history file in $HOME
        Path historyFile;
        try {
            Path home = Paths.get(System.getProperty("user.home"));
            Path dir = home.resolve(".agentscope");
            java.nio.file.Files.createDirectories(dir);
            historyFile = dir.resolve("code-assistant.history");
        } catch (Exception e) {
            historyFile = null;
        }

        LineReader reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .appName("code-assistant")
                .completer(new ToolNameCompleter(toolkit.getToolNames()))
                .build();
        if (historyFile != null) {
            try {
                reader.getHistory().read(historyFile, true);
            } catch (Exception ignored) {}
        }

        System.out.println();
        System.out.println(MiniMaxCliUi.banner("工作目录已固定为 workspace，所有工具访问将被沙箱化。"));
        System.out.println(MiniMaxCliUi.muted("输入 /help 查看可用命令。Tab 补全工具名，↑↓ 翻历史。"));
        System.out.println();

        // Inner loop: read line -> run agent -> repeat.
        // Ctrl+C cancels the current input line; the JVM is left running.
        // Ctrl+D exits the REPL.
        while (true) {
            String line;
            try {
                line = reader.readLine(MiniMaxCliUi.promptPrefix() + " ");
            } catch (UserInterruptException uie) {
                // Ctrl+C on empty prompt -> exit; on non-empty -> JLine clears the line.
                if (reader.getBuffer().toString().isEmpty()) {
                    System.out.println(MiniMaxCliUi.muted("再见。"));
                    return;
                }
                continue;
            } catch (org.jline.reader.EndOfFileException eof) {
                // Ctrl+D
                System.out.println();
                System.out.println(MiniMaxCliUi.muted("再见。"));
                return;
            }
            if (line == null) {
                System.out.println();
                System.out.println(MiniMaxCliUi.muted("再见。"));
                return;
            }
            line = line.trim();
            if (line.isEmpty()) continue;

            // Slash commands
            if (line.startsWith("/")) {
                if (handleCommand(line, reader, terminal, toolkit, approval, historyFile, workspace)) {
                    return; // /bye
                }
                continue;
            }

            runOneTurn(agent, line, approval);
        }
    }

    private static boolean handleCommand(String line,
                                         LineReader reader,
                                         Terminal terminal,
                                         Toolkit toolkit,
                                         ToolApproval approval,
                                         Path historyFile,
                                         Path workspace) {
        String[] parts = line.split("\\s+", 2);
        String cmd = parts[0].toLowerCase();
        String arg = parts.length > 1 ? parts[1] : "";
        switch (cmd) {
            case "/bye", "/quit", "/exit" -> {
                System.out.println(MiniMaxCliUi.muted("再见。"));
                return true;
            }
            case "/help", "/?" -> printHelp();
            case "/tools" -> {
                Set<String> names = toolkit.getToolNames();
                System.out.println(MiniMaxCliUi.banner("已注册工具 (共 " + names.size() + " 个):"));
                names.stream().sorted().forEach(n -> {
                    if (approval.getNeedsApproval().contains(n)) {
                        System.out.println("  " + MiniMaxCliUi.toolLabel(n, MiniMaxCliUi.italic(" [破坏性]")));
                    } else {
                        System.out.println("  " + MiniMaxCliUi.muted(n) + MiniMaxCliUi.italic(" [只读]"));
                    }
                });
            }
            case "/approve-mode", "/approve" -> {
                if (arg.isEmpty()) {
                    System.out.println("当前模式: " + (approval.isEnabled() ? MiniMaxCliUi.hint("ask") : MiniMaxCliUi.muted("auto")));
                    System.out.println("审批列表: " + approval.getNeedsApproval());
                } else if ("auto".equalsIgnoreCase(arg)) {
                    System.setProperty("MINIMAX_APPROVE_MODE", "auto");
                    System.out.println(MiniMaxCliUi.hint("已切换到 auto 模式（不再提示审批）。需要重启生效。"));
                } else if ("ask".equalsIgnoreCase(arg)) {
                    System.setProperty("MINIMAX_APPROVE_MODE", "ask");
                    System.out.println(MiniMaxCliUi.hint("已切换到 ask 模式（破坏性工具会高亮提示）。需要重启生效。"));
                } else {
                    System.out.println(MiniMaxCliUi.error("用法: /approve-mode [auto|ask]"));
                }
            }
            case "/history" -> {
                History h = reader.getHistory();
                int i = 1;
                for (var entry : h) {
                    System.out.println(MiniMaxCliUi.muted(String.format("%4d  %s", i++, entry.line())));
                }
            }
            case "/reset" -> {
                System.out.println(MiniMaxCliUi.hint("重置对话上下文需要重启 CLI。"));
            }
            case "/workspace" -> {
                System.out.println("工作区: " + workspace);
            }
            default -> System.out.println(MiniMaxCliUi.error("未知命令: " + cmd + "（输入 /help）"));
        }
        return false;
    }

    /** Fallback path when JLine cannot initialize (e.g. piped input without tty). */
    private static void runReplPlain(ReActAgent agent, Toolkit toolkit, ToolApproval approval) throws IOException {
        try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8))) {
            while (true) {
                System.out.print("\n" + MiniMaxCliUi.promptPrefix() + " ");
                String line;
                try {
                    line = br.readLine();
                } catch (java.io.IOException ioe) {
                    return;
                }
                if (line == null) {
                    System.out.println();
                    return;
                }
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.equalsIgnoreCase("/bye") || line.equalsIgnoreCase("/quit") || line.equalsIgnoreCase("/exit")) {
                    System.out.println(MiniMaxCliUi.muted("再见。"));
                    return;
                }
                if (line.equalsIgnoreCase("/help") || line.equalsIgnoreCase("/?")) {
                    printHelp();
                    continue;
                }
                runOneTurn(agent, line, approval);
            }
        }
    }

    private static void runOneTurn(ReActAgent agent, String userInput, ToolApproval approval) {
        Msg userMsg = Msg.builder()
                .textContent(userInput)
                .build();
        Flux<Event> stream = agent.stream(List.of(userMsg), StreamOptions.defaults());
        String[] lastToolName = { null };
        StringBuilder currentReasoning = new StringBuilder();

        stream.doOnNext(event -> {
            EventType type = event.getType();
            Msg msg = event.getMessage();
            if (msg == null) return;
            switch (type) {
                case REASONING -> {
                    if (msg.getRole() != io.agentscope.core.message.MsgRole.ASSISTANT) return;
                    List<io.agentscope.core.message.ContentBlock> blocks = msg.getContent();
                    for (var block : blocks) {
                        if (block instanceof TextBlock tb) {
                            String text = tb.getText();
                            if (text != null && !text.isEmpty()) {
                                if (lastToolName[0] != null) {
                                    System.out.println();
                                    lastToolName[0] = null;
                                }
                                System.out.print(text);
                                currentReasoning.append(text);
                            }
                        } else if (block instanceof ToolUseBlock toolUse) {
                            String name = toolUse.getName();
                            String args = String.valueOf(toolUse.getInput());
                            String warning = approval.requiresApproval(name)
                                    ? " " + MiniMaxCliUi.italic("⚠  [破坏性操作]")
                                    : "";
                            if (lastToolName[0] != null) {
                                System.out.println();
                                lastToolName[0] = null;
                            }
                            System.out.println();
                            System.out.println(MiniMaxCliUi.toolLabel(name, truncate(args, 200)) + warning);
                            lastToolName[0] = name;
                        }
                    }
                }
                case TOOL_RESULT -> {
                    List<io.agentscope.core.message.ContentBlock> blocks = msg.getContent();
                    for (var block : blocks) {
                        if (block instanceof TextBlock tb) {
                            String text = tb.getText();
                            if (text != null && !text.isBlank()) {
                                System.out.println(MiniMaxCliUi.toolResult(truncate(text, 800)));
                            }
                        } else {
                            String text = block.toString();
                            if (text != null && !text.isBlank()) {
                                System.out.println(MiniMaxCliUi.toolResult(truncate(text, 800)));
                            }
                        }
                    }
                }
                case SUMMARY -> {
                    String text = msg.getTextContent();
                    if (text != null && !text.isEmpty()) {
                        System.out.println();
                        System.out.println(MiniMaxCliUi.italic("[summary] " + text));
                    }
                }
                default -> {}
            }
        })
        .doOnError(err -> {
            System.err.println();
            System.err.println(MiniMaxCliUi.error("[STREAM ERROR] "
                    + err.getClass().getSimpleName() + ": " + err.getMessage()));
        })
        .doOnComplete(() -> {
            if (lastToolName[0] != null) System.out.println();
            System.out.println();
        })
        .blockLast();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "…(+"
                + (s.length() - max) + " chars)";
    }

    private static void printHelp() {
        System.out.println(MiniMaxCliUi.banner("可用命令："));
        System.out.println("  " + MiniMaxCliUi.muted("/help") + "        显示本帮助");
        System.out.println("  " + MiniMaxCliUi.muted("/tools") + "       列出当前已注册的工具及是否破坏性");
        System.out.println("  " + MiniMaxCliUi.muted("/approve-mode") + " [auto|ask]");
        System.out.println("             切换/显示工具审批模式（修改需重启生效）");
        System.out.println("  " + MiniMaxCliUi.muted("/history") + "    显示历史输入");
        System.out.println("  " + MiniMaxCliUi.muted("/workspace") + "  显示当前工作区路径");
        System.out.println("  " + MiniMaxCliUi.muted("/reset") + "      提示重置方式（需要重启 CLI）");
        System.out.println("  " + MiniMaxCliUi.muted("/bye") + "        退出 CLI");
        System.out.println();
        System.out.println(MiniMaxCliUi.muted("其它输入会被当作任务发给 Agent。"));
        System.out.println(MiniMaxCliUi.muted("Tab 补全工具名，↑↓ 翻历史，Ctrl+C 清空当前行，Ctrl+D 退出。"));
    }

    /** JLine completer that suggests registered tool names for slash-commands. */
    private static final class ToolNameCompleter implements org.jline.reader.Completer {
        private final java.util.List<String> commands = java.util.List.of(
                "/help", "/tools", "/approve-mode", "/history", "/workspace",
                "/reset", "/bye", "/quit", "/exit", "/?");
        private final java.util.List<String> tools;

        ToolNameCompleter(Set<String> toolNames) {
            this.tools = new java.util.ArrayList<>(toolNames);
            java.util.Collections.sort(this.tools);
        }

        @Override
        public void complete(org.jline.reader.LineReader reader,
                            org.jline.reader.ParsedLine line,
                            java.util.List<org.jline.reader.Candidate> candidates) {
            String word = line.word();
            if (word.startsWith("/")) {
                for (String c : commands) {
                    if (c.startsWith(word)) candidates.add(new org.jline.reader.Candidate(c));
                }
            }
        }
    }

}

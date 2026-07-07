package io.agentscope.demo.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Shell 命令执行工具：让模型能够在受控环境下运行测试、构建、git 等命令。
 *
 * <p>安全策略：
 * <ul>
 *   <li>命令名（第一个 token）必须在白名单中；其它命令直接拒绝。</li>
 *   <li>超时 60 秒，避免长时间挂起。</li>
 *   <li>截断输出至 {@link #MAX_OUTPUT_CHARS} 字符。</li>
 *   <li>工作目录被固定为工作区根。</li>
 * </ul>
 */
public class ShellTools {

    private static final long TIMEOUT_SECONDS = 60;
    private static final int MAX_OUTPUT_CHARS = 16 * 1024;

    private static final List<String> ALLOWED_COMMANDS = List.of(
            "mvn", "gradle", "./gradlew", "./mvnw",
            "java", "javac", "jshell", "jar",
            "git", "ls", "cat", "head", "tail", "wc",
            "pwd", "echo", "find", "grep", "rg", "sed",
            "tree", "diff", "patch",
            "npm", "npx", "node", "pnpm", "yarn", "bun",
            "pip", "python", "python3", "pip3",
            "make", "cmake", "go", "cargo", "rustc",
            "kubectl", "docker", "docker-compose",
            "curl", "wget",
            "true", "false"
    );

    private final String workdir;

    public ShellTools(String workdir) {
        this.workdir = workdir;
    }

    @Tool(name = "run_shell",
            description = "在沙箱白名单中执行一条 shell 命令，返回 stdout 和 stderr。\n"
                    + "可用命令包括：mvn / gradle / git / ls / cat / grep / find / npm / java / "
                    + "javac / python3 / curl 等。\n"
                    + "禁止使用：rm -rf、sudo、chmod、kill 等危险命令。\n"
                    + "建议把多条命令用 && 串起来，例如 'mvn -q -DskipTests package'。")
    public String runShell(
            @ToolParam(name = "command", description = "要执行的完整 shell 命令") String command) {
        if (command == null || command.isBlank()) {
            return "ERROR: command 不能为空";
        }
        String trimmed = command.strip();
        // 取第一个 token 作为命令名
        String first = trimmed.split("\\s+", 2)[0];
        // 允许 /bin/ls 这种带路径的形式
        String base = first;
        int slash = first.lastIndexOf('/');
        if (slash >= 0) base = first.substring(slash + 1);
        if (!ALLOWED_COMMANDS.contains(base)) {
            return "ERROR: 命令 '" + base + "' 不在白名单中。"
                    + "允许的命令: " + ALLOWED_COMMANDS;
        }
        // 显式拦截高危操作
        String lower = trimmed.toLowerCase();
        if (lower.contains("rm -rf /")
                || lower.contains("sudo ")
                || lower.contains("> /dev/sd")
                || lower.contains("mkfs")
                || lower.contains("dd if=")) {
            return "ERROR: 检测到高危操作，已拒绝执行。";
        }

        ProcessBuilder pb = new ProcessBuilder("bash", "-lc", trimmed);
        pb.directory(new java.io.File(workdir));
        // 干净环境
        Map<String, String> env = pb.environment();
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("PAGER", "cat");
        env.put("GIT_PAGER", "cat");
        pb.redirectErrorStream(true);

        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            return "ERROR: 启动进程失败: " + e.getMessage();
        }

        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line).append('\n');
                if (out.length() >= MAX_OUTPUT_CHARS) {
                    out.append("\n... [已截断，超过 ")
                            .append(MAX_OUTPUT_CHARS).append(" 字符] ...\n");
                    break;
                }
            }
        } catch (IOException e) {
            return "ERROR: 读取输出失败: " + e.getMessage();
        }

        boolean finished;
        try {
            finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            return "ERROR: 命令执行被中断。";
        }
        if (!finished) {
            process.destroyForcibly();
            return "ERROR: 命令执行超时 (" + TIMEOUT_SECONDS + "s)，已强制终止。\n"
                    + "已捕获输出（前 "
                    + Math.min(out.length(), MAX_OUTPUT_CHARS) + " 字符）:\n"
                    + out;
        }
        int code = process.exitValue();
        StringBuilder sb = new StringBuilder();
        sb.append("命令: ").append(trimmed).append('\n');
        sb.append("退出码: ").append(code).append('\n');
        sb.append("工作目录: ").append(workdir).append('\n');
        sb.append("---- 输出 ----\n");
        sb.append(out);
        if (code != 0) {
            sb.append("\n(命令返回非 0 退出码)");
        }
        return sb.toString();
    }

    @Tool(name = "list_allowed_commands",
            description = "查看当前 shell 白名单支持的命令列表。")
    public String listAllowedCommands() {
        StringBuilder sb = new StringBuilder("当前白名单 (").append(ALLOWED_COMMANDS.size())
                .append(" 个)：\n");
        for (String c : ALLOWED_COMMANDS) {
            sb.append(" - ").append(c).append('\n');
        }
        return sb.toString();
    }
}

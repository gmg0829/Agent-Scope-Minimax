package io.agentscope.demo.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 文件系统工具集：读文件、写文件、列目录、搜索文本。
 *
 * <p>为了安全，所有路径都被约束在 {@link #root} 之下，超出范围的访问会返回错误。
 * Agent 在调用这些工具时只能看到相对路径或位于工作区内的绝对路径。
 */
public class FileSystemTools {

    private final Path root;

    public FileSystemTools(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public FileSystemTools(String root) {
        this(Paths.get(root));
    }

    public Path getRoot() {
        return root;
    }

    /** 把用户传入的相对/绝对路径解析并校验，必须落在 root 之下。 */
    private Path resolve(String input) throws IOException {
        Path candidate = Paths.get(input);
        if (!candidate.isAbsolute()) {
            candidate = root.resolve(input);
        }
        Path normalized = candidate.toAbsolutePath().normalize();
        if (!normalized.startsWith(root)) {
            throw new IOException(
                    "路径越界：'" + input + "' 不在工作区 '" + root + "' 之内，禁止访问。");
        }
        return normalized;
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / 1024.0 / 1024);
        return String.format("%.1f GB", bytes / 1024.0 / 1024 / 1024);
    }

    // ---------------------------------------------------------------------
    // 工具方法
    // ---------------------------------------------------------------------

    @Tool(name = "read_file",
            description = "读取指定路径的文本文件内容。可选 startLine/endLine 用于分片读取大文件，"
                    + "maxBytes 限制单次返回字节数（默认 256KB）。")
    public String readFile(
            @ToolParam(name = "path", description = "相对工作区或绝对路径") String path,
            @ToolParam(name = "start_line",
                    description = "起始行（从 1 开始；不传或为 0 表示从头）",
                    required = false) Integer startLine,
            @ToolParam(name = "end_line",
                    description = "结束行（含；不传则读到文件末尾）",
                    required = false) Integer endLine,
            @ToolParam(name = "max_bytes",
                    description = "最多返回的字节数，默认 262144 (256KB)",
                    required = false) Integer maxBytes) {
        try {
            Path p = resolve(path);
            if (!Files.exists(p)) {
                return "ERROR: 文件不存在: " + path;
            }
            if (Files.isDirectory(p)) {
                return "ERROR: 路径是目录而非文件，请改用 list_directory: " + path;
            }
            byte[] raw = Files.readAllBytes(p);
            int limit = maxBytes == null || maxBytes <= 0 ? 256 * 1024 : maxBytes;
            boolean truncated = raw.length > limit;
            byte[] slice = truncated ? java.util.Arrays.copyOf(raw, limit) : raw;
            String content = new String(slice, StandardCharsets.UTF_8);
            int from = startLine == null || startLine <= 0 ? 0 : Math.max(0, startLine - 1);
            String[] lines = content.split("\\r?\\n", -1);
            int to = endLine == null || endLine <= 0 ? lines.length
                    : Math.min(lines.length, endLine);
            StringBuilder sb = new StringBuilder();
            sb.append("文件: ").append(root.relativize(p)).append('\n');
            sb.append("总行数: ").append(lines.length)
                    .append("  本次范围: ").append(from + 1).append('-').append(to).append('\n');
            sb.append("字节: ").append(formatSize(raw.length));
            if (truncated) {
                sb.append("  （已截断，仅返回前 ")
                        .append(formatSize(limit)).append("）");
            }
            sb.append("\n---- 内容 ----\n");
            for (int i = from; i < to; i++) {
                sb.append(String.format("%6d  %s\n", i + 1, lines[i]));
            }
            return sb.toString();
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    @Tool(name = "write_file",
            description = "创建或覆盖一个文本文件。写入前会校验路径在工作区内，"
                    + "mode=append 表示追加到现有文件末尾。")
    public String writeFile(
            @ToolParam(name = "path", description = "目标文件路径") String path,
            @ToolParam(name = "content", description = "要写入的完整内容") String content,
            @ToolParam(name = "mode",
                    description = "overwrite（覆盖，默认）或 append（追加）",
                    required = false) String mode) {
        try {
            Path p = resolve(path);
            Files.createDirectories(p.getParent());
            boolean append = "append".equalsIgnoreCase(mode);
            if (append) {
                Files.writeString(p, content, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } else {
                Files.writeString(p, content, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            }
            long size = Files.size(p);
            return "OK: 已" + (append ? "追加" : "写入")
                    + " " + content.length() + " 字符到 "
                    + root.relativize(p)
                    + "（文件总大小 " + formatSize(size) + "）";
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    @Tool(name = "list_directory",
            description = "列出指定目录下的文件和子目录。maxDepth 控制递归深度，"
                    + "默认 1（仅当前层）。返回包含名称、类型和大小的列表。")
    public String listDirectory(
            @ToolParam(name = "path",
                    description = "目录路径，传 '.' 表示工作区根",
                    required = false) String path,
            @ToolParam(name = "max_depth",
                    description = "递归深度，1 表示仅当前层，默认 1，最大 5",
                    required = false) Integer maxDepth) {
        try {
            Path p = resolve(path == null || path.isBlank() ? "." : path);
            if (!Files.exists(p)) {
                return "ERROR: 目录不存在: " + path;
            }
            if (!Files.isDirectory(p)) {
                return "ERROR: 路径不是目录: " + path;
            }
            int depth = maxDepth == null || maxDepth <= 0 ? 1 : Math.min(5, maxDepth);
            StringBuilder sb = new StringBuilder();
            sb.append("目录: ").append(root.relativize(p)).append('\n');
            walk(sb, p, 0, depth, "");
            return sb.toString();
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    private void walk(StringBuilder sb, Path dir, int cur, int max, String indent)
            throws IOException {
        List<Path> entries = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            entries.addAll(s.sorted().toList());
        }
        for (Path child : entries) {
            String name = child.getFileName().toString();
            if (name.startsWith(".") || name.equals("node_modules")
                    || name.equals("target") || name.equals("build")
                    || name.equals("dist") || name.equals(".git")) {
                continue;
            }
            boolean isDir = Files.isDirectory(child);
            sb.append(indent).append(isDir ? "📁 " : "📄 ").append(name);
            if (!isDir) {
                try {
                    sb.append("  (").append(formatSize(Files.size(child))).append(')');
                } catch (IOException ignored) {
                    sb.append("  (size unknown)");
                }
            }
            sb.append('\n');
            if (isDir && cur + 1 < max) {
                walk(sb, child, cur + 1, max, indent + "  ");
            }
        }
    }

    @Tool(name = "search_text",
            description = "在工作区内递归搜索包含关键字的文件，支持简单的通配符过滤（glob，"
                    + "如 '*.java'、'*.py'）。返回匹配的文件路径、行号和单行内容。")
    public String searchText(
            @ToolParam(name = "query", description = "要搜索的字符串") String query,
            @ToolParam(name = "file_glob",
                    description = "文件名 glob 过滤，如 '*.java'；不传则搜索所有文本文件",
                    required = false) String fileGlob,
            @ToolParam(name = "max_results",
                    description = "最大返回条数，默认 50",
                    required = false) Integer maxResults) {
        if (query == null || query.isEmpty()) {
            return "ERROR: query 不能为空";
        }
        int limit = maxResults == null || maxResults <= 0 ? 50 : maxResults;
        List<String> matches = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile).forEach(p -> {
                if (matches.size() >= limit) return;
                Path rel = root.relativize(p);
                String name = p.getFileName().toString();
                if (fileGlob != null && !fileGlob.isBlank()) {
                    if (!matchGlob(name, fileGlob)) return;
                }
                // 忽略二进制大文件
                try {
                    if (Files.size(p) > 2 * 1024 * 1024) return;
                } catch (IOException ignored) {
                    return;
                }
                try {
                    List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                    for (int i = 0; i < lines.size(); i++) {
                        if (matches.size() >= limit) return;
                        String line = lines.get(i);
                        if (line.contains(query)) {
                            matches.add(rel + ":" + (i + 1) + ": " + line.trim());
                        }
                    }
                } catch (IOException ignored) {
                    // 跳过不可读文件
                }
            });
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
        if (matches.isEmpty()) {
            return "未在工作区中找到包含 \"" + query + "\" 的内容。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("命中 ").append(matches.size()).append(" 条：\n");
        for (String m : matches) {
            sb.append(m).append('\n');
        }
        if (matches.size() == limit) {
            sb.append("(已截断至 ").append(limit).append(" 条；可缩小 glob 重新搜索)");
        }
        return sb.toString();
    }

    /** 极简 glob：仅支持 * 和 ?。 */
    private static boolean matchGlob(String name, String glob) {
        String regex = "";
        for (char c : glob.toCharArray()) {
            if (c == '*') regex += ".*";
            else if (c == '?') regex += '.';
            else if (Character.isLetterOrDigit(c)) regex += c;
            else regex += "\\" + c;
        }
        return name.matches(regex);
    }
}

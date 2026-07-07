package io.agentscope.demo.tools;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 代码编辑工具：让模型以"先看后改"的方式精确修改源码。
 *
 * <p>提供三类原子操作：
 * <ul>
 *   <li>{@code apply_patch}：基于 unified diff 风格的 patch 描述做精确替换</li>
 *   <li>{@code replace_block}：基于文本块（old_text/new_text）的成对替换</li>
 *   <li>{@code insert_at_line}：在指定行号位置插入一段新内容</li>
 * </ul>
 *
 * <p>所有写入路径都被约束在工作区内，参考 {@link FileSystemTools} 的越界保护。
 */
public class CodePatchTools {

    private final Path root;

    public CodePatchTools(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public CodePatchTools(String root) {
        this(Paths.get(root));
    }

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

    // ---------------------------------------------------------------------
    // 工具方法
    // ---------------------------------------------------------------------

    @Tool(name = "apply_patch",
            description = "对单个文件应用一段 unified diff 格式的 patch。\n"
                    + "格式示例：\n"
                    + "@@ -10,3 +10,4 @@\n"
                    + " context line\n"
                    + "-removed line\n"
                    + "+added line 1\n"
                    + "+added line 2\n"
                    + " more context\n"
                    + "\n"
                    + "支持多个 @@ 段。Hunk header 中行数可省略（默认 1）。"
                    + "首行 / 末行必须以 @@ 开头 / 结尾标记。")
    public String applyPatch(
            @ToolParam(name = "path", description = "要修改的文件路径") String path,
            @ToolParam(name = "patch", description = "unified diff 内容") String patch) {
        try {
            Path p = resolve(path);
            if (!Files.exists(p)) {
                return "ERROR: 文件不存在: " + path;
            }
            String original = Files.readString(p, StandardCharsets.UTF_8);
            String[] originalLines = original.split("\\R", -1);

            String[] patchLines = patch.split("\\R", -1);

            // 收集所有 (oldStart, additionsLines) 段
            List<int[]> starts = new ArrayList<>();
            List<List<String>> additionsByHunk = new ArrayList<>();
            List<Integer> oldCounts = new ArrayList<>();
            int i = 0;
            int hunks = 0;
            while (i < patchLines.length) {
                String line = patchLines[i];
                if (line.startsWith("@@")) {
                    int[] meta = parseHunkHeader(line);
                    if (meta == null) {
                        return "ERROR: 非法 hunk header: " + line;
                    }
                    int oldStart = meta[0];
                    int oldCount = meta[1];
                    i++;
                    List<String> adds = new ArrayList<>();
                    int oldSeen = 0;
                    while (i < patchLines.length && !patchLines[i].startsWith("@@")) {
                        String pl = patchLines[i];
                        if (pl.isEmpty()) {
                            oldSeen++;
                        } else {
                            char c = pl.charAt(0);
                            String body = pl.substring(1);
                            switch (c) {
                                case ' ' -> oldSeen++;
                                case '-' -> { /* removed; not kept */ }
                                case '+' -> adds.add(body);
                                default -> { /* skip meta lines */ }
                            }
                        }
                        i++;
                    }
                    if (oldSeen != oldCount) {
                        return "ERROR: hunk 行数不匹配 header (" + line
                                + "): 实际 " + oldSeen + "，期望 " + oldCount;
                    }
                    starts.add(new int[] {oldStart});
                    oldCounts.add(oldCount);
                    additionsByHunk.add(adds);
                    hunks++;
                } else {
                    i++;
                }
            }

            // 倒序应用 hunk，避免行号偏移
            for (int idx = starts.size() - 1; idx >= 0; idx--) {
                int oldStart = starts.get(idx)[0];
                int oldCount = oldCounts.get(idx);
                int startIdx = oldStart - 1;
                int endIdx = startIdx + oldCount;
                if (startIdx < 0 || endIdx > originalLines.length) {
                    return "ERROR: hunk 范围越界: @@ -" + oldStart + "," + oldCount
                            + " （文件总行数 " + originalLines.length + "）";
                }
                String[] newLines = new String[originalLines.length - oldCount
                        + additionsByHunk.get(idx).size()];
                System.arraycopy(originalLines, 0, newLines, 0, startIdx);
                int k = startIdx;
                for (String a : additionsByHunk.get(idx)) {
                    newLines[k++] = a;
                }
                System.arraycopy(originalLines, endIdx, newLines, k,
                        originalLines.length - endIdx);
                originalLines = newLines;
            }

            String newContent = String.join("\n", originalLines);
            if (!newContent.endsWith("\n") && original.endsWith("\n")) {
                newContent += "\n";
            }
            Files.writeString(p, newContent, StandardCharsets.UTF_8);
            return "OK: 已对 " + root.relativize(p)
                    + " 应用 " + hunks + " 个 hunk。新长度 " + newContent.length()
                    + " 字符（旧 " + original.length() + "）。";
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    /** 解析 @@ -oldStart,oldCount +newStart,newCount @@ 形式的 hunk header。 */
    private static int[] parseHunkHeader(String header) {
        Pattern p = Pattern.compile(
                "^@@\\s+-(\\d+)(?:,(\\d+))?\\s+\\+(\\d+)(?:,(\\d+))?\\s+@@");
        Matcher m = p.matcher(header);
        if (!m.find()) return null;
        int oldStart = Integer.parseInt(m.group(1));
        int oldCount = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
        return new int[] {oldStart, oldCount};
    }

    @Tool(name = "replace_block",
            description = "在指定文件中查找 old_text 并替换为 new_text。oldText 必须唯一匹配，"
                    + "否则报错。replaceAll=true 时替换所有出现。")
    public String replaceBlock(
            @ToolParam(name = "path", description = "目标文件路径") String path,
            @ToolParam(name = "old_text", description = "要被替换的文本片段") String oldText,
            @ToolParam(name = "new_text", description = "替换后的新文本") String newText,
            @ToolParam(name = "replace_all",
                    description = "是否替换所有匹配，默认 false（仅替换首次）",
                    required = false) Boolean replaceAll) {
        try {
            Path p = resolve(path);
            if (!Files.exists(p)) {
                return "ERROR: 文件不存在: " + path;
            }
            String content = Files.readString(p, StandardCharsets.UTF_8);
            int occurrences = countOccurrences(content, oldText);
            if (occurrences == 0) {
                return "ERROR: 在 " + path + " 中未找到 old_text。请先 read_file 确认。";
            }
            boolean all = Boolean.TRUE.equals(replaceAll);
            if (occurrences > 1 && !all) {
                return "ERROR: old_text 出现 " + occurrences
                        + " 次，请提供更精确的片段或设置 replace_all=true。";
            }
            String updated = all
                    ? content.replace(oldText, newText)
                    : content.replaceFirst(java.util.regex.Pattern.quote(oldText),
                            Matcher.quoteReplacement(newText));
            Files.writeString(p, updated, StandardCharsets.UTF_8);
            return "OK: 已替换 " + (all ? occurrences : 1) + " 处。"
                    + "文件长度 " + content.length() + " -> " + updated.length() + " 字符。";
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    private static int countOccurrences(String haystack, String needle) {
        if (needle.isEmpty()) return 0;
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) != -1) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    @Tool(name = "insert_at_line",
            description = "在文件指定行号处插入一段文本（原行内容后移）。"
                    + "line=0 表示文件开头；line=-1 或超出行号表示追加到末尾。")
    public String insertAtLine(
            @ToolParam(name = "path", description = "目标文件路径") String path,
            @ToolParam(name = "line", description = "插入位置（1-based；0 表示开头；-1 表示末尾）")
                    int line,
            @ToolParam(name = "content", description = "要插入的内容（可包含换行）") String content) {
        try {
            Path p = resolve(path);
            if (!Files.exists(p)) {
                return "ERROR: 文件不存在: " + path;
            }
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            int pos;
            if (line <= 0) {
                pos = 0;
            } else if (line > lines.size()) {
                pos = lines.size();
            } else {
                pos = line - 1;
            }
            List<String> inserted = List.of(content.split("\\R", -1));
            List<String> out = new ArrayList<>();
            out.addAll(lines.subList(0, pos));
            out.addAll(inserted);
            out.addAll(lines.subList(pos, lines.size()));
            Files.write(p, out, StandardCharsets.UTF_8);
            return "OK: 已在 " + path + " 第 " + (pos + 1) + " 行后插入 "
                    + inserted.size() + " 行（原 " + lines.size()
                    + " 行 -> 新 " + out.size() + " 行）。";
        } catch (IOException e) {
            return "ERROR: " + e.getMessage();
        }
    }
}

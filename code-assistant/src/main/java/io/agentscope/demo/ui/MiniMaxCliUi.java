package io.agentscope.demo.ui;

import java.io.PrintStream;

/**
 * 极简 ANSI 颜色 helper。
 *
 * <p>用于给 CLI 输出上色：用户输入、模型回答、工具调用、错误分别用不同颜色。
 * 检测不到 TERM/NO_COLOR 时自动降级为无颜色。
 */
public final class MiniMaxCliUi {

    public static final String RESET = "\u001B[0m";
    public static final String BOLD = "\u001B[1m";
    public static final String DIM = "\u001B[2m";
    public static final String ITALIC = "\u001B[3m";

    public static final String FG_USER = "\u001B[36m";       // cyan
    public static final String FG_MODEL = "\u001B[35m";      // magenta
    public static final String FG_TOOL = "\u001B[33m";       // yellow
    public static final String FG_TOOL_RESULT = "\u001B[90m"; // bright black
    public static final String FG_ERROR = "\u001B[31m";      // red
    public static final String FG_HINT = "\u001B[32m";       // green
    public static final String FG_MUTED = "\u001B[90m";      // bright black

    private static final boolean ENABLED = detectAnsi();

    private MiniMaxCliUi() {}

    private static boolean detectAnsi() {
        String noColor = System.getenv("NO_COLOR");
        if (noColor != null && !noColor.isEmpty()) return false;
        String term = System.getenv().getOrDefault("TERM", "");
        if (term.equals("dumb") || term.isEmpty()) return false;
        return true;
    }

    public static String paint(String text, String style) {
        if (!ENABLED || text == null || text.isEmpty()) return text;
        return style + text + RESET;
    }

    public static String promptPrefix() {
        return paint(">>>", BOLD + FG_USER);
    }

    public static String banner(String text) {
        return paint(text, BOLD + FG_HINT);
    }

    public static String userLabel() {
        return paint("👤  你", BOLD + FG_USER);
    }

    public static String modelLabel() {
        return paint("🤖  模型", BOLD + FG_MODEL);
    }

    public static String toolLabel(String name, String args) {
        String head = paint("🔧 工具调用: ", BOLD + FG_TOOL)
                + paint(name, BOLD);
        if (args != null && !args.isBlank()) {
            head += paint("(" + args + ")", FG_TOOL);
        }
        return head;
    }

    public static String toolResult(String text) {
        return paint("↳ ", DIM + FG_TOOL_RESULT)
                + paint(text, FG_TOOL_RESULT);
    }

    public static String error(String text) {
        return paint("⚠  " + text, FG_ERROR);
    }

    public static String muted(String text) {
        return paint(text, FG_MUTED);
    }

    public static String hint(String text) {
        return paint(text, FG_HINT);
    }

    public static String italic(String text) {
        return paint(text, ITALIC + FG_MUTED);
    }

    public static void println(PrintStream out, String text) {
        out.println(text);
    }

    public static void flush(PrintStream out) {
        out.flush();
    }
}

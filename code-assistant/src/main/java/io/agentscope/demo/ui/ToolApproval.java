package io.agentscope.demo.ui;

import java.util.Set;

/**
 * 工具审批策略：决定哪些工具调用前需要 y/N 确认。
 *
 * <p>默认拦截"会修改文件或执行 shell"的工具。
 * 只读类工具（list_directory / read_file / search_text / list_allowed_commands）默认放行。
 *
 * <p>通过环境变量覆盖：
 * <ul>
 *   <li><code>MINIMAX_APPROVE_MODE=auto</code> —— 关闭审批，全部放行</li>
 *   <li><code>MINIMAX_APPROVE_TOOLS=run_shell,apply_patch</code> —— 自定义审批列表</li>
 * </ul>
 */
public final class ToolApproval {

    public enum Decision { APPROVE, REJECT }

    public static final Set<String> DEFAULT_NEEDS_APPROVAL = Set.of(
            "write_file",
            "apply_patch",
            "replace_block",
            "insert_at_line",
            "run_shell"
    );

    private final Set<String> needsApproval;
    private final boolean enabled;

    public ToolApproval() {
        String mode = System.getenv().getOrDefault("MINIMAX_APPROVE_MODE",
                System.getProperty("MINIMAX_APPROVE_MODE", "ask"));
        this.enabled = !"auto".equalsIgnoreCase(mode);

        String custom = System.getenv("MINIMAX_APPROVE_TOOLS");
        if (custom == null || custom.isBlank()) {
            custom = System.getProperty("MINIMAX_APPROVE_TOOLS");
        }
        if (custom != null && !custom.isBlank()) {
            this.needsApproval = Set.of(custom.split(","));
        } else {
            this.needsApproval = DEFAULT_NEEDS_APPROVAL;
        }
    }

    public boolean requiresApproval(String toolName) {
        return enabled && needsApproval.contains(toolName);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Set<String> getNeedsApproval() {
        return needsApproval;
    }
}

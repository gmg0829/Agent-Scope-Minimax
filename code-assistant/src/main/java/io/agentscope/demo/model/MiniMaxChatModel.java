package io.agentscope.demo.model;

import io.agentscope.core.formatter.Formatter;
import io.agentscope.core.formatter.openai.OpenAIChatFormatter;
import io.agentscope.core.formatter.openai.dto.OpenAIMessage;
import io.agentscope.core.formatter.openai.dto.OpenAIRequest;
import io.agentscope.core.formatter.openai.dto.OpenAIResponse;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.OpenAIChatModel;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.model.transport.HttpTransport;
import java.util.List;
import reactor.core.publisher.Flux;

/**
 * MiniMax 模型适配器。
 *
 * <p>MiniMax（minimaxi.com / MiniMax）对外暴露 OpenAI 兼容的
 * <code>/v1/chat/completions</code> 端点，因此直接复用 AgentScope v1 内置的
 * {@link OpenAIChatModel}（位于 <code>io.agentscope.core.model</code>），
 * 仅需将 <code>baseUrl</code> 切换到 MiniMax 网关。
 *
 * <p>本类实现 {@link Model} 接口，内部持有一个 {@link OpenAIChatModel} 实例
 * 作为代理，将 stream/getModelName 调用完全委托给它。
 *
 * <p>默认配置：
 * <ul>
 *   <li>baseUrl：<code>https://api.minimaxi.chat/v1</code></li>
 *   <li>默认模型：<code>MiniMax-Text-01</code>（MiniMax 通用对话模型）</li>
 *   <li>可改为 <code>MiniMax-VL-01</code> 等其它模型名</li>
 * </ul>
 *
 * <p>环境变量：
 * <ul>
 *   <li><code>MINIMAX_API_KEY</code>：MiniMax 平台 API Key</li>
 *   <li><code>MINIMAX_MODEL</code>：覆盖默认模型名</li>
 *   <li><code>MINIMAX_BASE_URL</code>：覆盖默认 baseUrl</li>
 * </ul>
 */
public class MiniMaxChatModel implements Model {

    /** MiniMax 官方默认 baseUrl。 */
    public static final String DEFAULT_BASE_URL = "https://api.minimaxi.chat/v1";

    /** MiniMax 默认模型名。 */
    public static final String DEFAULT_MODEL_NAME = "MiniMax-Text-01";

    private final OpenAIChatModel delegate;

    private MiniMaxChatModel(Builder b) {
        this.delegate = b.toOpenAIBuilder().build();
    }

    /** 使用 {@link #builder()} 构造模型，详见 {@link Builder}。 */
    public static Builder builder() {
        return new Builder();
    }

    /** 读取 API Key，优先环境变量，其次系统属性。 */
    public static String resolveApiKey() {
        String key = System.getenv("MINIMAX_API_KEY");
        if (key == null || key.isBlank()) {
            key = System.getProperty("MINIMAX_API_KEY");
        }
        return key;
    }

    /**
     * 静态便捷方法：基于环境变量一键创建 MiniMax 模型。
     */
    public static MiniMaxChatModel fromEnv() {
        Builder b = builder();
        String key = resolveApiKey();
        if (key == null || key.isBlank()) {
            throw new IllegalStateException(
                    "未配置 MINIMAX_API_KEY 环境变量，无法创建 MiniMax 模型。"
                            + "请在 https://api.minimaxi.chat 申请 key 后再运行。");
        }
        b.apiKey(key);

        String model = System.getenv("MINIMAX_MODEL");
        if (model == null || model.isBlank()) {
            model = System.getProperty("MINIMAX_MODEL", DEFAULT_MODEL_NAME);
        }
        b.modelName(model);

        String baseUrl = System.getenv("MINIMAX_BASE_URL");
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = System.getProperty("MINIMAX_BASE_URL", DEFAULT_BASE_URL);
        }
        b.baseUrl(baseUrl);
        return b.build();
    }

    // ---- Model 接口实现 ----

    @Override
    public Flux<ChatResponse> stream(List<Msg> msgs, List<ToolSchema> tools, GenerateOptions options) {
        return delegate.stream(msgs, tools, options);
    }

    @Override
    public String getModelName() {
        return delegate.getModelName();
    }

    /**
     * Builder：对外屏蔽 {@link OpenAIChatModel.Builder} 细节，
     * 同时允许高级用户直接访问底层 builder（{@link #openAIBuilder()}）。
     */
    public static class Builder {
        private String apiKey;
        private String modelName = DEFAULT_MODEL_NAME;
        private String baseUrl = DEFAULT_BASE_URL;
        private boolean stream = true;
        private GenerateOptions defaultOptions;
        private String endpointPath;
        private Formatter<OpenAIMessage, OpenAIResponse, OpenAIRequest> formatter;
        private HttpTransport httpTransport;

        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        public Builder defaultOptions(GenerateOptions options) {
            this.defaultOptions = options;
            return this;
        }

        public Builder endpointPath(String path) {
            this.endpointPath = path;
            return this;
        }

        public Builder formatter(
                Formatter<OpenAIMessage, OpenAIResponse, OpenAIRequest> formatter) {
            this.formatter = formatter;
            return this;
        }

        public Builder httpTransport(HttpTransport transport) {
            this.httpTransport = transport;
            return this;
        }

        /** 高级入口：直接获取底层 {@link OpenAIChatModel.Builder}。 */
        public OpenAIChatModel.Builder openAIBuilder() {
            return toOpenAIBuilder();
        }

        OpenAIChatModel.Builder toOpenAIBuilder() {
            OpenAIChatModel.Builder b = OpenAIChatModel.builder()
                    .apiKey(apiKey)
                    .modelName(modelName)
                    .baseUrl(baseUrl)
                    .stream(stream);
            if (defaultOptions != null) {
                b.generateOptions(defaultOptions);
            }
            if (endpointPath != null) {
                b.endpointPath(endpointPath);
            }
            // MiniMax 与 OpenAI Chat Completions 协议一致，使用标准 formatter。
            b.formatter(formatter != null ? formatter : new OpenAIChatFormatter());
            if (httpTransport != null) {
                b.httpTransport(httpTransport);
            }
            return b;
        }

        public MiniMaxChatModel build() {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalArgumentException("MiniMax apiKey 不能为空");
            }
            if (modelName == null || modelName.isBlank()) {
                throw new IllegalArgumentException("MiniMax modelName 不能为空");
            }
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalArgumentException("MiniMax baseUrl 不能为空");
            }
            return new MiniMaxChatModel(this);
        }
    }

    // ---- 演示用：直接调用，验证模型可用 ----

    /**
     * 简单自测入口：执行一次 <code>stream</code> 调用并打印首个响应块。
     */
    public static void main(String[] args) {
        MiniMaxChatModel model;
        try {
            model = MiniMaxChatModel.fromEnv();
        } catch (Exception e) {
            System.err.println("[MiniMax] " + e.getMessage());
            System.exit(1);
            return;
        }
        Msg hello = Msg.builder()
                .textContent("用一句话介绍你自己。")
                .build();
        Flux<ChatResponse> flux = model.stream(
                List.of(hello), List.<ToolSchema>of(), null);
        flux.doOnNext(resp -> {
                    List<io.agentscope.core.message.ContentBlock> blocks = resp.getContent();
                    for (var block : blocks) {
                        if (block instanceof io.agentscope.core.message.TextBlock tb) {
                            System.out.print(tb.getText());
                        } else {
                            System.out.print(block.toString());
                        }
                    }
                })
                .doOnError(err -> {
                    System.err.println("\n[MiniMax] 调用失败：" + err.getMessage());
                    err.printStackTrace();
                })
                .doOnComplete(() -> System.out.println("\n--- done ---"))
                .blockLast();
    }
}

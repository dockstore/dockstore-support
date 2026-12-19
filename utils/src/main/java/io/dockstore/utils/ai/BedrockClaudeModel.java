package io.dockstore.utils.ai;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.InvokeModelResponse;

public class BedrockClaudeModel extends BaseAIModel {
    private static final Logger LOG = LoggerFactory.getLogger(BedrockClaudeModel.class);
    private static final Gson GSON = new Gson();
    // Anthropic API version must be the value below.
    // See https://docs.aws.amazon.com/bedrock/latest/userguide/model-parameters-anthropic-claude-messages.html#model-parameters-anthropic-claude-messages-request-response
    private static final String ANTHROPIC_API_VERSION = "bedrock-2023-05-31";

    // Extra output tokens granted to models that think, because thinking counts against the output token limit.
    // Without it, a prompt that allows only a few output tokens would be truncated before the model wrote any text.
    private static final int THINKING_OUTPUT_TOKENS = 4096;

    private final ClaudeModelType modelType;
    private final BedrockRuntimeClient bedrockRuntimeClient;

    public BedrockClaudeModel(ClaudeModelType modelType) {
        this(modelType, BedrockRuntimeClient.builder()
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build());
    }

    BedrockClaudeModel(ClaudeModelType modelType, BedrockRuntimeClient bedrockRuntimeClient) {
        super(modelType);
        this.modelType = modelType;
        this.bedrockRuntimeClient = bedrockRuntimeClient;
    }

    @Override
    public Response submitPrompt(Prompt prompt) {
        final String nativeRequest = createNativeClaudeRequest(prompt);

        // Encode and send the request to the Bedrock Runtime.
        InvokeModelResponse response = bedrockRuntimeClient.invokeModel(request -> request
                .body(SdkBytes.fromUtf8String(nativeRequest))
                .modelId(this.getModelName())
        );

        return toResponse(GSON.fromJson(response.body().asUtf8String(), ClaudeResponse.class));
    }

    Response toResponse(ClaudeResponse claudeResponse) {
        final String stopReason = claudeResponse.stopReason();
        if ("refusal".equals(stopReason)) {
            throw new RefusalException("Model %s declined to respond".formatted(getModelName()));
        }

        // A response can contain non-text blocks, such as the thinking blocks that precede the text, so select by type rather than position.
        final List<ClaudeResponse.Content> content = claudeResponse.content() == null ? List.of() : claudeResponse.content();
        final String text = content.stream()
                .filter(block -> "text".equals(block.type()) && block.text() != null)
                .map(ClaudeResponse.Content::text)
                .collect(Collectors.joining());
        final boolean isTruncated = "max_tokens".equals(stopReason);
        final ClaudeResponse.Usage claudeUsage = claudeResponse.usage();
        final Usage usage = new Usage(claudeUsage.inputTokens(), claudeUsage.cacheWriteTokens(), claudeUsage.cacheReadTokens(), claudeUsage.outputTokens());

        return new Response(text, isTruncated, usage.inputTokens(), usage.outputTokens(), calculateCost(usage), stopReason);
    }

    // Format the request payload using the model's native structure, including only the parameters that the model accepts.
    // See https://docs.aws.amazon.com/bedrock/latest/userguide/model-parameters-anthropic-claude-messages.html#model-parameters-anthropic-claude-messages-request-response for examples
    String createNativeClaudeRequest(Prompt prompt) {
        List<ClaudeRequest.Content> systemContent = toClaudeContent(prompt.systemContent());
        List<ClaudeRequest.Content> userContent = toClaudeContent(prompt.userContent());
        final boolean canThink = modelType.usesAdaptiveThinking();
        final boolean shouldThink = canThink && prompt.thinking();
        final Prompt.Effort effort = prompt.effort() != null ? prompt.effort() : modelType.getDefaultEffort();
        if (canThink && !shouldThink && effort.compareTo(Prompt.Effort.HIGH) > 0) {
            throw new IllegalArgumentException("Model %s does not support effort %s when thinking is disabled".formatted(getModelName(), effort));
        }
        ClaudeRequest claudeRequest = new ClaudeRequest(
            ANTHROPIC_API_VERSION,
            shouldThink ? prompt.outputTokens() + THINKING_OUTPUT_TOKENS : prompt.outputTokens(),
            modelType.supportsSampling() ? prompt.temperature() : null,
            canThink ? new ClaudeRequest.Thinking(shouldThink ? "adaptive" : "disabled") : null,
            canThink ? new ClaudeRequest.OutputConfig(effort.name().toLowerCase(Locale.ROOT)) : null,
            nullIfEmpty(systemContent),
            List.of(new ClaudeRequest.Message("user", userContent))
        );
        return GSON.toJson(claudeRequest);
    }

    private List<ClaudeRequest.Content> toClaudeContent(List<Prompt.Content> content) {
        List<ClaudeRequest.Content> result = new ArrayList<>();
        for (int i = 0; i < content.size(); i++) {
            if (content.get(i) instanceof Prompt.Textable textable) {
                boolean cacheable = i + 1 < content.size() && content.get(i + 1) instanceof Prompt.CacheMarker;
                result.add(new ClaudeRequest.Content("text", textable.toText(), cacheable ? new ClaudeRequest.CacheControl("ephemeral") : null));
            }
        }
        return result;
    }

    private <T> List<T> nullIfEmpty(List<T> values) {
        return values.isEmpty() ? null : values;
    }
}

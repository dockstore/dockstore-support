package io.dockstore.utils.ai;

import io.dockstore.utils.ai.AIModel.Prompt.Effort;
import io.dockstore.utils.ai.AIModel.Usage;
import io.dockstore.utils.ai.ClaudePricing.Rates;

/**
 * The Claude models that we can invoke, along with the properties that vary between them:
 * pricing, context length, and which request parameters they accept.
 */
@SuppressWarnings("checkstyle:MagicNumber")
public enum ClaudeModelType implements AIModelType {
    CLAUDE_3_5_SONNET("us.anthropic.claude-3-5-sonnet-20240620-v1:0", ClaudePricing.flat(Rates.perMillionTokens(3.00, 15.00, 3.75, 0.30)), 200_000, Sampling.SUPPORTED, Thinking.NONE),
    CLAUDE_3_HAIKU("us.anthropic.claude-3-haiku-20240307-v1:0", ClaudePricing.flat(Rates.perMillionTokens(0.25, 1.25, 0.30, 0.03)), 200_000, Sampling.SUPPORTED, Thinking.NONE),
    CLAUDE_4_5_HAIKU("us.anthropic.claude-haiku-4-5-20251001-v1:0", ClaudePricing.flat(Rates.perMillionTokens(1.00, 5.00, 1.25, 0.10)), 200_000, Sampling.SUPPORTED, Thinking.NONE),
    CLAUDE_4_6_SONNET("us.anthropic.claude-sonnet-4-6", ClaudePricing.flat(Rates.perMillionTokens(3.00, 15.00, 3.75, 0.30)), 200_000, Sampling.SUPPORTED, Thinking.NONE),
    // Haiku 5.5 rejects temperature/top_k, thinks by default, and bills prompts over 100K tokens at a higher rate.
    CLAUDE_5_5_HAIKU("us.anthropic.claude-haiku-5-5", ClaudePricing.tiered(Rates.perMillionTokens(0.10, 0.50, 0.125, 0.01), 100_000, Rates.perMillionTokens(0.50, 2.50, 0.625, 0.05)), 1_000_000, Sampling.UNSUPPORTED, Thinking.ADAPTIVE);

    /**
     * Whether the model accepts sampling parameters, such as temperature.
     */
    public enum Sampling { SUPPORTED, UNSUPPORTED }

    /**
     * How the model thinks before it responds.
     * NONE: the model does not think unless asked to, and we never ask.
     * ADAPTIVE: the model decides how much to think, guided by an effort level, and thinking consumes output tokens.
     */
    public enum Thinking { NONE, ADAPTIVE }

    private final String modelId;
    private final ClaudePricing pricing;
    private final int maxContextLength;
    private final Sampling sampling;
    private final Thinking thinking;

    ClaudeModelType(String modelId, ClaudePricing pricing, int maxContextLength, Sampling sampling, Thinking thinking) {
        this.modelId = modelId;
        this.pricing = pricing;
        this.maxContextLength = maxContextLength;
        this.sampling = sampling;
        this.thinking = thinking;
    }

    @Override
    public String getModelId() {
        return modelId;
    }

    @Override
    public int getMaxContextLength() {
        return maxContextLength;
    }

    @Override
    public double calculateCost(Usage usage) {
        return pricing.calculateCost(usage);
    }

    public ClaudePricing getPricing() {
        return pricing;
    }

    public boolean supportsSampling() {
        return sampling == Sampling.SUPPORTED;
    }

    public boolean usesAdaptiveThinking() {
        return thinking == Thinking.ADAPTIVE;
    }

    /**
     * Returns the effort level to use when the prompt does not specify one.
     * Our prompts are simple, high-volume summarization and classification requests, for which low effort is recommended.
     */
    public Effort getDefaultEffort() {
        return Effort.LOW;
    }
}

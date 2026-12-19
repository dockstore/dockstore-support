package io.dockstore.utils.ai;

import io.dockstore.utils.ai.AIModel.Usage;

/**
 * Describes how a Claude model is priced.
 * Older models have a single rate card, so their cost is linear in the number of tokens.
 * Newer models (for example, Claude Haiku 5.5) bill the entire request on a more expensive rate card
 * when the prompt is longer than a threshold, which makes the cost a non-linear function of the token counts.
 * @param rates the rate card for prompts at or under the long prompt threshold
 * @param longPromptThreshold the largest prompt, in input tokens, billed at the regular rates
 * @param longPromptRates the rate card for prompts over the long prompt threshold
 */
public record ClaudePricing(Rates rates, long longPromptThreshold, Rates longPromptRates) {

    /**
     * Creates a pricing with one rate card that applies to prompts of any length.
     */
    public static ClaudePricing flat(Rates rates) {
        return new ClaudePricing(rates, Long.MAX_VALUE, rates);
    }

    /**
     * Creates a pricing that bills prompts longer than the specified threshold at different rates.
     */
    public static ClaudePricing tiered(Rates rates, long longPromptThreshold, Rates longPromptRates) {
        return new ClaudePricing(rates, longPromptThreshold, longPromptRates);
    }

    /**
     * Returns the rate card that applies to a request with the specified usage.
     */
    public Rates ratesFor(Usage usage) {
        return usage.inputTokens() > longPromptThreshold ? longPromptRates : rates;
    }

    /**
     * Calculates the cost in USD of a request with the specified usage.
     */
    public double calculateCost(Usage usage) {
        Rates applicable = ratesFor(usage);
        return usage.uncachedInputTokens() * applicable.uncachedInput()
            + usage.cacheWriteTokens() * applicable.cacheWrite()
            + usage.cacheReadTokens() * applicable.cacheRead()
            + usage.outputTokens() * applicable.output();
    }

    /**
     * A rate card, in USD per token.
     */
    public record Rates(double uncachedInput, double output, double cacheWrite, double cacheRead) {

        private static final double TOKENS_PER_MILLION = 1_000_000;

        /**
         * Creates a rate card from prices in USD per million tokens, which is how prices are usually published.
         */
        public static Rates perMillionTokens(double uncachedInput, double output, double cacheWrite, double cacheRead) {
            return new Rates(uncachedInput / TOKENS_PER_MILLION, output / TOKENS_PER_MILLION, cacheWrite / TOKENS_PER_MILLION, cacheRead / TOKENS_PER_MILLION);
        }
    }
}

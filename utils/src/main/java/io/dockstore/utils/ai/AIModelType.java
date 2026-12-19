package io.dockstore.utils.ai;

import io.dockstore.utils.ai.AIModel.Usage;

/**
 * Describes the configuration of a specific AI model, including its identifier, pricing, and context length.
 */
public interface AIModelType {
    String getModelId();
    int getMaxContextLength();

    /**
     * Calculates the cost in USD of a request with the specified usage.
     * The cost is not necessarily linear in the number of tokens.
     */
    double calculateCost(Usage usage);
}

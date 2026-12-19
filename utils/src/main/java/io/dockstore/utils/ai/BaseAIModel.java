package io.dockstore.utils.ai;

/**
 * Base implementation of {@link AIModel} that delegates metadata queries to an {@link AIModelType}.
 */
public abstract class BaseAIModel implements AIModel {
    private final AIModelType aiModelType;

    protected BaseAIModel(AIModelType modelType) {
        this.aiModelType = modelType;
    }

    @Override
    public String getModelName() {
        return aiModelType.getModelId();
    }

    @Override
    public double calculateCost(Usage usage) {
        return aiModelType.calculateCost(usage);
    }

    @Override
    public int getMaxContextLength() {
        return aiModelType.getMaxContextLength();
    }
}

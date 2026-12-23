package io.dockstore.categorizer.client.cli;

import io.dockstore.categorizer.Ontology;
import java.util.List;

public class OperationOntologyHandler extends ThreeStageOntologyHandler {

    OperationOntologyHandler() {
        super("operation");
    }

    @Override
    protected List<String> saySummarizeInstructions(EntryData entryData) {
        String entryType = entryData.entryType();
        return List.of(
            "Describe the %s's purpose, functionality, and the operations it performs.".formatted(entryType),
            "Include a description of every important step.",
            "Do not include information about inputs and outputs."
        );
    }

    @Override
    protected List<String> sayClassifyInstructions(EntryData entryData) {
        String entryType = entryData.entryType();
        return List.of(
            "List the operations that the %s performs.".formatted(entryType),
            "- Include an operation for every important step.".formatted(entryType),
            "- Also include any operation that captures what the %s accomplishes as a whole.".formatted(entryType),
            "- When multiple operations fit the same step, choose the most specific one.".formatted(entryType),
            "- Do not list operations that happen before or after the %s, in other tools or pipelines.".formatted(entryType)
        );
    }

    @Override
    protected List<String> sayVerifyInstructions(EntryData entryData, Ontology.Node node) {
        String entryType = entryData.entryType();
        String requirement = isGenericNode(node) ? "the sole purpose" : "the purpose or an important capability";
        return List.of("Does the %s itself perform the following operation, and is it %s of the %s?".formatted(entryType, requirement, entryType));
    }

    private boolean isGenericNode(Ontology.Node node) {
        String id = node.id();
        return (isNodeOrDescendantOf(node, "operation-data-handling") && !isDescendantOf(node, "operation-data-editing"))
            || "operation-read-mapping".equals(id)
            || "operation-read-pre-processing".equals(id);
    }

    private boolean isNodeOrDescendantOf(Ontology.Node node, String ancestorId) {
        return ancestorId.equals(node.id()) || isDescendantOf(node, ancestorId);
    }

    private boolean isDescendantOf(Ontology.Node node, String ancestorId) {
        return node.ontology().getAncestors(node.id()).stream().anyMatch(ancestor -> ancestorId.equals(ancestor.id()));
    }

    @Override
    protected List<String> saySummaryIntro(EntryData entryData) {
        return List.of(
            "The %s performs the following operations:".formatted(entryData.entryType())
        );
    }

    @Override
    protected String sayPluralPhrase(EntryData entryData) {
        return "%s's operations".formatted(entryData.entryType());
    }

}

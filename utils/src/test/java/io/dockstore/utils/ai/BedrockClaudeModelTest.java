package io.dockstore.utils.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.dockstore.utils.ai.AIModel.Prompt;
import io.dockstore.utils.ai.AIModel.Response;
import io.dockstore.utils.ai.AIModel.Usage;
import org.junit.jupiter.api.Test;

class BedrockClaudeModelTest {
    private static final Gson GSON = new Gson();
    private static final double DELTA = 1e-12;

    private static BedrockClaudeModel model(ClaudeModelType type) {
        return new BedrockClaudeModel(type, null);
    }

    private static JsonObject request(ClaudeModelType type, Prompt prompt) {
        return GSON.fromJson(model(type).createNativeClaudeRequest(prompt), JsonObject.class);
    }

    private static Response response(ClaudeModelType type, String json) {
        return model(type).toResponse(GSON.fromJson(json, ClaudeResponse.class));
    }

    @Test
    void olderModelRequestHasTemperatureAndNoThinking() {
        JsonObject request = request(ClaudeModelType.CLAUDE_4_5_HAIKU, Prompt.builder().text("hi").temperature(0.5).outputTokens(100).effort(Prompt.Effort.HIGH).build());
        assertEquals(0.5, request.get("temperature").getAsDouble());
        assertEquals(100, request.get("max_tokens").getAsInt());
        assertFalse(request.has("thinking"));
        assertFalse(request.has("output_config"));
    }

    @Test
    void haiku55RequestOmitsSamplingAndThinksAdaptively() {
        JsonObject request = request(ClaudeModelType.CLAUDE_5_5_HAIKU, Prompt.builder().text("hi").temperature(0.5).outputTokens(5).build());
        assertFalse(request.has("temperature"));
        assertFalse(request.has("top_k"));
        assertEquals("adaptive", request.getAsJsonObject("thinking").get("type").getAsString());
        assertEquals("medium", request.getAsJsonObject("output_config").get("effort").getAsString());
        assertTrue(request.get("max_tokens").getAsInt() > 5);
    }

    @Test
    void haiku55RequestUsesEffortFromPrompt() {
        JsonObject request = request(ClaudeModelType.CLAUDE_5_5_HAIKU, Prompt.builder().text("hi").effort(Prompt.Effort.XHIGH).build());
        assertEquals("xhigh", request.getAsJsonObject("output_config").get("effort").getAsString());
    }

    @Test
    void haiku55RequestCanDisableThinking() {
        JsonObject request = request(ClaudeModelType.CLAUDE_5_5_HAIKU, Prompt.builder().text("hi").outputTokens(5).thinking(false).build());
        assertEquals("disabled", request.getAsJsonObject("thinking").get("type").getAsString());
        assertEquals("medium", request.getAsJsonObject("output_config").get("effort").getAsString());
        assertEquals(5, request.get("max_tokens").getAsInt());
    }

    @Test
    void haiku55RejectsHighestEffortsWhenThinkingIsDisabled() {
        Prompt prompt = Prompt.builder().text("hi").thinking(false).effort(Prompt.Effort.XHIGH).build();
        BedrockClaudeModel model = model(ClaudeModelType.CLAUDE_5_5_HAIKU);
        assertThrows(IllegalArgumentException.class, () -> model.createNativeClaudeRequest(prompt));
    }

    @Test
    void olderModelIgnoresDisabledThinking() {
        JsonObject request = request(ClaudeModelType.CLAUDE_4_5_HAIKU, Prompt.builder().text("hi").thinking(false).build());
        assertFalse(request.has("thinking"));
    }

    @Test
    void responseTextSkipsThinkingBlocks() {
        Response response = response(ClaudeModelType.CLAUDE_5_5_HAIKU, """
            {"content": [{"type": "thinking", "thinking": "", "signature": "abc"}, {"type": "text", "text": "yes"}],
             "stop_reason": "end_turn",
             "usage": {"input_tokens": 1000, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0, "output_tokens": 200}}
            """);
        assertEquals("yes", response.text());
        assertFalse(response.isTruncated());
        assertEquals(1000, response.inputTokens());
        assertEquals(200, response.outputTokens());
        assertEquals((1000 * 0.10 + 200 * 0.50) / 1_000_000, response.cost(), DELTA);
    }

    @Test
    void responseTruncatedWhileThinkingHasEmptyText() {
        Response response = response(ClaudeModelType.CLAUDE_5_5_HAIKU, """
            {"content": [{"type": "thinking", "thinking": "", "signature": "abc"}],
             "stop_reason": "max_tokens",
             "usage": {"input_tokens": 10, "output_tokens": 20}}
            """);
        assertEquals("", response.text());
        assertTrue(response.isTruncated());
    }

    @Test
    void refusalThrows() {
        assertThrows(RefusalException.class, () -> response(ClaudeModelType.CLAUDE_5_5_HAIKU, """
            {"content": [], "stop_reason": "refusal", "usage": {"input_tokens": 10, "output_tokens": 0}}
            """));
    }

    @Test
    void flatPricingIsLinear() {
        ClaudeModelType type = ClaudeModelType.CLAUDE_4_5_HAIKU;
        assertEquals((100 * 1.00 + 200 * 1.25 + 300 * 0.10 + 400 * 5.00) / 1_000_000, type.calculateCost(new Usage(100, 200, 300, 400)), DELTA);
        assertEquals(2 * type.calculateCost(new Usage(150_000, 0, 0, 10)), type.calculateCost(new Usage(300_000, 0, 0, 20)), DELTA);
    }

    @Test
    void haiku55PricingDependsOnPromptLength() {
        ClaudeModelType type = ClaudeModelType.CLAUDE_5_5_HAIKU;
        // At the threshold, the regular rates apply.
        assertEquals((100_000 * 0.10 + 1000 * 0.50) / 1_000_000, type.calculateCost(new Usage(100_000, 0, 0, 1000)), DELTA);
        // One token over, the whole request is billed at the long prompt rates.
        assertEquals((100_001 * 0.50 + 1000 * 2.50) / 1_000_000, type.calculateCost(new Usage(100_001, 0, 0, 1000)), DELTA);
        // Cached tokens count toward the prompt length.
        assertEquals((1 * 0.50 + 50_000 * 0.625 + 50_000 * 0.05 + 1000 * 2.50) / 1_000_000, type.calculateCost(new Usage(1, 50_000, 50_000, 1000)), DELTA);
    }
}

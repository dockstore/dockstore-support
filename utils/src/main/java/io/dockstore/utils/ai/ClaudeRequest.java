package io.dockstore.utils.ai;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/**
 * A request in Claude's native format.
 * Fields that are null are omitted from the request, which is how we avoid sending parameters that a given model rejects.
 */
public record ClaudeRequest(@SerializedName(value = "anthropic_version") String anthropicVersion, @SerializedName(value = "max_tokens") int maxTokens, Double temperature, Thinking thinking, @SerializedName(value = "output_config") OutputConfig outputConfig, List<Content> system, List<Message> messages) {
    public record Message(String role, List<Content> content) {

    }
    public record Content(String type, String text, @SerializedName(value = "cache_control") CacheControl cacheControl) {
    }
    public record CacheControl(String type) {
    }
    public record Thinking(String type) {
    }
    public record OutputConfig(String effort) {
    }
}

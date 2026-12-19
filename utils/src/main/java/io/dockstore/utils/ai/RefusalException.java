package io.dockstore.utils.ai;

/**
 * Thrown when an AI model declines to respond to a prompt.
 */
public class RefusalException extends RuntimeException {
    public RefusalException(String message) {
        super(message);
    }
}

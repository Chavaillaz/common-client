package com.chavaillaz.client.common.exception;

import java.io.Serial;
import java.text.MessageFormat;

import tools.jackson.databind.JavaType;

/**
 * Exception in case the body received by the client cannot be deserialized.
 */
public class DeserializationException extends ClientException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String content;

    /**
     * Creates a new deserialization exception.
     *
     * @param content   The content to deserialize
     * @param type      The type of the content to deserialize
     * @param exception The exception thrown by Jackson
     */
    public DeserializationException(String content, Class<?> type, Throwable exception) {
        super(errorMessage(content, type.getSimpleName()), exception);
        this.content = content;
    }

    /**
     * Creates a new deserialization exception.
     *
     * @param content   The content to deserialize
     * @param type      The type of the content to deserialize
     * @param exception The exception thrown by Jackson
     */
    public DeserializationException(String content, JavaType type, Throwable exception) {
        super(errorMessage(content, type.getTypeName()), exception);
        this.content = content;
    }

    /**
     * Gets the whole content that could not be deserialized, of which the message only has the beginning.
     *
     * @return The content, as the service answered it
     */
    public String getContent() {
        return content;
    }

    private static String errorMessage(String content, String type) {
        return MessageFormat.format("Unable to deserialize type {0} from {1}", type, beginning(content));
    }

}

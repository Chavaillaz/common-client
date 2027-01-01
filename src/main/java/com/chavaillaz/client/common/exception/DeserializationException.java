package com.chavaillaz.client.common.exception;

import static org.apache.commons.lang3.StringUtils.SPACE;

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
    public DeserializationException(String content, JavaType type, Throwable exception) {
        super(errorMessage(content, type.toCanonical()), exception);
        this.content = content;
    }

    /**
     * Creates a new deserialization exception, naming the request whose response has the content.
     *
     * @param method    The request HTTP method
     * @param url       The request URL
     * @param exception The exception of the content itself
     */
    public DeserializationException(String method, String url, DeserializationException exception) {
        super(exception.getMessage() + " for " + method + SPACE + url, exception.getCause());
        this.content = exception.getContent();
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

package com.chavaillaz.client.common.exception;

import static org.apache.commons.lang3.StringUtils.abbreviate;

import java.io.Serial;

import org.jspecify.annotations.Nullable;

/**
 * General exception in case something fails in the client.
 */
public class ClientException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates a new generic client exception.
     */
    public ClientException() {
        super();
    }

    /**
     * Creates a new generic client exception.
     *
     * @param message The error message
     */
    public ClientException(String message) {
        super(message);
    }

    /**
     * Creates a new generic client exception.
     *
     * @param message The error message
     * @param cause   The root exception
     */
    public ClientException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Creates a new generic client exception.
     *
     * @param cause The root exception
     */
    public ClientException(Throwable cause) {
        super(cause);
    }

    /**
     * Gives what a message shows of a content the service answered, which can be of millions of characters.
     *
     * @param content The content received
     * @return The content, or the beginning of it when it has more than 1,000 characters
     */
    static @Nullable String beginning(@Nullable String content) {
        return abbreviate(content, 1_000);
    }

}

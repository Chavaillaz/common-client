package com.chavaillaz.client.common.exception;

import java.io.Serial;

/**
 * Exception in case the body to be sent by the client cannot be serialized.
 */
public class SerializationException extends ClientException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates a new serialization exception, whose message names the class of the object but not what the object holds,
     * which can be a password.
     *
     * @param object    The content to serialize
     * @param exception The exception thrown by Jackson
     */
    public SerializationException(Object object, Throwable exception) {
        super("Unable to serialize type " + object.getClass().getTypeName(), exception);
    }

}

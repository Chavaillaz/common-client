package com.chavaillaz.client.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("SerializationException")
class SerializationExceptionTest {

    @Test
    @DisplayName("Names the class of the object it could not serialize, but not what the object holds")
    void testExceptionMessage() {
        Exception root = new Exception("Root");
        Exception exception = new SerializationException("Content", root);

        assertThat(exception)
                .hasMessage("Unable to serialize type java.lang.String")
                .cause().isSameAs(root);
    }

}

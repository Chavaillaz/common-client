package com.chavaillaz.client.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.type.TypeFactory;

@DisplayName("DeserializationException")
class DeserializationExceptionTest {

    @Test
    @DisplayName("Names the content and the class it could not be deserialized as")
    void testExceptionMessageWithClass() {
        Exception root = new Exception("Root");
        Exception exception = new DeserializationException("Content", String.class, root);

        assertThat(exception)
                .hasMessageContainingAll("Content", "String")
                .cause().isSameAs(root);
    }

    @Test
    @DisplayName("Names the content and the Java type it could not be deserialized as")
    void testExceptionMessageWithJavaType() {
        JavaType type = TypeFactory.createDefaultInstance()
                .constructSimpleType(String.class, new JavaType[]{});
        Exception root = new Exception("Root");
        Exception exception = new DeserializationException("Content", type, root);

        assertThat(exception)
                .hasMessageContainingAll("Content", "String")
                .cause().isSameAs(root);
    }

}

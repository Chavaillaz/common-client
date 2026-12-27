package com.chavaillaz.client.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ResponseException")
class ResponseExceptionTest {

    @Test
    @DisplayName("Keeps the status and the body of the response, which its message names")
    void testExceptionMessage() {
        ResponseException exception = new ResponseException(404, "Not Found");
        assertThat(exception.getStatusCode()).isEqualTo(404);
        assertThat(exception.getBody()).isEqualTo("Not Found");
        assertThat(exception)
                .hasMessageContainingAll("404", "Not Found")
                .hasNoCause();
    }

    @Test
    @DisplayName("Keeps a long body whole, of which its message only has the beginning")
    void testExceptionMessageOfLongBody() {
        String body = "Not Found ".repeat(1_000);
        ResponseException exception = new ResponseException("GET", "http://localhost/user", 404, body);
        assertThat(exception.getBody()).isEqualTo(body);
        assertThat(exception)
                .hasMessage("Service responded with 404: " + "Not Found ".repeat(99) + "Not Fou... for GET http://localhost/user");
    }

}

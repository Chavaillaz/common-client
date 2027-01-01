package com.chavaillaz.client.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.entry;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("TokenAuthentication")
class TokenAuthenticationTest {

    @Test
    @DisplayName("Fills a bearer authorization header, and no cookie")
    void testTokenAuthentication() {
        TokenAuthentication authentication = new TokenAuthentication("Token");
        assertThat(authentication.getToken()).isEqualTo("Token");

        Map<String, String> headers = new HashMap<>();
        authentication.fillHeaders(headers::put);
        assertThat(headers).containsOnly(entry("Authorization", "Bearer Token"));

        Map<String, String> cookies = new HashMap<>();
        authentication.fillCookies(cookies::put);
        assertThat(cookies).isEmpty();
    }

    @Test
    @DisplayName("Is not an anonymous authentication")
    void testNotAnonymous() {
        assertThat(new TokenAuthentication("Token")).isNotInstanceOf(AnonymousAuthentication.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Token\n", "Token\r\n", "To\rken"})
    @DisplayName("Refuses a token with a line break, without showing it")
    void testTokenWithLineBreak(String token) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TokenAuthentication(token))
                .withMessage("Token with a line break, such as the one at the end of the file it was read from");
    }

}

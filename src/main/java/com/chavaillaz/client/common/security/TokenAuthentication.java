package com.chavaillaz.client.common.security;

import static org.apache.commons.lang3.StringUtils.containsAny;

import java.util.function.BiConsumer;

/**
 * Token authentication, adding {@code Authorization} header with it.
 */
public class TokenAuthentication extends AnonymousAuthentication {

    private final String token;

    /**
     * Creates a bearer authentication with the given token.
     *
     * @param token The token to authenticate with
     * @throws IllegalArgumentException If the token has a line break, which no header can have
     */
    public TokenAuthentication(String token) {
        if (containsAny(token, '\r', '\n')) {
            // Without repeating the token
            throw new IllegalArgumentException("Token with a line break, such as the one at the end of the file it was read from");
        }
        this.token = token;
    }

    /**
     * Gets the token, which each request to the service has, after {@code Bearer}.
     *
     * @return The token to authenticate with
     */
    public String getToken() {
        return token;
    }

    @Override
    public void fillHeaders(BiConsumer<String, String> addHeader) {
        addHeader.accept("Authorization", "Bearer " + getToken());
    }

}

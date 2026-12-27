package com.chavaillaz.client.common.security;

import static com.chavaillaz.client.common.utility.Utils.encodeBase64;

import java.util.function.BiConsumer;

/**
 * Basic authentication with username and password, adding {@code Authorization} header with them, encoded in UTF-8.
 */
public class PasswordAuthentication extends AnonymousAuthentication {

    private final String username;
    private final String password;

    /**
     * Creates a basic authentication with the given credentials.
     *
     * @param username The name of the user
     * @param password The password of the user
     */
    public PasswordAuthentication(String username, String password) {
        this.username = username;
        this.password = password;
    }

    /**
     * Gets the name of the user, which each request to the service has.
     *
     * @return The name of the user
     */
    public String getUsername() {
        return username;
    }

    /**
     * Gets the password of the user, which each request to the service has, encoded but not encrypted.
     *
     * @return The password of the user
     */
    public String getPassword() {
        return password;
    }

    @Override
    public void fillHeaders(BiConsumer<String, String> addHeader) {
        addHeader.accept("Authorization", "Basic " + encodeBase64(getUsername() + ":" + getPassword()));
    }

}

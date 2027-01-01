package com.chavaillaz.client.common;

import org.jspecify.annotations.Nullable;

/**
 * Base client having methods to set up proxy and authentication. They are to be called before getting an API: one
 * already obtained keeps the proxy and the authentication it was created with.
 *
 * @param <I> The interface type (to be returned by methods in order to chain calls)
 */
public interface Client<I> {

    /**
     * Sets the proxy to use for all requests to the API.
     *
     * @param host The proxy host
     * @param port The proxy port
     * @return The current client instance
     */
    I withProxy(String host, Integer port);

    /**
     * Sets the proxy to use for all requests to the API.
     *
     * @param url The proxy URL, such as {@code http://proxy.mycompany.com:3128}, or a {@code null} or blank one for the
     *            proxy of the JVM, if any ({@code https.proxyHost} and the like), which Vert.x does not consider
     * @return The current client instance
     * @throws IllegalArgumentException If the URL is not one of a proxy, or has a user name, which is not supported
     */
    I withProxy(@Nullable String url);

    /**
     * Uses the anonymous access if available for all requests to the API.
     *
     * @return The current client instance
     */
    I withAnonymousAuthentication();

    /**
     * Sets the credentials to use for all requests to the API.
     *
     * @param token The access token
     * @return The current client instance
     * @throws IllegalArgumentException If the token has a line break, which no header can have
     */
    I withTokenAuthentication(String token);

    /**
     * Sets the credentials to use for all requests to the API.
     *
     * @param username The username
     * @param password The password
     * @return The current client instance
     */
    I withUserAuthentication(String username, String password);

}

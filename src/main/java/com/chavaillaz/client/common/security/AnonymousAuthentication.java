package com.chavaillaz.client.common.security;

/**
 * Anonymous authentication which is not adding anything to headers and/or cookies.
 */
public class AnonymousAuthentication extends Authentication {

    /**
     * Creates an authentication adding nothing to the requests.
     */
    public AnonymousAuthentication() {
        // Nothing to set up, an anonymous request carrying no credentials
    }

}

package com.chavaillaz.client.common.model;

import com.chavaillaz.client.common.Client;

/**
 * The client an application gets the API of users from, once it has set the proxy and the authentication to use.
 */
public interface UserClient extends Client<UserClient> {

    /**
     * Gets the API of users.
     *
     * @return The API of users
     */
    UserApi getUserApi();

}

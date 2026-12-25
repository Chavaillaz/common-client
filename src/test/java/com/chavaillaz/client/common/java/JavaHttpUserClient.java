package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;

import java.net.http.HttpClient;

import com.chavaillaz.client.common.AbstractClient;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.model.UserClient;
import com.chavaillaz.client.common.utility.LazyCachedObject;

/**
 * Implementation of {@link UserClient} for Java HTTP.
 */
public class JavaHttpUserClient extends AbstractClient<HttpClient, UserClient> implements UserClient {

    private final LazyCachedObject<UserApi> userApi = new LazyCachedObject<>();

    public JavaHttpUserClient(String baseUrl) {
        super(baseUrl);
    }

    @Override
    protected HttpClient newHttpClient() {
        return defaultHttpClientBuilder(proxy).build();
    }

    @Override
    public UserApi getUserApi() {
        return userApi.get(() -> new JavaHttpUserApi(newHttpClient(), baseUrl, authentication));
    }

}

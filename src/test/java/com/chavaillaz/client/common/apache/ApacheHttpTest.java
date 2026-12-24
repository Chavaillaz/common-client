package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;

import java.time.Duration;

import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.Authentication;
import com.chavaillaz.client.common.utility.ProxyConfiguration;

@DisplayName("AbstractApacheHttpClient")
class ApacheHttpTest extends AbstractUserApiTest {

    @Override
    protected UserApi newUserApi(String baseUrl, Authentication authentication, @Nullable ProxyConfiguration proxy) {
        return new ApacheHttpUserApi(defaultHttpClientBuilder(proxy).build(), baseUrl, authentication);
    }

    @Override
    protected UserApi newUserApi(String baseUrl, Duration limit) {
        CloseableHttpAsyncClient client = defaultHttpClientBuilder(null)
                .setIOReactorConfig(IOReactorConfig.custom().setSoTimeout(Timeout.of(limit)).build())
                .build();
        return new ApacheHttpUserApi(client, baseUrl, new AnonymousAuthentication());
    }

    @Override
    protected Class<? extends Exception> unreachableException() {
        return RequestException.class;
    }

}

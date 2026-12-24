package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.User;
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

    @Test
    @DisplayName("Sends a request whose URL java.net.URI refuses, and names it when the service answers with an error")
    void testUrlOutsideJava(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(urlPathEqualTo(URL_USER)).willReturn(notFound()));

        try (ApacheHttpUserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(), wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            SimpleRequestBuilder request = api.requestBuilder(SimpleRequestBuilder.get(), URL_USER).setPath(URL_USER + "?name=chuck|norris");

            assertThat(api.sendAsync(request, User.class))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(ResponseException.class)
                    .withMessageEndingWith("GET " + wiremock.getHttpBaseUrl() + "/user?name=chuck|norris");
        }
    }

}

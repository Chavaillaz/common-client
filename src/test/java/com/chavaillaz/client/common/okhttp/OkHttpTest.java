package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.defaultHttpClientBuilder;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.sun.net.httpserver.HttpServer;
import okhttp3.OkHttpClient;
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

@DisplayName("AbstractOkHttpClient")
class OkHttpTest extends AbstractUserApiTest {

    @Override
    protected UserApi newUserApi(String baseUrl, Authentication authentication, @Nullable ProxyConfiguration proxy) {
        return new OkHttpUserApi(defaultHttpClientBuilder(proxy).build(), baseUrl, authentication);
    }

    @Override
    protected UserApi newUserApi(String baseUrl, Duration limit) {
        OkHttpClient client = defaultHttpClientBuilder(null).readTimeout(limit).build();
        return new OkHttpUserApi(client, baseUrl, new AnonymousAuthentication());
    }

    @Test
    @DisplayName("Ends the threads and the connections of its client once closed")
    void testClose(WireMockRuntimeInfo wiremock) throws Exception {
        OkHttpClient client = defaultHttpClientBuilder(null).build();
        UserApi api = new OkHttpUserApi(client, wiremock.getHttpBaseUrl(), new AnonymousAuthentication());
        api.getUser().join();

        api.close();

        assertThat(client.dispatcher().executorService().awaitTermination(30, SECONDS)).isTrue();
        assertThat(client.connectionPool().connectionCount()).isZero();
        assertThat(api.getUser())
                .failsWithin(Duration.ofSeconds(30))
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(RequestException.class);
    }

    @Test
    @DisplayName("Sends a request whose URL java.net.URI refuses, and names it when the service answers with an error")
    void testUrlOutsideJava(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(notFound()));
        String url = wiremock.getHttpBaseUrl() + URL_USER + "#First\u00a0name";

        try (OkHttpUserApi api = new OkHttpUserApi(defaultHttpClientBuilder(null).build(), wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            assertThat(api.sendAsync(api.requestBuilder(URL_USER).url(url), User.class))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(ResponseException.class)
                    .withMessageEndingWith("GET " + url);
        }
    }

    @Test
    @DisplayName("Leaves the executor free until the whole answer is there")
    void testExecutorDuringAnswer() throws Exception {
        CountDownLatch begun = new CountDownLatch(1);
        HttpServer service = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        service.createContext("/user", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            begun.countDown();
        });
        service.createContext("/groups", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("{}".getBytes());
            exchange.close();
        });
        service.start();
        ExecutorService executor = Executors.newSingleThreadExecutor();

        String baseUrl = "http://localhost:" + service.getAddress().getPort();
        try (UserApi api = new OkHttpUserApi(defaultHttpClientBuilder(null).build(), baseUrl, new AnonymousAuthentication()) {

            @Override
            protected Executor executor() {
                return executor;
            }

        }) {
            CompletableFuture<User> unfinished = api.getUser();
            begun.await();

            assertThat(api.getGroupUser("Group", 0)).succeedsWithin(Duration.ofSeconds(20));
            assertThat(unfinished).isNotDone();
        } finally {
            service.stop(0);
            executor.shutdown();
        }
    }

}

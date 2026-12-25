package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.apache.hc.core5.http2.H2Error.INTERNAL_ERROR;
import static org.apache.hc.core5.http2.HttpVersionPolicy.FORCE_HTTP_2;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

    @Test
    @DisplayName("Answers a request over HTTP/2 when another one fails meanwhile")
    void testFailureOverHttp2() throws Exception {
        BlockingQueue<HttpServerRequest> requests = new LinkedBlockingQueue<>();
        PoolingAsyncClientConnectionManager connections = newHttp2Connections();
        Vertx vertx = Vertx.vertx();
        try (UserApi api = newUserApi(listen(vertx, requests), connections)) {
            // The client could only share a connection it has used before
            api.updatePreferences(Map.of());
            requests.take().response().end();
            awaitAvailable(connections, 1);

            CompletableFuture<Void> answered = api.updatePreferences(Map.of());
            HttpServerResponse response = requests.take().response();
            CompletableFuture<Void> failed = api.updatePreferences(Map.of());
            requests.take().response().reset(INTERNAL_ERROR.getCode());
            assertThat(failed).failsWithin(Duration.ofSeconds(20));
            response.end();

            assertThat(answered).succeedsWithin(Duration.ofSeconds(20));
        } finally {
            vertx.close();
        }
    }

    private static PoolingAsyncClientConnectionManager newHttp2Connections() {
        return PoolingAsyncClientConnectionManagerBuilder.create()
                .setDefaultTlsConfig(TlsConfig.custom().setVersionPolicy(FORCE_HTTP_2).build())
                .build();
    }

    private static int listen(Vertx vertx, Queue<HttpServerRequest> requests) {
        return vertx.createHttpServer()
                .requestHandler(requests::add)
                .listen(0).toCompletionStage().toCompletableFuture().join().actualPort();
    }

    private static UserApi newUserApi(int port, PoolingAsyncClientConnectionManager connections) {
        CloseableHttpAsyncClient client = defaultHttpClientBuilder(null).setConnectionManager(connections).build();
        return new ApacheHttpUserApi(client, "http://localhost:" + port, new AnonymousAuthentication());
    }

    private static void awaitAvailable(PoolingAsyncClientConnectionManager connections, int count) {
        while (connections.getTotalStats().getAvailable() < count) {
            Thread.onSpinWait();
        }
    }

}

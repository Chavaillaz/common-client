package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.chavaillaz.client.common.vertx.VertxUtils.defaultWebClientOptions;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static io.vertx.core.http.HttpMethod.GET;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.ext.web.client.HttpRequest;
import io.vertx.ext.web.client.WebClient;
import io.vertx.ext.web.client.WebClientOptions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.Authentication;
import com.chavaillaz.client.common.utility.ProxyConfiguration;

@DisplayName("AbstractVertxHttpClient")
class VertxHttpTest extends AbstractUserApiTest {

    private static final Vertx VERTX = Vertx.vertx();

    @AfterAll
    static void closeVertx() {
        VERTX.close().toCompletionStage().toCompletableFuture().join();
    }

    @Override
    protected UserApi newUserApi(String baseUrl, Authentication authentication, @Nullable ProxyConfiguration proxy) {
        return new VertxHttpUserApi(WebClient.create(VERTX, defaultWebClientOptions(proxy)), baseUrl, authentication);
    }

    @Override
    protected UserApi newUserApi(String baseUrl, Duration limit) {
        WebClientOptions options = defaultWebClientOptions(null);
        options.setIdleTimeout((int) limit.toMillis()).setIdleTimeoutUnit(MILLISECONDS);
        return new VertxHttpUserApi(WebClient.create(VERTX, options), baseUrl, new AnonymousAuthentication());
    }

    @Override
    protected boolean canAbort() {
        return false;
    }

    @Test
    @DisplayName("Fails a request made once closed, rather than throwing")
    void testRequestOnceClosed() throws IOException {
        UserApi api = newUserApi("http://localhost", new AnonymousAuthentication(), null);
        api.close();

        assertThat(api.getUser())
                .failsWithin(Duration.ofSeconds(30))
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(RequestException.class);
    }

    @Test
    @DisplayName("Names the parameters added with Vert.x when the service answers with an error")
    void testErrorResponseWithParameters(WireMockRuntimeInfo wiremock) {
        stubFor(get("/user?name=chuck%20norris%20%26%20co").willReturn(serverError()));

        try (VertxHttpUserApi api = new VertxHttpUserApi(WebClient.create(VERTX, defaultWebClientOptions(null)), wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, URL_USER).addQueryParam("name", "chuck norris & co");

            assertThat(api.handleAsync(request, HttpRequest::send, User.class))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withMessageContaining("500")
                    .withMessageEndingWith("GET " + wiremock.getHttpBaseUrl() + "/user?name=chuck%20norris%20%26%20co");
        }
    }

}

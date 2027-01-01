package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.chavaillaz.client.common.vertx.VertxUtils.defaultWebClientOptions;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.temporaryRedirect;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.vertx.core.http.HttpMethod.GET;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.ExecutionException;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.ProxyOptions;
import io.vertx.ext.web.client.HttpRequest;
import io.vertx.ext.web.client.HttpResponse;
import io.vertx.ext.web.client.WebClient;
import io.vertx.ext.web.client.WebClientOptions;
import io.vertx.ext.web.client.WebClientSession;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.Authentication;
import com.chavaillaz.client.common.security.TokenAuthentication;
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
    protected UserApi newUserApiWithoutRedirects(String baseUrl) {
        WebClientOptions options = defaultWebClientOptions(null).setFollowRedirects(false);
        return new VertxHttpUserApi(WebClient.create(VERTX, options), baseUrl, new AnonymousAuthentication());
    }

    @Override
    protected UserApi newUserApiWithSession(String baseUrl) {
        WebClient client = WebClientSession.create(WebClient.create(VERTX, defaultWebClientOptions(null)));
        return new VertxHttpUserApi(client, baseUrl, new AnonymousAuthentication());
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
    @DisplayName("Fails the requests under way once closed, even the ones Vert.x forgets")
    void testCloseWithForgottenRequest() {
        VertxHttpUserApi api = newUserApi("http://localhost", new AnonymousAuthentication());
        Promise<HttpResponse<Buffer>> forgotten = Promise.promise();
        var response = api.handleAsyncBase(api.requestBuilder(GET, URL_USER), request -> forgotten.future());

        api.close();

        assertThat(response)
                .failsWithin(Duration.ofSeconds(5))
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(RequestException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/json; charset=unknown", "application/json; charset=*", "application/json; charset="})
    @DisplayName("Reads an answer in UTF-8 when no charset has the name it declares")
    void testUnknownCharsetOfResponse(String contentType, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse()
                .withHeader("Content-Type", contentType)
                .withBody("{\"username\": \"Zoë\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoë");
        }
    }

    @Test
    @DisplayName("Leaves the credentials out of the redirects of a request sent again before its response is there")
    void testRedirectOfRequestSentAgain(WireMockRuntimeInfo wiremock) {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + "/users/1")));
        otherService.stubFor(get("/users/1").willReturn(okJson("{\"username\": \"Redirected\"}")));

        try (VertxHttpUserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, URL_USER);
            var user = api.handleAsync(request, HttpRequest::send, User.class);
            var sameUser = api.handleAsync(request, HttpRequest::send, User.class);

            assertThat(user.join()).isEqualTo(sameUser.join());
            assertThat(request.followRedirects()).isTrue();
        }

        otherService.verify(2, getRequestedFor(urlEqualTo("/users/1"))
                .withoutHeader("Authorization")
                .withoutHeader("X-Api-Key")
                .withoutHeader("Cookie"));
    }

    @Test
    @DisplayName("Keeps the credentials when redirected to another address of the service")
    void testRedirectToTrustedUrl(WireMockRuntimeInfo wiremock) {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + "/users/1")));
        otherService.stubFor(get("/users/1").willReturn(okJson("{}")));

        WebClient client = WebClient.create(VERTX, defaultWebClientOptions(null));
        try (VertxHttpUserApi api = new VertxHttpUserApi(client, wiremock.getHttpBaseUrl(), new TokenAuthentication("token")) {

            @Override
            protected boolean isTrusted(URI url) {
                return true;
            }

        }) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        otherService.verify(getRequestedFor(urlEqualTo("/users/1")).withHeader("Authorization", equalTo("Bearer token")));
    }

    @Test
    @DisplayName("Follows the redirects of a request through the proxy given to it")
    void testRedirectThroughProxyOfRequest(WireMockRuntimeInfo wiremock) {
        stubFor(get(URL_USER).willReturn(temporaryRedirect("/users/1")));
        stubFor(get("/users/1").willReturn(okJson("{\"username\": \"Redirected\"}")));

        // The host has no address: only the proxy, which WireMock stands for, answers
        try (VertxHttpUserApi api = newUserApi("http://service.invalid", CREDENTIALS)) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, URL_USER)
                    .proxy(new ProxyOptions().setHost("localhost").setPort(wiremock.getHttpPort()));

            assertThat(api.handleAsync(request, HttpRequest::send, User.class).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Redirected");
        }
    }

    @Test
    @DisplayName("Gives the response of a URL that java.net.URI refuses")
    void testUrlOutsideJava(WireMockRuntimeInfo wiremock) {
        stubFor(get(urlPathEqualTo(URL_USER)).willReturn(okJson("{\"username\": \"Found\"}")));

        try (VertxHttpUserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, URL_USER).uri(URL_USER + "?name=chuck|norris");

            assertThat(api.handleAsync(request, HttpRequest::send, User.class).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Found");
        }
    }

    @Test
    @DisplayName("Asks for the root of the service with the parameters added with Vert.x alone")
    void testUrlOfParameters(WireMockRuntimeInfo wiremock) {
        stubFor(get("/?name=Zoe").willReturn(okJson("{\"username\": \"Zoe\"}")));

        try (VertxHttpUserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, "").addQueryParam("name", "Zoe");

            assertThat(api.handleAsync(request, HttpRequest::send, User.class).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoe");
        }
    }

    @Test
    @DisplayName("Names the parameters added with Vert.x when the service answers with an error")
    void testErrorResponseWithParameters(WireMockRuntimeInfo wiremock) {
        stubFor(get("/user?name=chuck%20norris%20%26%20co").willReturn(serverError()));

        try (VertxHttpUserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            HttpRequest<Buffer> request = api.requestBuilder(GET, URL_USER).addQueryParam("name", "chuck norris & co");

            assertThat(api.handleAsync(request, HttpRequest::send, User.class))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withMessageContaining("500")
                    .withMessageEndingWith("GET " + wiremock.getHttpBaseUrl() + "/user?name=chuck%20norris%20%26%20co");
        }
    }

    private static VertxHttpUserApi newUserApi(String baseUrl, Authentication authentication) {
        return new VertxHttpUserApi(WebClient.create(VERTX, defaultWebClientOptions(null)), baseUrl, authentication);
    }

}

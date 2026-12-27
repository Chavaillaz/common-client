package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.defaultHttpClientBuilder;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.status;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.temporaryRedirect;
import static com.github.tomakehurst.wiremock.client.WireMock.unauthorized;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static java.util.concurrent.TimeUnit.SECONDS;
import static okhttp3.Authenticator.JAVA_NET_AUTHENTICATOR;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.sun.net.httpserver.HttpServer;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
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

    @Override
    protected UserApi newUserApiWithoutRedirects(String baseUrl) {
        return new OkHttpUserApi(defaultHttpClientBuilder(null).followRedirects(false).build(), baseUrl, new AnonymousAuthentication());
    }

    @Override
    protected UserApi newUserApiWithSession(String baseUrl) {
        List<Cookie> session = new CopyOnWriteArrayList<>();
        OkHttpClient client = defaultHttpClientBuilder(null)
                .cookieJar(new CookieJar() {

                    @Override
                    public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                        session.addAll(cookies);
                    }

                    @Override
                    public List<Cookie> loadForRequest(HttpUrl url) {
                        return session.stream().filter(cookie -> cookie.matches(url)).toList();
                    }

                })
                .build();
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
    @DisplayName("Keeps the credentials at the host an interceptor of the application chooses")
    void testRedirectOfChosenHost(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect("/users/1")));
        stubFor(get("/users/1").willReturn(okJson("{}")));
        OkHttpClient client = defaultHttpClientBuilder(null)
                .addInterceptor(chain -> chain.proceed(chain.request().newBuilder()
                        .url(chain.request().url().newBuilder().host("localhost").port(wiremock.getHttpPort()).build())
                        .build()))
                .build();

        try (UserApi api = new OkHttpUserApi(client, "http://users.invalid", CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo("/users/1")).withHeader("X-Api-Key", equalTo("key")));
    }

    @Test
    @DisplayName("Sends the cookies the application has for another service there")
    void testRedirectWithCookieOfAnotherService(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(okJson("{}")));
        OkHttpClient client = defaultHttpClientBuilder(null)
                .cookieJar(new CookieJar() {

                    @Override
                    public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                        // The services give none
                    }

                    @Override
                    public List<Cookie> loadForRequest(HttpUrl url) {
                        return url.port() == otherService.getPort()
                                ? List.of(new Cookie.Builder().domain("localhost").name("theme").value("dark").build())
                                : List.of();
                    }

                })
                .build();

        try (UserApi api = new OkHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("session=abc")));
        otherService.verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("theme=dark")));
    }

    @Test
    @DisplayName("Loses the credentials the application renewed as well")
    void testRedirectWithRenewedCredentials(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(unauthorized()));
        stubFor(get(URL_USER).withHeader("X-Api-Key", equalTo("renewed"))
                .willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(okJson("{}")));
        OkHttpClient client = defaultHttpClientBuilder(null)
                .authenticator((route, response) -> response.request().newBuilder().header("X-Api-Key", "renewed").build())
                .build();

        try (UserApi api = new OkHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        otherService.verify(getRequestedFor(urlEqualTo(URL_USER)).withoutHeader("X-Api-Key"));
    }

    @Test
    @DisplayName("Gives the proxy the password the virtual machine has for it")
    void testProxyWithPassword(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).withHeader("Proxy-Authorization", absent())
                .willReturn(status(407).withHeader("Proxy-Authenticate", "Basic realm=\"Proxy\"")));
        OkHttpClient client = defaultHttpClientBuilder(ProxyConfiguration.from("localhost", wiremock.getHttpPort()))
                .proxyAuthenticator(JAVA_NET_AUTHENTICATOR)
                .build();
        Authenticator.setDefault(new Authenticator() {

            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication("user", "password".toCharArray());
            }

        });

        try (UserApi api = new OkHttpUserApi(client, "http://users.invalid", new AnonymousAuthentication())) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        } finally {
            Authenticator.setDefault(null);
        }
    }

    @Test
    @DisplayName("Sends each request as the network interceptors of the application leave it")
    void testInterceptedRequest(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect("/users/1")));
        stubFor(get("/users/1").willReturn(okJson("{}")));
        OkHttpClient client = defaultHttpClientBuilder(null)
                .addNetworkInterceptor(chain -> chain.proceed(chain.request().newBuilder().removeHeader("X-Api-Key").build()))
                .build();

        try (UserApi api = new OkHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        for (String url : List.of(URL_USER, "/users/1")) {
            verify(getRequestedFor(urlEqualTo(url))
                    .withHeader("Authorization", equalTo("Bearer token"))
                    .withoutHeader("X-Api-Key"));
        }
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

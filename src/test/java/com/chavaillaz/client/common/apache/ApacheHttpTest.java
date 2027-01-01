package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.apache.ApacheHttpUtils.multipartWithFiles;
import static com.chavaillaz.client.common.model.UserApi.URL_AVATAR;
import static com.chavaillaz.client.common.model.UserApi.URL_PREFERENCES;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.seeOther;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.temporaryRedirect;
import static com.github.tomakehurst.wiremock.client.WireMock.unauthorized;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.util.concurrent.CompletableFuture.supplyAsync;
import static org.apache.commons.lang3.StringUtils.substringBefore;
import static org.apache.hc.client5.http.RouteInfo.LayerType.PLAIN;
import static org.apache.hc.client5.http.RouteInfo.TunnelType.TUNNELLED;
import static org.apache.hc.client5.http.async.methods.SimpleRequestBuilder.put;
import static org.apache.hc.core5.http2.H2Error.INTERNAL_ERROR;
import static org.apache.hc.core5.http2.HttpVersionPolicy.FORCE_HTTP_2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Scanner;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.async.AsyncExecChain;
import org.apache.hc.client5.http.async.methods.SimpleHttpRequest;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.cookie.BasicCookieStore;
import org.apache.hc.client5.http.cookie.CookieStore;
import org.apache.hc.client5.http.impl.LaxRedirectStrategy;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.async.HttpAsyncClients;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.client5.http.nio.AsyncConnectionEndpoint;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.net.URIAuthority;
import org.apache.hc.core5.reactor.ConnectionInitiator;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;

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
    protected UserApi newUserApiWithoutRedirects(String baseUrl) {
        return new ApacheHttpUserApi(defaultHttpClientBuilder(null).disableRedirectHandling().build(), baseUrl, new AnonymousAuthentication());
    }

    @Override
    protected UserApi newUserApiWithSession(String baseUrl) {
        CookieStore session = new BasicCookieStore();
        return new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(), baseUrl, new AnonymousAuthentication()) {

            @Override
            protected HttpContext createContext() {
                HttpClientContext context = (HttpClientContext) super.createContext();
                context.setCookieStore(session);
                return context;
            }

        };
    }

    @ParameterizedTest
    @CsvSource({
            "http://my_service, http://my_service/user",
            "http://[::1]:8080, http://[::1]:8080/user",
            "http://users.invalid, http://trusted.invalid/user"
    })
    @DisplayName("Sends the cookies of the authentication to every host trusted, whatever its name")
    void testCookiesOfTrustedHost(String baseUrl, String url, WireMockRuntimeInfo wiremock) throws IOException {
        // The hosts have no address: only the proxy, which WireMock stands for, answers
        ProxyConfiguration proxy = ProxyConfiguration.from("localhost", wiremock.getHttpPort());

        try (UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(proxy).build(), baseUrl, CREDENTIALS) {

            @Override
            protected boolean isTrusted(URI url) {
                return super.isTrusted(url) || "trusted.invalid".equals(url.getHost());
            }

        }) {
            assertThat(api.getUserAt(url)).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("session=abc")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://my_service", "http://[::1]:8080", "http://users.invalid"})
    @DisplayName("Sends the cookies of the authentication added to a store of the application, whatever the name of the host")
    void testCookiesInStoreOfApplication(String baseUrl, WireMockRuntimeInfo wiremock) throws IOException {
        ProxyConfiguration proxy = ProxyConfiguration.from("localhost", wiremock.getHttpPort());
        CookieStore session = new BasicCookieStore();

        try (UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(proxy).build(), baseUrl, CREDENTIALS) {

            @Override
            protected HttpContext createContext() {
                HttpClientContext context = (HttpClientContext) super.createContext();
                getAuthentication().fillCookies((name, value) -> addCookie(session, name, value));
                context.setCookieStore(session);
                return context;
            }

        }) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("session=abc")));
    }

    @Test
    @DisplayName("Loses the credentials with a client of the application allowing every redirect as well")
    void testRedirectAllowedByApplication(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(okJson("{}")));
        CloseableHttpAsyncClient client = HttpAsyncClients.custom()
                .setRedirectStrategy(LaxRedirectStrategy.INSTANCE)
                .build();

        try (UserApi api = new ApacheHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        otherService.verify(getRequestedFor(urlEqualTo(URL_USER))
                .withoutHeader("Authorization")
                .withoutHeader("X-Api-Key")
                .withoutHeader("Cookie"));
    }

    @Test
    @DisplayName("Gives another service the password the application has for it, and not the credentials")
    void testRedirectToServiceWithPassword(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(unauthorized().withHeader("WWW-Authenticate", "Basic realm=\"Other\"")));
        otherService.stubFor(get(URL_USER).withBasicAuth("user", "password").willReturn(okJson("{}")));
        BasicCredentialsProvider passwords = new BasicCredentialsProvider();
        passwords.setCredentials(new AuthScope("localhost", otherService.getPort()),
                new UsernamePasswordCredentials("user", "password".toCharArray()));

        try (UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).setDefaultCredentialsProvider(passwords).build(),
                wiremock.getHttpBaseUrl(), newAuthentication(Map.of("X-Api-Key", "key"), Map.of("session", "abc")))) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        otherService.verify(2, getRequestedFor(urlEqualTo(URL_USER))
                .withoutHeader("X-Api-Key")
                .withoutHeader("Cookie"));
    }

    @Test
    @DisplayName("Loses the credentials when redirected to another service through a proxy, which gets none either")
    void testRedirectThroughTunnel() throws IOException {
        try (ServerSocket proxy = new ServerSocket(0);
             UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null)
                     // A tunnel without TLS, for the requests in it to be read here
                     .setRoutePlanner((service, context) -> new HttpRoute(service, null,
                             new HttpHost("localhost", proxy.getLocalPort()), false, TUNNELLED, PLAIN))
                     .build(), "http://service.invalid:80", CREDENTIALS)) {
            CompletableFuture<User> user = api.getUser();

            List<String> requests = new ArrayList<>();
            answerThroughTunnel(proxy, requests, "302 Found\r\nLocation: /users/1\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
            answerThroughTunnel(proxy, requests, "302 Found\r\nLocation: http://other.invalid:80/users/2\r\nContent-Length: 0\r\n\r\n");
            answerThroughTunnel(proxy, requests, "200 OK\r\nContent-Length: 2\r\n\r\n{}");

            assertThat(user).succeedsWithin(Duration.ofSeconds(30));
            assertThat(requests)
                    .extracting(request -> substringBefore(request, " HTTP") + " with "
                            + Stream.of("Authorization", "X-Api-Key", "Cookie").filter(request::contains).toList())
                    .containsExactly(
                            "CONNECT service.invalid:80 with []",
                            "GET /user with [Authorization, X-Api-Key, Cookie]",
                            "CONNECT service.invalid:80 with []",
                            "GET /users/1 with [Authorization, X-Api-Key, Cookie]",
                            "CONNECT other.invalid:80 with []",
                            "GET /users/2 with []");
        }
    }

    /**
     * Opens the tunnel a client asks for, answers the request sent through it, and adds both to the requests given.
     */
    private static void answerThroughTunnel(ServerSocket proxy, List<String> requests, String response) throws IOException {
        proxy.setSoTimeout(20_000);
        try (Socket connection = proxy.accept();
             Scanner request = new Scanner(connection.getInputStream()).useDelimiter("\r\n\r\n")) {
            connection.setSoTimeout(20_000);
            requests.add(request.next());
            connection.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".getBytes());
            requests.add(request.next());
            connection.getOutputStream().write(("HTTP/1.1 " + response).getBytes());
        }
    }

    @Test
    @DisplayName("Loses the credentials an interceptor of the application replaced as well")
    void testRedirectWithReplacedCredentials(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(okJson("{}")));
        CloseableHttpAsyncClient client = defaultHttpClientBuilder(null)
                .addExecInterceptorFirst("renewal", (request, body, scope, chain, callback) -> {
                    request.setHeader("X-Api-Key", "renewed");
                    chain.proceed(request, body, scope, callback);
                })
                .build();

        try (UserApi api = new ApacheHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("X-Api-Key", equalTo("renewed")));
        otherService.verify(getRequestedFor(urlEqualTo(URL_USER)).withoutHeader("X-Api-Key"));
    }

    @Test
    @DisplayName("Loses the credentials of a request that an implementation sends with the client itself as well")
    void testRedirectOfOwnRequest(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + URL_USER)));
        otherService.stubFor(get(URL_USER).willReturn(okJson("{}")));

        try (ApacheHttpUserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(), wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            SimpleHttpRequest request = api.requestBuilder(SimpleRequestBuilder.get(), URL_USER).build();
            assertThat(api.client.execute(request, api.createContext(), null)).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("X-Api-Key", equalTo("key")));
        otherService.verify(getRequestedFor(urlEqualTo(URL_USER))
                .withoutHeader("Authorization")
                .withoutHeader("X-Api-Key")
                .withoutHeader("Cookie"));
    }

    @Test
    @DisplayName("Keeps the credentials when it repeats a request redirected within the service")
    void testRepeatedRedirect(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(post(URL_PREFERENCES).willReturn(seeOther("/users/1")));
        stubFor(get("/users/1").inScenario("Reset").whenScenarioStateIs(STARTED).willSetStateTo("Repeat")
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)));
        stubFor(get("/users/1").inScenario("Reset").whenScenarioStateIs("Repeat").willReturn(ok()));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS, null)) {
            assertThat(api.updatePreferences(Map.of("language", "en"))).succeedsWithin(Duration.ofSeconds(30));
        }

        verify(2, getRequestedFor(urlEqualTo("/users/1"))
                .withHeader("Authorization", equalTo("Bearer token"))
                .withHeader("X-Api-Key", equalTo("key"))
                .withHeader("Cookie", equalTo("session=abc")));
    }

    @Test
    @DisplayName("Sends each request as the interceptors of the application leave it")
    void testInterceptedRequest(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect("/users/1")));
        stubFor(get("/users/1").willReturn(okJson("{}")));
        CloseableHttpAsyncClient client = defaultHttpClientBuilder(null)
                .addExecInterceptorLast("signature", (request, body, scope, chain, callback) -> {
                    request.removeHeaders("X-Api-Key");
                    chain.proceed(request, body, scope, callback);
                })
                .addRequestInterceptorLast((request, body, context) -> {
                    request.setAuthority(new URIAuthority("service.invalid"));
                    request.removeHeaders("Authorization");
                })
                .build();

        try (UserApi api = new ApacheHttpUserApi(client, wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            assertThat(api.getUser()).succeedsWithin(Duration.ofSeconds(30));
        }

        for (String url : List.of(URL_USER, "/users/1")) {
            verify(getRequestedFor(urlEqualTo(url))
                    .withHeader("Cookie", equalTo("session=abc"))
                    .withoutHeader("Authorization")
                    .withoutHeader("X-Api-Key"));
        }
    }

    @Test
    @DisplayName("Asks a proxy for a tunnel to an address, without the credentials")
    void testTunnelToAddress() throws IOException {
        try (ServerSocket proxy = new ServerSocket(0);
             UserApi api = newUserApi("https://[::1]", CREDENTIALS, ProxyConfiguration.from("localhost", proxy.getLocalPort()))) {
            proxy.setSoTimeout(20_000);
            api.getUser();

            try (Socket connection = proxy.accept();
                 Scanner request = new Scanner(connection.getInputStream()).useDelimiter("\r\n\r\n")) {
                connection.setSoTimeout(20_000);
                assertThat(request.next())
                        .startsWith("CONNECT [::1]:443 ")
                        .doesNotContain("Authorization", "X-Api-Key", "Cookie");
            }
        }
    }

    @Test
    @DisplayName("Sends a request whose URL java.net.URI refuses, and names it when the service answers with an error")
    void testUrlOutsideJava(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(urlPathEqualTo(URL_USER)).withCookie("session", equalTo("abc")).willReturn(notFound()));

        try (ApacheHttpUserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(), wiremock.getHttpBaseUrl(), CREDENTIALS)) {
            SimpleRequestBuilder request = api.requestBuilder(SimpleRequestBuilder.get(), URL_USER).setPath(URL_USER + "?name=chuck|norris");

            assertThat(api.sendAsync(request, User.class))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(ResponseException.class)
                    .withMessageEndingWith("GET " + wiremock.getHttpBaseUrl() + "/user?name=chuck|norris");
        }
    }

    @Test
    @DisplayName("Gets the list the service answers to an upload with")
    void testUploadAnsweredWithList(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(any(urlEqualTo(URL_AVATAR)).willReturn(okJson("[{\"username\": \"First\"}, {\"username\": \"Second\"}]")));
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");

        try (ApacheHttpUserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            CompletableFuture<List<User>> users = api.sendAsync(api.requestBuilder(put(), URL_AVATAR),
                    multipartWithFiles(file.toFile()), new TypeReference<>() {});

            assertThat(users.join())
                    .extracting(User::getUsername)
                    .containsExactly("First", "Second");
        }
    }

    @Test
    @DisplayName("Reads a file again when the request sending it is repeated")
    void testRepeatedUpload(@TempDir Path directory) throws IOException {
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");

        try (ServerSocket service = new ServerSocket(0);
             ApacheHttpUserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null).build(),
                     "http://localhost:" + service.getLocalPort(), new AnonymousAuthentication())) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> upload = api.sendAsync(api.requestBuilder(put(), URL_AVATAR), multipartWithFiles(file.toFile()), Void.class);
            try (Socket connection = service.accept()) {
                connection.setSoTimeout(20_000);
                connection.getInputStream().read();
                Files.move(Files.writeString(directory.resolve("new.txt"), "Update"), file, ATOMIC_MOVE);
                connection.setSoLinger(true, 0);
            }
            try (Socket connection = service.accept();
                 Scanner request = new Scanner(connection.getInputStream()).useDelimiter("--\r\n")) {
                connection.setSoTimeout(20_000);
                assertThat(request.next()).contains("Content-Length: ").contains("\r\n\r\nUpdate\r\n");
                connection.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".getBytes());

                assertThat(upload).succeedsWithin(Duration.ofSeconds(30));
            }
        }
    }

    @Test
    @DisplayName("Fails the future of an upload whose file is missing, rather than throwing")
    void testMissingUpload(@TempDir Path directory) throws IOException {
        try (UserApi api = newUserApi("http://localhost", new AnonymousAuthentication(), null)) {
            assertThat(api.uploadAvatar(directory.resolve("avatar.txt").toFile()))
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .havingCause()
                    .isInstanceOf(RequestException.class)
                    .withMessage("Request POST http://localhost/user/avatar failed")
                    .withCauseInstanceOf(NoSuchFileException.class);
        }
    }

    @Test
    @DisplayName("Fails when a file is shorter than the length declared")
    void testShortenedUpload(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(ok()));
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");

        try (UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null)
                .addRequestInterceptorFirst((request, body, context) -> Files.writeString(file, "New"))
                .build(), wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            assertThat(api.uploadAvatar(file.toFile()))
                    .failsWithin(Duration.ofSeconds(20))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(RequestException.class)
                    .withRootCauseInstanceOf(EOFException.class);
        }
    }

    @Test
    @DisplayName("Sends a request again when its connection is reset")
    void testResetConnection(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).inScenario("Reset").whenScenarioStateIs(STARTED).willSetStateTo("Repeat")
                .willReturn(aResponse().withFault(CONNECTION_RESET_BY_PEER)));
        stubFor(get(URL_USER).inScenario("Reset").whenScenarioStateIs("Repeat")
                .willReturn(okJson("{\"username\": \"Repeated\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Repeated");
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

    @Test
    @DisplayName("Aborts a request sent before the client tells of the opening of its connection")
    void testGivenUpBeforeOpening() throws IOException {
        CompletableFuture<Void> sent = new CompletableFuture<>();
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi(service.getLocalPort(), newConnections(connector -> {
                 Future<AsyncConnectionEndpoint> opening = connector.get();
                 sent.join();
                 return opening;
             }))) {
            service.setSoTimeout(20_000);
            CompletableFuture<CompletableFuture<User>> user = supplyAsync(api::getUser);
            try (Socket connection = service.accept()) {
                connection.setSoTimeout(20_000);
                connection.getInputStream().read();
                sent.complete(null);
                user.join().cancel(true);

                assertThatClientCloses(connection);
            }
        }
    }

    @Test
    @DisplayName("Closes the connection that opens once its request is given up")
    void testGivenUpDuringOpening() throws IOException {
        CompletableFuture<Void> givenUp = new CompletableFuture<>();
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi(service.getLocalPort(), newConnections(connector -> {
                 givenUp.thenRun(connector::get);
                 return new CompletableFuture<>();
             }))) {
            service.setSoTimeout(20_000);
            api.getUser().cancel(true);
            givenUp.complete(null);

            try (Socket connection = service.accept()) {
                assertThatClientCloses(connection);
            }
        }
    }

    @Test
    @DisplayName("Refuses to send a request again once it is given up")
    void testGivenUpBeforeRepetition() throws IOException {
        CompletableFuture<AsyncExecChain.Scope> sent = new CompletableFuture<>();
        try (UserApi api = new ApacheHttpUserApi(defaultHttpClientBuilder(null)
                .addExecInterceptorFirst("sent", (request, body, scope, chain, callback) -> sent.complete(scope))
                .build(), "http://localhost", new AnonymousAuthentication())) {
            api.getUser().cancel(true);
            AsyncExecChain.Scope scope = sent.join();

            assertThatExceptionOfType(InterruptedIOException.class)
                    .isThrownBy(() -> RequestCancellation.execute(scope.originalRequest, null, scope, (request, body, again, callback) -> {
                        // Sent again
                    }, null));
        }
    }

    @Test
    @DisplayName("Fails the requests still waiting for a connection once closed")
    void testCloseWithWaitingRequest() throws IOException {
        UserApi api = newUserApi(80, new PoolingAsyncClientConnectionManager() {

            @Override
            public Future<AsyncConnectionEndpoint> lease(String id, HttpRoute route, Object state, Timeout timeout,
                                                         FutureCallback<AsyncConnectionEndpoint> callback) {
                return new CompletableFuture<>();
            }

        });
        CompletableFuture<User> user = api.getUser();

        api.close();

        assertThat(user)
                .failsWithin(Duration.ofSeconds(20))
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(RequestException.class);
    }

    /**
     * Creates connections which the given function opens, by the connector it gets.
     */
    private static PoolingAsyncClientConnectionManager newConnections(
            Function<Supplier<Future<AsyncConnectionEndpoint>>, Future<AsyncConnectionEndpoint>> opener) {
        return new PoolingAsyncClientConnectionManager() {

            @Override
            public Future<AsyncConnectionEndpoint> connect(AsyncConnectionEndpoint endpoint, ConnectionInitiator initiator, Timeout timeout,
                                                           Object attachment, HttpContext context, FutureCallback<AsyncConnectionEndpoint> callback) {
                return opener.apply(() -> super.connect(endpoint, initiator, timeout, attachment, context, callback));
            }

        };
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

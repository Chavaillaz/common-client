package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.apache.ApacheHttpUtils.multipartWithFiles;
import static com.chavaillaz.client.common.model.UserApi.URL_AVATAR;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static com.github.tomakehurst.wiremock.http.Fault.CONNECTION_RESET_BY_PEER;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.util.concurrent.CompletableFuture.supplyAsync;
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
import java.nio.file.Path;
import java.time.Duration;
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

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.http.HttpServerResponse;
import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.async.AsyncExecChain;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManager;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.client5.http.nio.AsyncConnectionEndpoint;
import org.apache.hc.core5.concurrent.FutureCallback;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.reactor.ConnectionInitiator;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

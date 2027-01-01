package com.chavaillaz.client.common.model;

import static com.chavaillaz.client.common.model.UserApi.URL_AVATAR;
import static com.chavaillaz.client.common.model.UserApi.URL_PREFERENCES;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.chavaillaz.client.common.model.UserApi.URL_USERS;
import static com.chavaillaz.client.common.model.UserApi.stubForUserApi;
import static com.chavaillaz.client.common.utility.Utils.getCookieHeader;
import static com.github.tomakehurst.wiremock.client.WireMock.aMultipart;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.findAll;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.seeOther;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.temporaryRedirect;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static com.github.tomakehurst.wiremock.http.Fault.EMPTY_RESPONSE;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.CompletableFuture.allOf;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.apache.commons.lang3.exception.ExceptionUtils.getStackTrace;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.InstanceOfAssertFactories.type;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.Named.named;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Scanner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.WriterAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.chavaillaz.client.common.exception.DeserializationException;
import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.Authentication;
import com.chavaillaz.client.common.security.TokenAuthentication;
import com.chavaillaz.client.common.utility.ProxyConfiguration;

/**
 * The scenarios every client plays against the same service, which WireMock stands for, each subclass giving the
 * {@link UserApi} of the client it tests.
 */
@WireMockTest
public abstract class AbstractUserApiTest {

    private static final byte[] AVATAR = {(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xFF};

    /**
     * Credentials in each of the places an authentication has for them.
     */
    protected static final Authentication CREDENTIALS =
            newAuthentication(Map.of("Authorization", "Bearer token", "X-Api-Key", "key"), Map.of("session", "abc"));

    /**
     * Another service, on another port of the same host.
     */
    @RegisterExtension
    protected static final WireMockExtension otherService = WireMockExtension.newInstance().build();

    /**
     * Creates the API of users calling the service through the client tested.
     *
     * @param baseUrl        The base URL of the service
     * @param authentication The authentication of the requests
     * @param proxy          The proxy to call the service through, if any
     * @return The API of users
     */
    protected abstract UserApi newUserApi(String baseUrl, Authentication authentication, @Nullable ProxyConfiguration proxy);

    /**
     * Creates the API of users giving up on a service silent for the time given, which it sets as an application does.
     *
     * @param baseUrl The base URL of the service
     * @param limit   The limit on the silence of the service
     * @return The API of users
     */
    protected abstract UserApi newUserApi(String baseUrl, Duration limit);

    /**
     * Creates the API of users for which nobody follows the redirects of the service.
     *
     * @param baseUrl The base URL of the service
     * @return The API of users
     */
    protected abstract UserApi newUserApiWithoutRedirects(String baseUrl);

    /**
     * Creates the API of users keeping the cookies of the service from one request to the next.
     *
     * @param baseUrl The base URL of the service
     * @return The API of users
     */
    protected abstract UserApi newUserApiWithSession(String baseUrl);

    /**
     * Tells whether the client can abort a request under way.
     *
     * @return {@code true} if it can, {@code false} if the request goes on
     */
    protected boolean canAbort() {
        return true;
    }

    /**
     * Creates an authentication filling the headers and the cookies given.
     *
     * @param headers The headers, with their value
     * @param cookies The cookies, with their value
     * @return The authentication
     */
    protected static Authentication newAuthentication(Map<String, String> headers, Map<String, String> cookies) {
        return new Authentication() {

            @Override
            public void fillHeaders(BiConsumer<String, String> addHeader) {
                headers.forEach(addHeader);
            }

            @Override
            public void fillCookies(BiConsumer<String, String> addCookie) {
                cookies.forEach(addCookie);
            }

        };
    }

    @BeforeEach
    void setup() {
        stubForUserApi();
    }

    @Test
    @DisplayName("Gets the user the service answers with")
    void testGetUser(WireMockRuntimeInfo wiremock) throws IOException {
        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("WireMock");
        }
    }

    @Test
    @DisplayName("Asks for the URL holding the values given, whatever their characters")
    void testGetGroupUser(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(urlEqualTo("/groups/R%26D%20%2F%20Z%C3%BCrich/user?startAt=1000"))
                .willReturn(okJson("{\"username\": \"Member\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getGroupUser("R&D / Zürich", 1000).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Member");
        }
    }

    @Test
    @DisplayName("Gets the list the service answers with")
    void testGetUsers(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USERS).willReturn(okJson("[{\"username\": \"First\"}, {\"username\": \"Second\"}]")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUsers().join())
                    .extracting(User::getUsername)
                    .containsExactly("First", "Second");
        }
    }

    @Test
    @DisplayName("Asks for a URL having text outside ASCII in UTF-8")
    void testUrlOutsideAscii(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(urlEqualTo("/z%C3%BCrich/user")).willReturn(okJson("{\"username\": \"Zoë\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl() + "/zürich", new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoë");
        }
    }

    @Test
    @DisplayName("Asks for the root of the service with a query alone")
    void testUrlOfQuery(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get("/?name=Zoe").willReturn(okJson("{\"username\": \"Zoe\"}")));
        stubFor(get(URL_USER).willReturn(temporaryRedirect(wiremock.getHttpBaseUrl() + "?name=Zoe")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS, null)) {
            assertThat(api.getUserAt("?name=Zoe").join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoe");
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoe");
        }
    }

    @Test
    @DisplayName("Sends the body it serializes as JSON")
    void testUpdateUser(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(put(URL_USER)
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(equalToJson("{\"username\": \"Updated\"}"))
                .willReturn(okJson("{\"username\": \"Updated\"}")));
        User user = new User();
        user.setUsername("Updated");

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.updateUser(user).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Updated");
        }
    }

    @Test
    @DisplayName("Gets the body the service answers with as a stream of its bytes")
    void testGetAvatar(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_AVATAR).willReturn(aResponse().withStatus(200).withBody(AVATAR)));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null);
             InputStream avatar = api.getAvatar().join()) {
            assertThat(avatar).hasBinaryContent(AVATAR);
        }
    }

    @Test
    @DisplayName("Gets an empty stream when the service answers without content")
    void testGetNoAvatar(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_AVATAR).willReturn(noContent()));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null);
             InputStream avatar = api.getAvatar().join()) {
            assertThat(avatar).isEmpty();
        }
    }

    @Test
    @DisplayName("Completes with nothing when the service answers without content")
    void testDeleteUser(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(delete(URL_USER).willReturn(noContent()));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.deleteUser().join()).isNull();
        }
    }

    @Test
    @DisplayName("Fails with the status and the body of an error response")
    void testErrorResponse(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse().withStatus(404).withBody("\"Not Found\"")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            CompletionException failure = assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getUser().join())
                    .actual();
            assertThat(failure.getCause())
                    .asInstanceOf(type(ResponseException.class))
                    .extracting(ResponseException::getStatusCode, ResponseException::getBody)
                    .containsExactly(404, "Not Found");
        }
    }

    @Test
    @DisplayName("Fails with the status and the body of an error response, also when asked for a stream")
    void testErrorResponseToStream(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_AVATAR).willReturn(aResponse().withStatus(404).withBody("\"Not Found\"")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getAvatar().join())
                    .havingCause()
                    .asInstanceOf(type(ResponseException.class))
                    .extracting(ResponseException::getStatusCode, ResponseException::getBody)
                    .containsExactly(404, "Not Found");
        }
    }

    @Test
    @DisplayName("Reads an answer, and an error response, in the charset it declares")
    void testCharsetOfResponse(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse()
                .withHeader("Content-Type", "application/json; charset=\"ISO-8859-1\"")
                .withBody("{\"username\": \"Zoë\"}".getBytes(ISO_8859_1))));
        stubFor(get(URL_AVATAR).willReturn(aResponse()
                .withStatus(404)
                .withHeader("Content-Type", "application/json; charset=ISO-8859-1")
                .withBody("\"Zoë\"".getBytes(ISO_8859_1))));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoë");
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getAvatar().join())
                    .havingCause()
                    .asInstanceOf(type(ResponseException.class))
                    .extracting(ResponseException::getBody)
                    .isEqualTo("Zoë");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://users.invalid", "http://users.invalid:8080"})
    @DisplayName("Names the request of an error response, by its method and its whole URL")
    void testErrorResponseRequest(String baseUrl, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get("/groups/R%26D/user?startAt=10").willReturn(aResponse().withStatus(404).withBody("\"Not Found\"")));
        ProxyConfiguration proxy = ProxyConfiguration.from("localhost", wiremock.getHttpPort());

        try (UserApi api = newUserApi(baseUrl, new AnonymousAuthentication(), proxy)) {
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getGroupUser("R&D", 10).join())
                    .havingCause()
                    .withMessage("Service responded with 404: Not Found for GET " + baseUrl + "/groups/R%26D/user?startAt=10");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    @DisplayName("Sends a request once when the service refuses it for the moment")
    void testRefusedRequest(int status, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse().withStatus(status).withBody("\"Busy\"")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser())
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(ResponseException.class);
        }
        verify(1, getRequestedFor(urlEqualTo(URL_USER)));
    }

    @Test
    @DisplayName("Fails with what the client throws when it cannot read an error response")
    void testUnreadableErrorResponse(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse().withStatus(502).withBody("<html>Bad Gateway</html>")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser())
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(DeserializationException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 502})
    @DisplayName("Names the request whose answer it cannot read, by its method and its whole URL")
    void testUnreadableResponse(int status, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(aResponse().withStatus(status).withBody("<html>Sign in</html>")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getUser().join())
                    .havingCause()
                    .withMessageEndingWith("from <html>Sign in</html> for GET " + wiremock.getHttpBaseUrl() + URL_USER)
                    .asInstanceOf(type(DeserializationException.class))
                    .extracting(DeserializationException::getContent)
                    .isEqualTo("<html>Sign in</html>");
        }
    }

    @Test
    @DisplayName("Fails when nothing listens at the address of the service")
    void testUnreachable() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }

        try (UserApi api = newUserApi("http://localhost:" + port, new AnonymousAuthentication(), null)) {
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getUser().join())
                    .havingCause()
                    .isInstanceOf(RequestException.class)
                    .withMessage("Request GET http://localhost:" + port + "/user failed")
                    .withCauseInstanceOf(ConnectException.class);
        }
    }

    @Test
    @DisplayName("Fails when the service does not answer")
    void testSilentService() throws IOException {
        assertThatSilenceFails(exchange -> {
            // Neither answers nor closes the connection
        });
    }

    @Test
    @DisplayName("Fails when the service stops in the middle of its answer")
    void testUnfinishedResponse() throws IOException {
        assertThatSilenceFails(exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
        });
    }

    @Test
    @DisplayName("Fails when the service redirects to an address which does not answer")
    void testSilentRedirect() throws IOException {
        assertThatSilenceFails(exchange -> {
            if (URL_USER.equals(exchange.getRequestURI().getPath())) {
                exchange.getResponseHeaders().set("Location", "/users/1");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
        });
    }

    private void assertThatSilenceFails(HttpHandler handler) throws IOException {
        HttpServer service = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        service.createContext("/", handler);
        service.start();

        try (UserApi api = newUserApi("http://localhost:" + service.getAddress().getPort(), Duration.ofMillis(200))) {
            assertThat(api.getUser())
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(RequestException.class);
        } finally {
            service.stop(0);
        }
    }

    @Test
    @DisplayName("Closes the connection of a request its caller gives up")
    void testGivenUpRequest() throws IOException {
        assumeTrue(canAbort());
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<User> user = api.getUser();
            try (Socket connection = service.accept()) {
                user.orTimeout(1, MILLISECONDS);

                assertThatClientCloses(connection);
            }
        }
    }

    @Test
    @DisplayName("Closes the connection its caller gives up once the service has redirected it")
    void testGivenUpRedirect() throws IOException {
        assumeTrue(canAbort());
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<User> user = api.getUser();
            try (Socket redirected = service.accept()) {
                redirected.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: /users/1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(UTF_8));
                try (Socket connection = service.accept()) {
                    user.orTimeout(1, MILLISECONDS);

                    assertThatClientCloses(connection);
                }
            }
        }
    }

    @Test
    @DisplayName("Leaves the connection of a redirect to the next request when the caller gives up the request redirected")
    void testGivenUpRedirectToAnotherService() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             ServerSocket other = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            other.setSoTimeout(20_000);
            CompletableFuture<User> redirected = api.getUser();
            try (Socket connection = service.accept();
                 Scanner requests = new Scanner(connection.getInputStream()).useDelimiter("\r\n\r\n")) {
                connection.setSoTimeout(20_000);
                requests.next();
                connection.getOutputStream().write(("HTTP/1.1 302 Found\r\nLocation: http://localhost:" + other.getLocalPort()
                        + "/users/1\r\nContent-Length: 0\r\n\r\n").getBytes(UTF_8));
                try (Socket redirect = other.accept()) {
                    CompletableFuture<User> user = api.getUser();
                    requests.next();

                    redirected.cancel(true);
                    if (canAbort()) {
                        assertThatClientCloses(redirect);
                    }
                    connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".getBytes(UTF_8));

                    assertThat(user).succeedsWithin(Duration.ofSeconds(20));
                }
            }
        }
    }

    /**
     * Fails with a {@link SocketTimeoutException} unless the client closes the connection.
     */
    protected static void assertThatClientCloses(Socket connection) throws IOException {
        connection.setSoTimeout(20_000);
        try {
            connection.getInputStream().readAllBytes();
        } catch (SocketException e) {
            // Closed as well, by a reset
        }
    }

    @Test
    @DisplayName("Answers a request awaited in the continuation of another one")
    void testRequestInContinuation(WireMockRuntimeInfo wiremock) throws IOException {
        // More at once than any client has threads to receive the answers of a service
        int requests = Runtime.getRuntime().availableProcessors() + 5;

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(allOf(Stream.generate(() -> api.getUser().thenApply(user -> api.getUser().orTimeout(10, SECONDS).join()))
                    .limit(requests)
                    .toArray(CompletableFuture[]::new)))
                    .succeedsWithin(Duration.ofSeconds(30));
        }
    }

    @Test
    @DisplayName("Sends each request with the token the authentication has by then")
    void testRenewedToken(WireMockRuntimeInfo wiremock) throws IOException {
        AtomicInteger renewals = new AtomicInteger();
        Authentication authentication = new TokenAuthentication("token") {

            @Override
            public String getToken() {
                return super.getToken() + renewals.incrementAndGet();
            }

        };

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            api.getUser().join();
            api.getUser().join();
        }

        verify(1, getRequestedFor(urlEqualTo(URL_USER)).withHeader("Authorization", equalTo("Bearer token1")));
        verify(1, getRequestedFor(urlEqualTo(URL_USER)).withHeader("Authorization", equalTo("Bearer token2")));
    }

    @Test
    @DisplayName("Sends the cookies the authentication fills")
    void testCookies(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER)
                .withCookie("session", equalTo("abc"))
                .willReturn(okJson("{\"username\": \"Cookie\"}")));
        Authentication authentication = new AnonymousAuthentication() {

            @Override
            public void fillCookies(BiConsumer<String, String> addCookie) {
                addCookie.accept("session", "abc");
            }

        };

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Cookie");
        }
    }

    @Test
    @DisplayName("Forgets the cookies of the service, sending only the ones the authentication fills")
    void testCookiesOfService(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(okJson("{}").withHeader("Set-Cookie", "JSESSIONID=node01; Path=/")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS, null)) {
            api.getUser().join();
            api.getUser().join();
        }

        verify(2, getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("session=abc")));
    }

    @Test
    @DisplayName("Sends the service its cookies back when the application keeps a session")
    void testCookiesOfSession(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(okJson("{}").withHeader("Set-Cookie", "JSESSIONID=node01; Path=/")));

        try (UserApi api = newUserApiWithSession(wiremock.getHttpBaseUrl())) {
            api.getUser().join();
            api.getUser().join();
        }

        verify(1, getRequestedFor(urlEqualTo(URL_USER)).withoutHeader("Cookie"));
        verify(1, getRequestedFor(urlEqualTo(URL_USER)).withHeader("Cookie", equalTo("JSESSIONID=node01")));
    }

    @Test
    @DisplayName("Leaves out the user name and the password of the base URL, even one that no URL can have")
    void testBaseUrlWithPassword(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(okJson("{}")));
        String baseUrl = "http://chuck:se^cret@localhost:" + wiremock.getHttpPort();

        try (UserApi api = newUserApi(baseUrl, CREDENTIALS, null)) {
            api.getUser().join();
        }

        verify(getRequestedFor(urlEqualTo(URL_USER))
                .withHeader("Authorization", equalTo("Bearer token"))
                .withHeader("Cookie", equalTo("session=abc")));
    }

    @ParameterizedTest
    @MethodSource("credentialsWithLineBreak")
    @DisplayName("Does not show a credential with a line break when it fails")
    void testCredentialWithLineBreak(Authentication authentication, WireMockRuntimeInfo wiremock) throws IOException {
        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            // Apache HTTP sends a space instead of the line break, without failing
            Throwable failure = catchThrowable(() -> api.getUser().join());

            assertThat(getStackTrace(failure)).doesNotContain("secret");
        }
    }

    static Stream<Named<Authentication>> credentialsWithLineBreak() {
        return Stream.of(
                named("Authorization", newAuthentication(Map.of("Authorization", "Bearer secret\n"), Map.of())),
                named("Header of its own", newAuthentication(Map.of("X-Api-Key", "secret\n"), Map.of())),
                named("Cookie", newAuthentication(Map.of(), Map.of("session", "secret\n"))));
    }

    @Test
    @DisplayName("Logs no credential")
    void testLogsWithoutCredentials(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_AVATAR).willReturn(aResponse().withFault(EMPTY_RESPONSE)));
        StringWriter logs = new StringWriter();
        Appender appender = WriterAppender.createAppender(null, null, logs, "Logs", false, true);
        appender.start();
        LoggerConfig logger = new LoggerConfig("com.chavaillaz.client.common", Level.ALL, false);
        logger.addAppender(appender, null, null);
        LoggerContext context = LoggerContext.getContext(false);
        context.getConfiguration().addLogger(logger.getName(), logger);
        context.updateLoggers();
        Authentication authentication = newAuthentication(
                Map.of("Authorization", "Bearer secret", "X-Api-Key", "secret"), Map.of("session", "secret"));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            api.getUser().join();
            assertThat(api.getAvatar())
                    .failsWithin(Duration.ofSeconds(30))
                    .withThrowableOfType(ExecutionException.class);
        } finally {
            context.getConfiguration().removeLogger(logger.getName());
            context.updateLoggers();
        }

        assertThat(logs.toString()).contains("WireMock").doesNotContain("secret");
    }

    @Test
    @DisplayName("Sends the credentials with the whole URL of the service, but not with the one of another service")
    void testCredentialsOfFullUrl(WireMockRuntimeInfo wiremock) throws IOException {
        otherService.stubFor(get(URL_USER).willReturn(okJson("{\"username\": \"Other\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), CREDENTIALS, null)) {
            assertThat(api.getUserAt(wiremock.getHttpBaseUrl() + URL_USER).join())
                    .extracting(User::getUsername)
                    .isEqualTo("WireMock");
            assertThat(api.getUserAt(otherService.baseUrl() + URL_USER).join())
                    .extracting(User::getUsername)
                    .isEqualTo("Other");
        }

        verify(getRequestedFor(urlEqualTo(URL_USER))
                .withHeader("Authorization", equalTo("Bearer token"))
                .withHeader("X-Api-Key", equalTo("key"))
                .withHeader("Cookie", equalTo("session=abc")));
        otherService.verify(getRequestedFor(urlEqualTo(URL_USER))
                .withoutHeader("Authorization")
                .withoutHeader("X-Api-Key")
                .withoutHeader("Cookie"));
    }

    @ParameterizedTest
    @MethodSource("credentials")
    @DisplayName("Keeps the credentials when redirected within the service")
    void testRedirect(Authentication authentication, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect("/users/1")));
        stubFor(post(URL_PREFERENCES).willReturn(seeOther("/users/1")));
        stubFor(get("/users/1").willReturn(okJson("{\"username\": \"Redirected\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Redirected");
            api.updatePreferences(Map.of("language", "en")).join();
        }

        RequestPatternBuilder requests = getRequestedFor(urlEqualTo("/users/1"));
        headers(authentication).forEach((name, value) -> requests.withHeader(name, equalTo(value)));
        verify(2, requests);
    }

    @Test
    @DisplayName("Follows a redirect whose address the service writes in plain UTF-8")
    void testRedirectOutsideAscii(WireMockRuntimeInfo wiremock) throws IOException {
        // WireMock writes each character of a header as a byte
        String location = new String("/users/Zoë".getBytes(UTF_8), ISO_8859_1);
        stubFor(get(URL_USER).willReturn(temporaryRedirect(location)));
        // Apache HTTP asks for it as the service writes it
        stubFor(get(urlPathMatching("/users/Zo(%C3%AB|ë)")).willReturn(okJson("{\"username\": \"Zoë\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Zoë");
        }
    }

    @ParameterizedTest
    @MethodSource("credentials")
    @DisplayName("Loses the credentials when redirected to another service, even if this one redirects it back")
    void testRedirectToAnotherService(Authentication authentication, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(otherService.baseUrl() + "/users/1")));
        otherService.stubFor(get("/users/1").willReturn(temporaryRedirect("/users/2")));
        otherService.stubFor(get("/users/2").willReturn(temporaryRedirect(wiremock.getHttpBaseUrl() + "/users/3")));
        stubFor(get("/users/3").willReturn(okJson("{\"username\": \"Redirected\"}")));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), authentication, null)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("Redirected");
        }

        RequestPatternBuilder requests = getRequestedFor(urlPathMatching("/users/."));
        headers(authentication).forEach((name, value) -> requests.withoutHeader(name));
        otherService.verify(2, requests);
        verify(1, requests);
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    @DisplayName("Fails when what it asks for is at another address, to which nobody follows the redirect")
    void testRedirectNotFollowed(int status, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(any(anyUrl()).willReturn(aResponse()
                .withStatus(status)
                .withHeader("Location", "http://other.corp/users/1")
                .withBody("{\"username\": \"Redirect\"}")));

        try (UserApi api = newUserApiWithoutRedirects(wiremock.getHttpBaseUrl())) {
            assertThatRedirectFails(api.getUser(), status, "GET " + wiremock.getHttpBaseUrl() + URL_USER);
            assertThatRedirectFails(api.getAvatar(), status, "GET " + wiremock.getHttpBaseUrl() + URL_AVATAR);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 307, 308})
    @DisplayName("Fails when the service has not done what is asked for, but redirects the request")
    void testRedirectOfUndoneRequest(int status, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(delete(URL_USER).willReturn(aResponse().withStatus(status).withHeader("Location", "http://other.corp/users/1")));

        try (UserApi api = newUserApiWithoutRedirects(wiremock.getHttpBaseUrl())) {
            assertThatRedirectFails(api.deleteUser(), status, "DELETE " + wiremock.getHttpBaseUrl() + URL_USER);
        }
    }

    private static void assertThatRedirectFails(CompletableFuture<?> response, int status, String request) {
        assertThat(response)
                .failsWithin(Duration.ofSeconds(20))
                .withThrowableOfType(ExecutionException.class)
                .havingCause()
                .isInstanceOf(ResponseException.class)
                .withMessage("Service responded with " + status + " for " + request + ": redirect to http://other.corp/users/1 not followed");
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 303})
    @DisplayName("Succeeds when the service has done what is asked for, whatever it redirects to")
    void testRedirectOfDoneRequest(int status, WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(delete(URL_USER).willReturn(aResponse().withStatus(status).withHeader("Location", "http://other.corp/users")));

        try (UserApi api = newUserApiWithoutRedirects(wiremock.getHttpBaseUrl())) {
            assertThat(api.deleteUser()).succeedsWithin(Duration.ofSeconds(20));
        }
    }

    static Stream<Named<Authentication>> credentials() {
        return Stream.of(
                named("Token", new TokenAuthentication("token")),
                named("Header of its own", newAuthentication(Map.of("X-Api-Key", "key"), Map.of())),
                named("Cookie", newAuthentication(Map.of(), Map.of("session", "abc"))),
                named("All of them", CREDENTIALS));
    }

    private static Map<String, String> headers(Authentication authentication) {
        Map<String, String> headers = new HashMap<>();
        authentication.fillHeaders(headers::put);
        getCookieHeader(authentication).ifPresent(value -> headers.put("Cookie", value));
        return headers;
    }

    @Test
    @DisplayName("Calls the service through the proxy given")
    void testProxy(WireMockRuntimeInfo wiremock) throws IOException {
        ProxyConfiguration proxy = ProxyConfiguration.from("localhost", wiremock.getHttpPort());

        // No address resolves the host of the service: only the proxy, which WireMock stands for, answers
        try (UserApi api = newUserApi("http://users.invalid", new AnonymousAuthentication(), proxy)) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("WireMock");
        }
    }

    @Test
    @DisplayName("Sends the files of a multipart form")
    void testUploadAvatar(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(noContent()));
        File avatar = Files.writeString(directory.resolve("avatar.txt"), "Avatar").toFile();

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.uploadAvatar(avatar).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_AVATAR))
                .withAnyRequestBodyPart(aMultipart()
                        .withName("file")
                        .withBody(equalTo("Avatar"))));
    }

    @Test
    @DisplayName("Sends each file of a multipart form in a part of its own")
    void testUploadSeveralFiles(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(noContent()));
        File small = Files.writeString(directory.resolve("small.txt"), "Small").toFile();
        File large = Files.writeString(directory.resolve("large.txt"), "Large").toFile();

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.uploadAvatar(small, large).join();
        }

        // WireMock also reads the files nested in one part, unlike many services
        verify(postRequestedFor(urlEqualTo(URL_AVATAR))
                .withRequestBody(notContaining("multipart/mixed"))
                .withRequestBodyPart(aMultipart()
                        .withName("file")
                        .withHeader("Content-Disposition", containing("filename=\"small.txt\""))
                        .withBody(equalTo("Small"))
                        .build())
                .withRequestBodyPart(aMultipart()
                        .withName("file")
                        .withHeader("Content-Disposition", containing("filename=\"large.txt\""))
                        .withBody(equalTo("Large"))
                        .build()));
    }

    @Test
    @DisplayName("Sends the name of a file in UTF-8")
    void testUploadNameOutsideAscii(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        String name = "Zoë 日本.txt";
        assumeTrue(Charset.forName(System.getProperty("native.encoding")).newEncoder().canEncode(name),
                "The system cannot have a file of this name");
        stubFor(post(URL_AVATAR).willReturn(noContent()));
        File avatar = Files.writeString(directory.resolve(name), "Avatar").toFile();

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.uploadAvatar(avatar).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_AVATAR))
                .withRequestBody(containing("filename=\"" + name + "\"")));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS) // Whose files cannot have such a name
    @DisplayName("Encodes the characters of the name of a file that would end it in the body")
    void testUploadNameToEncode(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(noContent()));
        File avatar = Files.writeString(directory.resolve("100% \"Zoe\"\r\nX-Admin: true\\"), "Avatar").toFile();

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.uploadAvatar(avatar).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_AVATAR))
                .withRequestBody(containing("filename=\"100% %22Zoe%22%0D%0AX-Admin: true%5C\"\r\n")));
    }

    @Test
    @DisplayName("Sends a file of unknown type as binary")
    void testUploadUnknownFile(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(noContent()));
        File avatar = Files.write(directory.resolve("avatar"), AVATAR).toFile();

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.uploadAvatar(avatar).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_AVATAR))
                .withAnyRequestBodyPart(aMultipart()
                        .withName("file")
                        .withHeader("Content-Type", containing("application/octet-stream"))
                        .withBody(binaryEqualTo(AVATAR))));
    }

    @Test
    @DisplayName("Sends the entries of a form, whatever their characters")
    void testUpdatePreferences(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(post(URL_PREFERENCES).willReturn(noContent()));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.updatePreferences(Map.of("theme", "Zoë & 日本 €")).join();
        }

        // Decoded here, as WireMock would do it with the charset of the platform
        assertThat(findAll(postRequestedFor(urlEqualTo(URL_PREFERENCES))
                .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))))
                .extracting(request -> URLDecoder.decode(request.getBodyAsString(), UTF_8))
                .containsExactly("theme=Zoë & 日本 €");
    }

    @Test
    @DisplayName("Sends the entries of a form whose keys only differ by their case")
    void testUpdatePreferencesDifferingByCase(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(post(URL_PREFERENCES).willReturn(noContent()));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            api.updatePreferences(Map.of("theme", "dark", "Theme", "light")).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_PREFERENCES))
                .withFormParam("theme", equalTo("dark"))
                .withFormParam("Theme", equalTo("light")));
    }

}

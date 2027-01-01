package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.java.JavaHttpUtils.mimeMultipartData;
import static com.chavaillaz.client.common.java.JavaHttpUtils.multipartWithFiles;
import static com.chavaillaz.client.common.model.UserApi.URL_AVATAR;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.temporaryRedirect;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static java.net.http.HttpClient.Redirect.NORMAL;
import static java.net.http.HttpClient.Version.HTTP_2;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.InstanceOfAssertFactories.optional;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient.Version;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Scanner;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.sun.net.httpserver.HttpServer;
import org.apache.commons.lang3.tuple.Pair;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.model.UserClient;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.Authentication;
import com.chavaillaz.client.common.utility.ProxyConfiguration;

@DisplayName("AbstractJavaHttpClient")
class JavaHttpTest extends AbstractUserApiTest {

    @Override
    protected UserApi newUserApi(String baseUrl, Authentication authentication, @Nullable ProxyConfiguration proxy) {
        return new JavaHttpUserApi(defaultHttpClientBuilder(proxy).build(), baseUrl, authentication);
    }

    @Override
    protected UserApi newUserApi(String baseUrl, Duration limit) {
        return new JavaHttpUserApi(defaultHttpClientBuilder(null).build(), baseUrl, new AnonymousAuthentication()) {

            @Override
            protected HttpRequest.Builder requestBuilder(String url, Object... parameters) {
                return super.requestBuilder(url, parameters).timeout(limit);
            }

        };
    }

    @Override
    protected UserApi newUserApiWithoutRedirects(String baseUrl) {
        return new JavaHttpUserApi(defaultHttpClientBuilder(null).build(), baseUrl, new AnonymousAuthentication()) {

            @Override
            protected boolean followsRedirects() {
                return false;
            }

        };
    }

    @Override
    protected UserApi newUserApiWithSession(String baseUrl) {
        return new JavaHttpUserApi(defaultHttpClientBuilder(null).cookieHandler(new CookieManager()).build(), baseUrl, new AnonymousAuthentication());
    }

    @ParameterizedTest
    @CsvSource({
            "301, POST, GET, false", "302, POST, GET, false", "303, POST, GET, false", "303, PUT, GET, false", "303, DELETE, GET, false",
            "301, PUT, PUT, true", "302, DELETE, DELETE, true", "307, POST, POST, true", "308, POST, POST, true"
    })
    @DisplayName("Follows a redirect with the method and the body it asks for")
    void testRedirectMethod(int status, String method, String nextMethod, boolean repeated, WireMockRuntimeInfo wiremock) {
        stubFor(any(urlEqualTo(URL_USER)).willReturn(aResponse().withStatus(status).withHeader("Location", "/users/1").withBody("Redirect")));
        stubFor(any(urlEqualTo("/users/1")).willReturn(ok("Redirected")));

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            assertThat(api.sendAsyncBase(api.requestBuilder(URL_USER).method(method, BodyPublishers.ofString("{}")), BodyHandlers.ofString()).join().body())
                    .isEqualTo("Redirected");
        }

        RequestPatternBuilder next = new RequestPatternBuilder(RequestMethod.fromString(nextMethod), urlEqualTo("/users/1"));
        verify(repeated
                ? next.withRequestBody(equalTo("{}")).withHeader("Content-Type", equalTo("application/json"))
                : next.withRequestBody(absent()).withoutHeader("Content-Type"));
    }

    @ParameterizedTest
    @CsvSource({
            "http://service/user, /users/1, http://service/users/1",
            "http://service/user, https://service/users/1, https://service/users/1",
            "https://service/user, https://other/users/1, https://other/users/1",
            "https://service/user, http://service/users/1,",
            "http://service/user, http://my_service/users/1,",
            "http://service/user, ftp://service/users/1,",
            "http://service/user,,"
    })
    @DisplayName("Follows the redirects it can send a request to, but for the ones from HTTPS to HTTP")
    void testRedirectAddress(URI url, @Nullable String location, @Nullable URI expected) {
        JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(), "http://service", new AnonymousAuthentication());
        HttpRequest request = HttpRequest.newBuilder(url).method("HEAD", BodyPublishers.noBody()).build();
        HttpHeaders headers = HttpHeaders.of(location != null ? Map.of("Location", List.of(location)) : Map.of(), (name, value) -> true);

        Optional<HttpRequest> next = api.redirect(request, new ResponseInfo() {

            @Override
            public int statusCode() {
                return 303;
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public Version version() {
                return Version.HTTP_1_1;
            }

        }).map(HttpRequest.Builder::build);

        assertThat(next.map(HttpRequest::uri)).isEqualTo(Optional.ofNullable(expected));
        assertThat(next.map(HttpRequest::method)).isIn(Optional.of("HEAD"), Optional.empty());
    }

    @Test
    @DisplayName("Follows five redirects in a row, but not a sixth one")
    void testEndlessRedirect(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(get(URL_USER).willReturn(temporaryRedirect(URL_USER)));

        try (UserApi api = newUserApi(wiremock.getHttpBaseUrl(), new AnonymousAuthentication(), null)) {
            assertThatExceptionOfType(CompletionException.class)
                    .isThrownBy(() -> api.getUser().join())
                    .withCauseInstanceOf(ResponseException.class)
                    .withMessageEndingWith("redirect to /user not followed");
        }

        verify(6, getRequestedFor(urlEqualTo(URL_USER)));
    }

    @Test
    @DisplayName("Leaves the redirects to a client following them itself")
    void testRedirectOfClient(WireMockRuntimeInfo wiremock) {
        stubFor(get("/users/me").willReturn(temporaryRedirect(URL_USER)));

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).followRedirects(NORMAL).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            assertThat(api.sendAsyncBase(api.requestBuilder("/users/me"), BodyHandlers.ofString()).join())
                    .extracting(HttpResponse::previousResponse, optional(HttpResponse.class))
                    .isPresent();
        }
    }

    @Test
    @DisplayName("Calls the service as the client giving the API is told to: by its proxy, with its authentication")
    void testClient(WireMockRuntimeInfo wiremock) throws IOException {
        UserClient client = new JavaHttpUserClient("http://users.invalid")
                .withProxy("localhost", wiremock.getHttpPort())
                .withTokenAuthentication("token");

        // No address resolves the host of the service: only the proxy, which WireMock stands for, answers
        try (UserApi api = client.getUserApi()) {
            assertThat(api.getUser().join())
                    .extracting(User::getUsername)
                    .isEqualTo("WireMock");
            assertThat(client.getUserApi()).isSameAs(api);
        }

        verify(getRequestedFor(urlEqualTo(URL_USER)).withHeader("Authorization", equalTo("Bearer token")));
    }

    @Test
    @DisplayName("Offers HTTP/2 without TLS only when the request asks for it")
    void testVersionWithoutTls(WireMockRuntimeInfo wiremock) {
        stubFor(post(URL_USER).willReturn(ok()));

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).version(HTTP_2).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(wiremock.getHttpBaseUrl() + URL_USER))
                    .POST(BodyPublishers.ofString("{}"));

            api.sendAsyncBase(request, BodyHandlers.discarding()).join();
            verify(exactly(1), postRequestedFor(urlEqualTo(URL_USER)).withoutHeader("Upgrade"));

            api.sendAsyncBase(request.version(HTTP_2), BodyHandlers.discarding()).join();
            verify(exactly(1), postRequestedFor(urlEqualTo(URL_USER)).withHeader("Upgrade", equalTo("h2c")));
        }
    }

    @Test
    @DisplayName("Encodes the characters of the name of an entry that would end it in the body")
    void testEntryNameToEncode(WireMockRuntimeInfo wiremock) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(ok()));
        BodyPublisher body = mimeMultipartData(List.of(Pair.of("a\"; filename=\"b\r\n", "\"Zoe\"\r\n")), "Boundary", UTF_8);

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            api.sendAsync(api.requestBuilder(URL_AVATAR).POST(body), Void.class).join();
        }

        verify(postRequestedFor(urlEqualTo(URL_AVATAR)).withRequestBody(equalTo("--Boundary\r\n"
                + "Content-Disposition: form-data; name=\"a%22; filename=%22b%0D%0A\"\r\n\r\n"
                + "\"Zoe\"\r\n\r\n"
                + "--Boundary--")));
    }

    @Test
    @DisplayName("Reads a file each time it sends it, up to the length it had first")
    void testUploadFileAgain(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(ok()));
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");
        BodyPublisher body = mimeMultipartData(multipartWithFiles(file.toFile()), "Boundary", UTF_8);

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            api.sendAsync(api.requestBuilder(URL_AVATAR).POST(body), Void.class).join();
            Files.writeString(file, "Update of the avatar");
            api.sendAsync(api.requestBuilder(URL_AVATAR).POST(body), Void.class).join();
        }

        verify(1, postRequestedFor(urlEqualTo(URL_AVATAR)).withRequestBody(containing("\r\n\r\nAvatar\r\n--Boundary--")));
        verify(1, postRequestedFor(urlEqualTo(URL_AVATAR)).withRequestBody(containing("\r\n\r\nUpdate\r\n--Boundary--")));
    }

    @Test
    @DisplayName("Fails when a file is shorter than the length declared")
    void testUploadShortenedFile(WireMockRuntimeInfo wiremock, @TempDir Path directory) throws IOException {
        stubFor(post(URL_AVATAR).willReturn(ok()));
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");
        BodyPublisher body = mimeMultipartData(multipartWithFiles(file.toFile()), "Boundary", UTF_8);
        Files.writeString(file, "New");

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            assertThat(api.sendAsync(api.requestBuilder(URL_AVATAR).POST(body), Void.class))
                    .failsWithin(Duration.ofSeconds(20))
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(RequestException.class)
                    .withStackTraceContaining("EOFException");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("Aborts the request under way when a future derived from its own is cancelled")
    void testCancelledDerivedFuture(boolean redirected) throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> derived = api.getUser().thenApply(User::toString);
            if (redirected) {
                try (Socket connection = service.accept()) {
                    connection.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: /users/1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes());
                }
            }
            try (Socket connection = service.accept()) {
                derived.cancel(true);

                assertThatClientCloses(connection);
                assertThat(derived).isCancelled();
            }
        }
    }

    @Test
    @DisplayName("Closes the connection of a stream under way when a future derived from its own is cancelled")
    void testCancelledDerivedFutureOfStream() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<InputStream> avatar = api.getAvatar();
            CompletableFuture<?> derived = avatar.thenCompose(stream -> new CompletableFuture<>());
            try (Socket connection = service.accept()) {
                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\npart".getBytes());
                assertThat(avatar).succeedsWithin(Duration.ofSeconds(20));

                derived.cancel(true);

                assertThatClientCloses(connection);
            }
        }
    }

    @Test
    @DisplayName("Leaves the connection to the next request when the caller gives up a response already received")
    void testCancelledWhileReading() throws IOException {
        CompletableFuture<Void> received = new CompletableFuture<>();
        CompletableFuture<String> read = new CompletableFuture<>();
        try (ServerSocket service = new ServerSocket(0);
             JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                     "http://localhost:" + service.getLocalPort(), new AnonymousAuthentication())) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> response = api.sendAsyncBase(api.requestBuilder("/user"), info ->
                    BodySubscribers.mapping(BodySubscribers.discarding(), body -> {
                        received.complete(null);
                        return read.join();
                    }));
            try (Socket connection = service.accept();
                 Scanner requests = new Scanner(connection.getInputStream()).useDelimiter("\r\n\r\n")) {
                connection.setSoTimeout(20_000);
                requests.next();
                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".getBytes());
                assertThat(received).succeedsWithin(Duration.ofSeconds(20));
                CompletableFuture<User> user = api.getUser();
                requests.next();

                response.cancel(true);
                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".getBytes());

                assertThat(user).succeedsWithin(Duration.ofSeconds(20));
            }
        } finally {
            read.complete("");
        }
    }

    @Test
    @DisplayName("Leaves the connection to the next request when a future derived from the one of an ended request is cancelled")
    void testCancelledDerivedFutureOfEndedRequest() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<User> ended = api.getUser();
            CompletableFuture<?> derived = ended.thenCompose(user -> new CompletableFuture<>());
            try (Socket connection = service.accept();
                 Scanner requests = new Scanner(connection.getInputStream()).useDelimiter("\r\n\r\n")) {
                connection.setSoTimeout(20_000);
                requests.next();
                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".getBytes());
                assertThat(ended).succeedsWithin(Duration.ofSeconds(20));
                CompletableFuture<User> user = api.getUser();
                requests.next();

                derived.cancel(true);
                connection.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".getBytes());

                assertThat(user).succeedsWithin(Duration.ofSeconds(20));
            }
        }
    }

    @Test
    @DisplayName("Fails with the body of an error response as text, also when asked for its bytes or for a stream")
    void testErrorResponseToOtherHandlers(WireMockRuntimeInfo wiremock) {
        stubFor(get(URL_AVATAR).willReturn(aResponse().withStatus(404).withBody("\"Zoë not found\"")));

        try (JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                wiremock.getHttpBaseUrl(), new AnonymousAuthentication())) {
            for (BodyHandler<?> handler : List.of(BodyHandlers.ofByteArray(), BodyHandlers.ofInputStream())) {
                assertThatExceptionOfType(CompletionException.class)
                        .isThrownBy(() -> api.sendAsyncBase(api.requestBuilder(URL_AVATAR), handler).join())
                        .havingCause()
                        .asInstanceOf(type(ResponseException.class))
                        .extracting(ResponseException::getBody)
                        .isEqualTo("Zoë not found");
            }
        }
    }

    @Test
    @DisplayName("Closes the connection of an error response asked for as a stream once its caller gives it up")
    void testErrorResponseStream() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                     "http://localhost:" + service.getLocalPort(), new AnonymousAuthentication())) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> response = api.sendAsyncBase(api.requestBuilder("/user"), BodyHandlers.ofInputStream());
            try (Socket connection = service.accept()) {
                connection.getOutputStream().write("HTTP/1.1 500 Error\r\nContent-Length: 100\r\n\r\npart".getBytes());
                // The time for the client to read the beginning of the response
                response.orTimeout(500, MILLISECONDS);

                assertThatClientCloses(connection);
            }
        }
    }

    @Test
    @DisplayName("Releases the connection of an error response when asked for a stream")
    void testErrorResponseToStreamConnection() throws IOException {
        Set<InetSocketAddress> connections = ConcurrentHashMap.newKeySet();
        byte[] error = "Error ".repeat(20_000).getBytes();
        HttpServer service = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        service.createContext("/", exchange -> {
            connections.add(exchange.getRemoteAddress());
            exchange.sendResponseHeaders(500, error.length);
            exchange.getResponseBody().write(error);
            exchange.close();
        });
        service.start();

        try (UserApi api = newUserApi("http://localhost:" + service.getAddress().getPort(), new AnonymousAuthentication(), null)) {
            for (int call = 0; call < 2; call++) {
                assertThatExceptionOfType(CompletionException.class)
                        .isThrownBy(() -> api.getAvatar().join());
            }
        } finally {
            service.stop(0);
        }
        assertThat(connections).hasSize(1);
    }

}

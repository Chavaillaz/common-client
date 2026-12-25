package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.java.JavaHttpUtils.mimeMultipartData;
import static com.chavaillaz.client.common.java.JavaHttpUtils.multipartWithFiles;
import static com.chavaillaz.client.common.model.UserApi.URL_AVATAR;
import static com.chavaillaz.client.common.model.UserApi.URL_USER;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static java.net.http.HttpClient.Version.HTTP_2;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Scanner;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.model.AbstractUserApiTest;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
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
    protected boolean followsRedirects() {
        return false;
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

    @Test
    @DisplayName("Aborts the request under way when a future derived from its own is cancelled")
    void testCancelledDerivedFuture() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             UserApi api = newUserApi("http://localhost:" + service.getLocalPort(), new AnonymousAuthentication(), null)) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> derived = api.getUser().thenApply(User::toString);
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
    @DisplayName("Closes the connection of an error response whose body is a stream nobody gets")
    void testErrorResponseStream() throws IOException {
        try (ServerSocket service = new ServerSocket(0);
             JavaHttpUserApi api = new JavaHttpUserApi(defaultHttpClientBuilder(null).build(),
                     "http://localhost:" + service.getLocalPort(), new AnonymousAuthentication())) {
            service.setSoTimeout(20_000);
            CompletableFuture<?> response = api.sendAsyncBase(api.requestBuilder("/user"), BodyHandlers.ofInputStream());
            try (Socket connection = service.accept()) {
                connection.getOutputStream().write("HTTP/1.1 500 Error\r\nContent-Length: 100\r\n\r\n".getBytes());

                assertThat(response).failsWithin(Duration.ofSeconds(30));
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

package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.chavaillaz.client.common.model.AbstractUserApiTest;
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

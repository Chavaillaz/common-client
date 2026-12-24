package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Set;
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

    @Override
    protected Class<? extends Exception> unreachableException() {
        return ConnectException.class;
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

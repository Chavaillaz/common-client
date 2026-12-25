package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.utility.Utils.getCookieHeader;
import static java.lang.Boolean.TRUE;
import static java.net.URLEncoder.encode;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;
import static org.apache.commons.lang3.StringUtils.EMPTY;

import java.io.InputStream;
import java.net.URI;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import io.vertx.core.Future;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.client.HttpRequest;
import io.vertx.ext.web.client.HttpResponse;
import io.vertx.ext.web.client.WebClient;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Vert.x HTTP.
 */
public abstract class AbstractVertxHttpClient extends AbstractHttpClient implements AutoCloseable {

    protected final WebClient client;

    /**
     * Creates a new abstract client based on Vert.x HTTP client.
     *
     * @param client         The web client to use
     * @param baseUrl        The base URL of endpoints
     * @param authentication The authentication information
     */
    protected AbstractVertxHttpClient(WebClient client, String baseUrl, Authentication authentication) {
        super(baseUrl, authentication);
        this.client = client;
    }

    /**
     * Creates a request based on the given URL and replaces the parameters in it by the given ones.
     *
     * @param method     The HTTP method for the request to build
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request having the URL set, and the authentication if the URL is {@link #isTrusted trusted}
     */
    protected HttpRequest<Buffer> requestBuilder(HttpMethod method, String url, Object... parameters) {
        URI uri = url(url, parameters);
        var request = client.requestAbs(method, uri.toString())
                .putHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        if (isTrusted(uri)) {
            getAuthentication().fillHeaders(request::putHeader);
            getCookieHeader(getAuthentication()).ifPresent(value -> request.putHeader(HEADER_COOKIE, value));
        }
        return request;
    }

    /**
     * Creates a body buffer containing the given object serialized as JSON.
     *
     * @param object The object to serialize
     * @return The corresponding buffer for the request
     */
    protected Buffer body(Object object) {
        return Buffer.buffer(serialize(object));
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param request    The request
     * @param sender     The function sending the request, such as {@code HttpRequest::send}
     * @param returnType The domain object type class
     * @param <T>        The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> handleAsync(HttpRequest<Buffer> request,
                                                             Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender,
                                                             Class<T> returnType) {
        return handleAsync(request, sender, objectMapper.constructType(returnType));
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param request    The request
     * @param sender     The function sending the request, such as {@code HttpRequest::send}
     * @param returnType The domain object type class
     * @param <T>        The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> handleAsync(HttpRequest<Buffer> request,
                                                             Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender,
                                                             JavaType returnType) {
        return handleAsyncBase(request, sender)
                .thenApply(HttpResponse::bodyAsString)
                .thenApply(body -> deserialize(body, returnType));
    }

    /**
     * Sends a request and returns an input stream. The whole body is held in memory, however long it is.
     *
     * @param request The request
     * @param sender  The function sending the request, such as {@code HttpRequest::send}
     * @return A {@link CompletableFuture} with the input stream, empty for a response without body
     */
    protected CompletableFuture<InputStream> handleAsync(HttpRequest<Buffer> request,
                                                         Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender) {
        return handleAsyncBase(request, sender)
                // A response without content, such as a 204, has no body at all rather than an empty one
                .thenApply(response -> Objects.requireNonNullElseGet(response.body(), Buffer::buffer))
                .thenApply(VertxInputStream::new);
    }

    /**
     * Sends a request and returns the corresponding response buffer.
     * Vert.x cannot abort a request, which goes on when its caller gives up the future.
     *
     * @param request The request
     * @param sender  The function sending the request, such as {@code HttpRequest::send}
     * @return A {@link CompletableFuture} with the response buffer
     */
    protected CompletableFuture<HttpResponse<Buffer>> handleAsyncBase(HttpRequest<Buffer> request,
                                                                      Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender) {
        // Composed to fail as well with what is thrown when sending the request, such as by a closed client
        CompletableFuture<HttpResponse<Buffer>> exchange = Future.succeededFuture(request)
                .compose(sender)
                .toCompletionStage()
                .toCompletableFuture();
        return receive(exchange, request.method().name(), url(request), response -> checkResponse(request, response));
    }

    /**
     * Checks the response and throws an exception in case of unsuccessful call (not 2xx or 3xx status code).
     *
     * @param request  The request sent
     * @param response The HTTP response received
     * @return The same HTTP response as in parameter
     */
    protected HttpResponse<Buffer> checkResponse(HttpRequest<Buffer> request, HttpResponse<Buffer> response) {
        if (response.statusCode() >= 400) {
            throw responseException(
                    request.method().name(),
                    url(request),
                    response.statusCode(),
                    response.bodyAsString()
            );
        }
        return response;
    }

    /**
     * Gives the URL of a request, which only keeps the parts of the one it was created with.
     */
    private static String url(HttpRequest<Buffer> request) {
        boolean ssl = TRUE.equals(request.ssl());
        int defaultPort = ssl ? 443 : 80;
        String port = request.port() == defaultPort ? EMPTY : ":" + request.port();
        String url = (ssl ? "https://" : "http://") + request.host() + port + request.uri();
        // Vert.x takes the parameters out of the URI once the application adds one, but also when asked for them
        if (url.contains("?") || request.queryParams().isEmpty()) {
            return url;
        }
        return url + request.queryParams().entries().stream()
                .map(parameter -> encode(parameter.getKey(), UTF_8) + "=" + encode(parameter.getValue(), UTF_8))
                .collect(joining("&", "?", EMPTY))
                .replace("+", "%20");
    }

    /**
     * Closes the Vert.x web client, for everything else using it as well, but not the Vert.x instance it was created
     * with. The requests under way fail, as any later one does.
     */
    @Override
    public void close() {
        client.close();
    }

}

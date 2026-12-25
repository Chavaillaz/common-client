package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.utility.Utils.getCookieHeader;
import static java.net.http.HttpClient.Version.HTTP_1_1;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpResponse.ResponseInfo;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Java HTTP.
 */
public abstract class AbstractJavaHttpClient extends AbstractHttpClient implements AutoCloseable {

    protected final HttpClient client;

    /**
     * Creates a new abstract client based on Java HTTP client.
     *
     * @param client         The Java HTTP client to use
     * @param baseUrl        The base URL of service API
     * @param authentication The authentication information
     */
    protected AbstractJavaHttpClient(HttpClient client, String baseUrl, Authentication authentication) {
        super(baseUrl, authentication);
        this.client = client;
    }

    /**
     * Creates a new request builder based on the given URL and replaces the parameters in it by the given ones.
     *
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request builder having the URL set, and the authentication if the URL is {@link #isTrusted trusted}
     */
    protected HttpRequest.Builder requestBuilder(String url, Object... parameters) {
        URI uri = url(url, parameters);
        var builder = HttpRequest.newBuilder()
                .uri(uri)
                .header(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        if (isTrusted(uri)) {
            fillHeaders(builder::setHeader);
            getCookieHeader(getAuthentication()).ifPresent(value -> builder.setHeader(HEADER_COOKIE, value));
        }
        return builder;
    }

    /**
     * Creates the body publisher that is serializing the given object.
     *
     * @param object The object to serialize
     * @return The corresponding body publisher
     */
    protected BodyPublisher body(Object object) {
        return BodyPublishers.ofString(serialize(object));
    }

    /**
     * Checks the response and throws an exception in case of unsuccessful call (not 2xx or 3xx status code).
     *
     * @param response The HTTP response received
     * @param <T>      The response body type
     * @return The same HTTP response as in parameter
     */
    protected <T> HttpResponse<T> checkResponse(HttpResponse<T> response) {
        if (response.statusCode() >= 400) {
            throw responseException(
                    response.request().method(),
                    response.request().uri().toString(),
                    response.statusCode(),
                    response.body() instanceof ByteArrayInputStream error
                            ? new String(error.readAllBytes(), UTF_8)
                            : Objects.toString(response.body(), null)
            );
        }
        return response;
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param requestBuilder The request builder
     * @param returnType     The content type of the content received
     * @param <T>            The content type
     * @return A {@link CompletableFuture} with the deserialized response body
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(HttpRequest.Builder requestBuilder, Class<T> returnType) {
        return sendAsync(requestBuilder, objectMapper.constructType(returnType));
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param requestBuilder The request builder
     * @param returnType     The content type of the content received
     * @param <T>            The content type
     * @return A {@link CompletableFuture} with the deserialized response body
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(HttpRequest.Builder requestBuilder, JavaType returnType) {
        return read(sendAsyncBase(requestBuilder, BodyHandlers.ofString()),
                response -> deserialize(response.body(), returnType));
    }

    /**
     * Sends a request and returns an input stream.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the input stream
     */
    protected CompletableFuture<InputStream> sendAsync(HttpRequest.Builder requestBuilder) {
        return read(sendAsyncBase(requestBuilder, AbstractJavaHttpClient::streamBody), HttpResponse::body);
    }

    /**
     * Sends a request and returns the corresponding response, or fails once the service is silent for 30 seconds.
     * <p>
     * The timeout of the request replaces that limit, but the JDK also applies it to the whole upload and, from Java 26
     * on, to the whole download. The limit is also on the source of a body of known length, and on all the redirects of
     * a request without a body together. A stream nobody reads is not limited, nor is a body of unknown length while it
     * is sent: the service may then not be the one awaited.
     * <p>
     * Unless it asks for a version itself, a request without TLS goes over HTTP/1.1, whatever the version of the client:
     * for HTTP/2, the JDK offers to upgrade the connection, at which some services ignore the body. The same goes for a
     * body beyond 65,535 bytes or of unknown length, over TLS as well: over HTTP/2, the JDK may take all of it in
     * memory at once, and the limit then includes the time to send it.
     *
     * @param requestBuilder The request builder
     * @param bodyHandler    The handler of the response body
     * @param <T>            The response body type
     * @return A {@link CompletableFuture} with the response
     */
    protected <T> CompletableFuture<HttpResponse<T>> sendAsyncBase(HttpRequest.Builder requestBuilder, BodyHandler<T> bodyHandler) {
        HttpRequest request = requestBuilder.build();
        HttpRequest.Builder sent = requestBuilder.copy();
        if (request.version().isEmpty() && "http".equalsIgnoreCase(request.uri().getScheme())) {
            sent.version(HTTP_1_1);
        }
        Exchange<HttpResponse<T>> exchange = new Exchange<>(new CompletableFuture<>());
        SilenceLimit.sendAsync(client, sent, bodyHandler, exchange.givenUp).thenAccept(response -> {
            if (!exchange.complete(response)) {
                close(response);
            }
        }).exceptionally(failure -> {
            exchange.completeExceptionally(failure);
            return null;
        });
        return receive(exchange, request.method(), request.uri().toString(), this::checkResponse);
    }

    /**
     * Gives the executor on which requests end, which by default leaves them on the thread the Java HTTP client ends
     * them on: it already is one of the default executor of {@link CompletableFuture}.
     *
     * @return The executor
     */
    @Override
    protected Executor executor() {
        return Runnable::run;
    }

    /**
     * Gives the body of a response as a stream, once received for the one of an error: {@link #checkResponse} reads its
     * text, and nobody closes its stream, which would otherwise keep the connection open.
     */
    private static BodySubscriber<InputStream> streamBody(ResponseInfo response) {
        return response.statusCode() >= 400
                ? BodySubscribers.mapping(BodyHandlers.ofString().apply(response), body -> new ByteArrayInputStream(body.getBytes(UTF_8)))
                : BodySubscribers.ofInputStream();
    }

    /**
     * Does nothing, as the Java client needs no closing: the requests under way go on, and later ones still work.
     */
    @Override
    public void close() {
        // Java client does not need to be closed
    }

    /**
     * Future response, or any future derived from it. As with the ones of the JDK, cancelling one of them aborts the
     * request under way, but never one that has ended, whose connection may already serve another request.
     */
    private static final class Exchange<T> extends CompletableFuture<T> {

        /** The reason for which the caller gives the request up, shared by all these futures */
        private final CompletableFuture<Throwable> givenUp;

        private Exchange(CompletableFuture<Throwable> givenUp) {
            this.givenUp = givenUp;
        }

        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new Exchange<>(givenUp);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = super.cancel(mayInterruptIfRunning);
            if (cancelled && mayInterruptIfRunning) {
                givenUp.complete(new CancellationException());
            }
            return cancelled;
        }

    }

}

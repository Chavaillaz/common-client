package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.utility.Utils.readInputStream;
import static java.net.http.HttpClient.Redirect.NEVER;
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
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.atomic.AtomicReference;

import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Java HTTP.
 */
public abstract class AbstractJavaHttpClient extends AbstractHttpClient implements AutoCloseable {

    private static final int MAX_REDIRECTS = 5;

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
     * The request is declared as JSON: replace its {@code Content-Type} for another body, such as a form.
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
            fillCookieHeader(builder::setHeader);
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
     * Checks the response and throws an exception in case of unsuccessful call: a status code from 400 on, or the one of
     * a redirect nobody followed (301, 307 or 308).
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
                    text(response.body())
            );
        }
        return checkRedirect(response, Void.class);
    }

    /**
     * Gives the text of the body of an error, whose handler may have given its bytes or a stream instead.
     */
    @SneakyThrows
    private static @Nullable String text(@Nullable Object body) {
        if (body instanceof byte[] bytes) {
            return new String(bytes, UTF_8);
        }
        return body instanceof InputStream stream ? readInputStream(stream) : Objects.toString(body, null);
    }

    private static <T> HttpResponse<T> checkRedirect(HttpResponse<T> response, Class<?> type) {
        checkRedirect(
                response.request().method(),
                response.request().uri().toString(),
                response.statusCode(),
                response.headers().firstValue(HEADER_LOCATION).orElse(null),
                type
        );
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
     * Sends a request and returns an object of a generic type, such as {@code new TypeReference<List<User>>() {}}.
     *
     * @param requestBuilder The request builder
     * @param returnType     The content type of the content received
     * @param <T>            The content type
     * @return A {@link CompletableFuture} with the deserialized response body
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(HttpRequest.Builder requestBuilder, TypeReference<T> returnType) {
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
        return read(sendAsyncBase(requestBuilder, BodyHandlers.ofString()), response -> deserialize(
                response.request().method(),
                response.request().uri().toString(),
                checkRedirect(response, returnType.getRawClass()).body(),
                returnType
        ));
    }

    /**
     * Sends a request and returns an input stream.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the input stream
     */
    protected CompletableFuture<InputStream> sendAsync(HttpRequest.Builder requestBuilder) {
        return read(sendAsyncBase(requestBuilder, AbstractJavaHttpClient::streamBody),
                response -> checkRedirect(response, InputStream.class).body());
    }

    /**
     * Sends a request and returns the corresponding response, or fails once the service is silent for 30 seconds.
     * <p>
     * The timeout of the request replaces that limit, but the JDK also applies it to the whole upload and, from Java 26
     * on, to the whole download. The limit is also on the source of a body of known length. A stream nobody reads is not
     * limited, nor is a body of unknown length while it is sent: the service may then not be the one awaited.
     * <p>
     * Unless it asks for a version itself, a request without TLS goes over HTTP/1.1, whatever the version of the client:
     * for HTTP/2, the JDK offers to upgrade the connection, at which some services ignore the body. The same goes for a
     * body beyond 65,535 bytes or of unknown length, over TLS as well: over HTTP/2, the JDK may take all of it in
     * memory at once, and the limit then includes the time to send it.
     * <p>
     * This class follows the redirects, each of them within a limit of its own: up to five in a row, and never from
     * HTTPS to HTTP. A client following them itself is left to do so, within one limit for all of them, but gives most
     * credentials to any service it is redirected to.
     * <p>
     * The handler gets the body of an error response once it is there. The exception has its text if the handler gives
     * a string, or its bytes or a stream, which are read in UTF-8 whatever the charset declared, but not if it gives
     * anything else, such as lines.
     *
     * @param requestBuilder The request builder
     * @param bodyHandler    The handler of the response body, but for the one of a redirect that is followed
     * @param <T>            The response body type
     * @return A {@link CompletableFuture} with the response
     */
    protected <T> CompletableFuture<HttpResponse<T>> sendAsyncBase(HttpRequest.Builder requestBuilder, BodyHandler<T> bodyHandler) {
        HttpRequest request = requestBuilder.build();
        int redirects = followsRedirects() && client.followRedirects() == NEVER ? MAX_REDIRECTS : 0;
        Exchange<HttpResponse<T>> exchange = new Exchange<>(new CompletableFuture<>());
        send(requestBuilder, bodyHandler, redirects, exchange);
        return receive(exchange, request.method(), request.uri().toString(), this::checkResponse);
    }

    /**
     * Tells whether this class follows the redirects, which the client does not do by default.
     * Override this method to follow none: a 302 or a 303 is then a response, and any other redirect a failure.
     *
     * @return {@code true} by default
     */
    protected boolean followsRedirects() {
        return true;
    }

    /**
     * Sends a request, then the ones it is redirected to.
     *
     * @param requestBuilder The request builder
     * @param bodyHandler    The handler of the body of the last response
     * @param redirects      The number of redirects still to follow
     * @param exchange       The future response, the same for all of them
     * @param <T>            The response body type
     */
    private <T> void send(HttpRequest.Builder requestBuilder, BodyHandler<T> bodyHandler, int redirects, Exchange<HttpResponse<T>> exchange) {
        HttpRequest request = requestBuilder.build();
        HttpRequest.Builder versioned = requestBuilder.copy();
        if (request.version().isEmpty() && "http".equalsIgnoreCase(request.uri().getScheme())) {
            versioned.version(HTTP_1_1);
        }
        AtomicReference<HttpRequest.@Nullable Builder> next = new AtomicReference<>();
        SilenceLimit.sendAsync(client, versioned, response -> {
            next.set(redirects > 0 ? redirect(request, response).orElse(null) : null);
            return next.get() != null ? BodySubscribers.replacing(null) : body(response, bodyHandler);
        }, exchange.givenUp).thenAccept(response -> {
            if (next.get() != null) {
                send(next.get(), bodyHandler, redirects - 1, exchange);
            } else if (!exchange.complete(response)) {
                close(response);
            }
        }).exceptionally(failure -> {
            exchange.completeExceptionally(failure);
            return null;
        });
    }

    /**
     * Gives the request a response redirects to: as the JDK would, except that a {@code HEAD} stays one, that no header
     * tells the type of a body left out, and that no credentials go to another service.
     *
     * @param request  The request sent
     * @param response The response received
     * @return The builder of the next request, or empty if there is none to follow
     */
    Optional<HttpRequest.Builder> redirect(HttpRequest request, ResponseInfo response) {
        URI from = request.uri();
        int code = response.statusCode();
        boolean toGet = switch (code) {
            case 301, 302 -> "POST".equals(request.method());
            case 303 -> !"HEAD".equals(request.method());
            default -> false;
        };
        return redirection(from, code, response.headers().firstValue(HEADER_LOCATION).orElse(null))
                .filter(to -> "http".equalsIgnoreCase(from.getScheme()) || "https".equalsIgnoreCase(to.getScheme()))
                // The JDK sends nothing to a host such as my_service, whose name java.net.URI does not give
                .filter(to -> to.getHost() != null)
                .map(to -> {
                    boolean kept = keepsCredentials(from, to);
                    HttpRequest.Builder next = HttpRequest.newBuilder(request, (name, value) ->
                            (kept || !getCredentialHeaders().contains(name)) && !(toGet && HEADER_CONTENT_TYPE.equalsIgnoreCase(name)));
                    return (toGet ? next.GET() : next).uri(to);
                });
    }

    /**
     * Gives the body of a response with its handler, once received for the one of an error: {@link #checkResponse}
     * reads its text, and would otherwise wait for a stream that neither the limit nor the caller giving it up ends.
     */
    private static <T> BodySubscriber<T> body(ResponseInfo response, BodyHandler<T> handler) {
        if (response.statusCode() < 400) {
            return handler.apply(response);
        }
        return BodySubscribers.mapping(BodySubscribers.ofByteArray(), bytes -> {
            BodySubscriber<T> body = handler.apply(response);
            try (var publisher = new SubmissionPublisher<List<ByteBuffer>>(Runnable::run, 1)) {
                publisher.subscribe(body);
                publisher.submit(List.of(ByteBuffer.wrap(bytes)));
            }
            return body.getBody().toCompletableFuture().join();
        });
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
     * Gives the body of a response as a stream, which has the text of an error in UTF-8, whatever the charset the
     * service declares: {@link #checkResponse} reads it so.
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

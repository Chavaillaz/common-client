package com.chavaillaz.client.common.vertx;

import static io.vertx.core.http.HttpHeaders.CONTENT_LENGTH;
import static io.vertx.core.http.HttpHeaders.TRANSFER_ENCODING;
import static io.vertx.core.http.HttpMethod.GET;
import static io.vertx.core.http.HttpMethod.HEAD;
import static java.lang.Boolean.TRUE;
import static java.net.URLEncoder.encode;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.regex.Pattern.CASE_INSENSITIVE;
import static java.util.stream.Collectors.joining;
import static org.apache.commons.lang3.StringUtils.EMPTY;

import java.io.InputStream;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.vertx.core.Future;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClosedException;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.client.HttpRequest;
import io.vertx.ext.web.client.HttpResponse;
import io.vertx.ext.web.client.WebClient;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Vert.x HTTP.
 */
@SuppressWarnings("exports")
public abstract class AbstractVertxHttpClient extends AbstractHttpClient implements AutoCloseable {

    // As many as Vert.x follows by default
    private static final int MAX_REDIRECTS = 16;

    private static final Pattern CHARSET = Pattern.compile(";\\s*charset\\s*=\\s*\"?([^\\s;\"]+)", CASE_INSENSITIVE);

    protected final WebClient client;

    private final Set<CompletableFuture<HttpResponse<Buffer>>> exchanges = ConcurrentHashMap.newKeySet();

    // The requests whose redirects this class follows, with how many times each is under way
    private final Map<HttpRequest<Buffer>, Integer> followed = new ConcurrentHashMap<>();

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
     * The request is declared as JSON: replace its {@code Content-Type} for another body, such as a form.
     *
     * @param method     The HTTP method for the request to build
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request having the URL set, and the authentication if the URL is {@link #isTrusted trusted}
     */
    protected HttpRequest<Buffer> requestBuilder(HttpMethod method, String url, Object... parameters) {
        URI uri = url(url, parameters);
        var request = newRequest(method, uri)
                // Vert.x would nest the files of one field in a multipart/mixed part, which many services do not read
                .multipartMixed(false)
                .putHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        if (isTrusted(uri)) {
            fillHeaders(request::putHeader);
            fillCookieHeader(request::putHeader);
        }
        return request;
    }

    /**
     * Creates a request to a URL, whose path is at least a slash: Vert.x leaves it empty for a URL without one.
     */
    private HttpRequest<Buffer> newRequest(HttpMethod method, URI url) {
        HttpRequest<Buffer> request = client.requestAbs(method, url.toString());
        return request.uri().startsWith("/") ? request : request.uri("/" + request.uri());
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
     * Sends a request and returns an object of a generic type, such as {@code new TypeReference<List<User>>() {}}.
     *
     * @param request    The request
     * @param sender     The function sending the request, such as {@code HttpRequest::send}
     * @param returnType The domain object type
     * @param <T>        The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> handleAsync(HttpRequest<Buffer> request,
                                                             Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender,
                                                             TypeReference<T> returnType) {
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
                .thenApply(response -> checkRedirect(request, response, returnType.getRawClass()))
                .thenApply(AbstractVertxHttpClient::text)
                .thenApply(body -> deserialize(request.method().name(), url(request), body, returnType));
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
                .thenApply(response -> checkRedirect(request, response, InputStream.class))
                // A response without content, such as a 204, has no body at all rather than an empty one
                .thenApply(response -> Objects.requireNonNullElseGet(response.body(), Buffer::buffer))
                .thenApply(VertxInputStream::new);
    }

    /**
     * Sends a request and returns the corresponding response buffer.
     * Vert.x cannot abort a request, which goes on when its caller gives up the future.
     * This class follows the redirects of a request having credentials, as Vert.x does and up to 16 in a row: its sender
     * gets the first one, and the limit or the handler its client has for them does not count. Vert.x itself follows
     * the ones of any other request.
     *
     * @param request The request
     * @param sender  The function sending the request, such as {@code HttpRequest::send}
     * @return A {@link CompletableFuture} with the response buffer
     */
    protected CompletableFuture<HttpResponse<Buffer>> handleAsyncBase(HttpRequest<Buffer> request,
                                                                      Function<HttpRequest<Buffer>, Future<HttpResponse<Buffer>>> sender) {
        boolean taken = takeRedirects(request);
        CompletableFuture<HttpResponse<Buffer>> exchange = new CompletableFuture<>();
        exchanges.add(exchange);
        exchange.whenComplete((response, failure) -> exchanges.remove(exchange));
        // Composed to fail as well with what is thrown when sending the request, such as by a closed client
        Future.succeededFuture(request)
                .compose(sender)
                .onComplete(result -> {
                    if (taken) {
                        giveRedirectsBack(request);
                    }
                })
                .compose(response -> follow(request, response, taken ? MAX_REDIRECTS : 0))
                .onComplete(exchange::complete, exchange::completeExceptionally);
        return receive(exchange, request.method().name(), url(request), response -> checkResponse(request, response));
    }

    /**
     * Has this class follow the redirects of a request rather than Vert.x, if it has credentials: Vert.x gives a key in
     * a header of its own to any other service, and {@code Authorization} as well before version 5.1.5, but loses the
     * cookies even within the service.
     * Vert.x looks whether it follows them once the response is there: until then, the request says that it does not.
     *
     * @return {@code true} if this class follows them, {@code false} if Vert.x does, or nobody
     */
    private boolean takeRedirects(HttpRequest<Buffer> request) {
        return followed.compute(request, (key, times) -> {
            if (times == null && !(request.followRedirects() && hasCredentials(request))) {
                return null;
            }
            request.followRedirects(false);
            return times == null ? 1 : times + 1;
        }) != null;
    }

    private void giveRedirectsBack(HttpRequest<Buffer> request) {
        followed.computeIfPresent(request, (key, times) -> {
            if (times > 1) {
                return times - 1;
            }
            request.followRedirects(true);
            return null;
        });
    }

    private boolean hasCredentials(HttpRequest<Buffer> request) {
        return getCredentialHeaders().stream().anyMatch(request.headers()::contains);
    }

    /**
     * Follows the redirects of a request as Vert.x does, except for the credentials.
     */
    private Future<HttpResponse<Buffer>> follow(HttpRequest<Buffer> request, HttpResponse<Buffer> response, int redirects) {
        return (redirects > 0 ? redirect(request, response) : Optional.<HttpRequest<Buffer>>empty())
                .map(next -> next.send().compose(answer -> follow(next, answer, redirects - 1)))
                .orElseGet(() -> Future.succeededFuture(response));
    }

    private Optional<HttpRequest<Buffer>> redirect(HttpRequest<Buffer> request, HttpResponse<Buffer> response) {
        int code = response.statusCode();
        boolean reading = GET.equals(request.method()) || HEAD.equals(request.method());
        if (code != 303 && !(reading && code / 100 == 3)) {
            return Optional.empty();
        }
        // Of no other response, as java.net.URI refuses some URLs that Vert.x calls
        URI from = URI.create(url(request));
        return redirection(from, code, response.getHeader(HEADER_LOCATION)).map(to -> {
            HttpRequest<Buffer> next = newRequest(HEAD.equals(request.method()) ? HEAD : GET, to)
                    .followRedirects(false)
                    .proxy(request.proxy())
                    .connectTimeout(request.connectTimeout())
                    .idleTimeout(request.idleTimeout())
                    .timeout(request.timeout());
            next.headers()
                    .setAll(request.headers())
                    .remove(CONTENT_LENGTH)
                    .remove(TRANSFER_ENCODING);
            if (!keepsCredentials(from, to)) {
                getCredentialHeaders().forEach(next.headers()::remove);
            }
            return next;
        });
    }

    /**
     * Checks the response and throws an exception in case of unsuccessful call: a status code from 400 on, or the one of
     * a redirect nobody followed (301, 307 or 308).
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
                    text(response)
            );
        }
        return checkRedirect(request, response, Void.class);
    }

    private static HttpResponse<Buffer> checkRedirect(HttpRequest<Buffer> request, HttpResponse<Buffer> response, Class<?> type) {
        checkRedirect(request.method().name(), url(request), response.statusCode(), response.getHeader(HEADER_LOCATION), type);
        return response;
    }

    /**
     * Gives the body of a response in the charset it declares, where Vert.x reads each of them in UTF-8.
     */
    private static @Nullable String text(HttpResponse<Buffer> response) {
        Matcher charset = CHARSET.matcher(Objects.toString(response.getHeader(HEADER_CONTENT_TYPE), EMPTY));
        try {
            return response.bodyAsString(charset.find() ? charset.group(1) : UTF_8.name());
        } catch (IllegalArgumentException e) {
            // No charset has this name
            return response.bodyAsString();
        }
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
     * with. The requests under way fail, as any later one does. If another implementation uses the client too, some of
     * its requests under way only fail once it is closed as well.
     */
    @Override
    public void close() {
        client.close();
        // Vert.x forgets some of the requests it is sending, without telling them
        exchanges.forEach(exchange -> exchange.completeExceptionally(new HttpClosedException("Client closed")));
    }

}

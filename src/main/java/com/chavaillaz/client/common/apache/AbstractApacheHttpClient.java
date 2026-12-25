package com.chavaillaz.client.common.apache;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.hc.core5.http.ContentType.MULTIPART_FORM_DATA;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

import lombok.SneakyThrows;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.hc.client5.http.async.methods.SimpleHttpRequest;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.async.methods.SimpleRequestProducer;
import org.apache.hc.client5.http.async.methods.SimpleResponseConsumer;
import org.apache.hc.client5.http.cookie.BasicCookieStore;
import org.apache.hc.client5.http.cookie.CookieStore;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.cookie.BasicClientCookie;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.nio.AsyncRequestProducer;
import org.apache.hc.core5.http.nio.support.BasicRequestProducer;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Apache HTTP.
 */
public abstract class AbstractApacheHttpClient extends AbstractHttpClient implements AutoCloseable {

    protected final CloseableHttpAsyncClient client;

    private final Set<CompletableFuture<SimpleHttpResponse>> exchanges = ConcurrentHashMap.newKeySet();

    /**
     * Creates a new abstract client based on Apache HTTP client. One speaking HTTP/2 alone, which
     * {@code H2AsyncClientBuilder} gives, closes the connection its requests share once one fails or is given up.
     *
     * @param client         The Apache HTTP client to use
     * @param baseUrl        The base URL of service API
     * @param authentication The authentication information
     */
    protected AbstractApacheHttpClient(CloseableHttpAsyncClient client, String baseUrl, Authentication authentication) {
        super(baseUrl, authentication);
        this.client = client;
        this.client.start();
    }

    /**
     * Enriches a request builder based on the given URL and replaces the parameters in it by the given ones.
     *
     * @param builder    The request builder to use
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request builder having the URL and authentication set, and encoding the entries of a form in UTF-8
     */
    protected SimpleRequestBuilder requestBuilder(SimpleRequestBuilder builder, String url, Object... parameters) {
        builder.setUri(url(url, parameters))
                .setCharset(UTF_8)
                .setHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        getAuthentication().fillHeaders(builder::setHeader);
        return builder;
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param requestBuilder The request builder
     * @param returnType     The domain object type class
     * @param <T>            The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, Class<T> returnType) {
        return sendAsync(requestBuilder, objectMapper.constructType(returnType));
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param requestBuilder The request builder
     * @param returnType     The domain object type class
     * @param <T>            The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, JavaType returnType) {
        return read(sendAsyncBase(requestBuilder), response -> deserialize(response.getBodyText(), returnType));
    }

    /**
     * Sends a request and returns an input stream. The whole body is held in memory, however long it is.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the input stream, empty for a response without body
     */
    protected CompletableFuture<InputStream> sendAsync(SimpleRequestBuilder requestBuilder) {
        return read(sendAsyncBase(requestBuilder), response -> {
            // A response without content, such as a 204, has no body at all rather than an empty one
            byte[] body = response.getBodyBytes();
            return body != null ? new ByteArrayInputStream(body) : InputStream.nullInputStream();
        });
    }

    /**
     * Sends a request and returns the corresponding response.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the response
     */
    protected CompletableFuture<SimpleHttpResponse> sendAsyncBase(SimpleRequestBuilder requestBuilder) {
        SimpleHttpRequest request = requestBuilder.build();
        return execute(request, SimpleRequestProducer.create(request), new CompletableFuture<>());
    }

    private CompletableFuture<SimpleHttpResponse> execute(SimpleHttpRequest request, AsyncRequestProducer producer,
                                                          CompletableFuture<SimpleHttpResponse> exchange) {
        HttpContext context = createContext();
        exchanges.add(exchange);
        Future<SimpleHttpResponse> call = client.execute(producer, SimpleResponseConsumer.create(), context,
                new CompletableFutureCallback(request, exchange));
        exchange.whenComplete((response, failure) -> {
            exchanges.remove(exchange);
            // Given up by the caller or failed by a file, neither of which the client knows by itself
            if (failure != null && !call.isDone()) {
                call.cancel(true);
            }
        });
        return receive(exchange, request.getMethod(), url(request), response -> checkResponse(request, response));
    }

    private SimpleHttpResponse checkResponse(SimpleHttpRequest request, SimpleHttpResponse response) {
        if (response.getCode() >= 400) {
            throw responseException(
                    request.getMethod(),
                    url(request),
                    response.getCode(),
                    response.getBodyText()
            );
        }
        return response;
    }

    /**
     * Gives the whole URL of a request, whose {@code getRequestUri()} is the path alone.
     */
    private static String url(SimpleHttpRequest request) {
        try {
            return request.getUri().toString();
        } catch (URISyntaxException e) {
            // The client sends it all the same
            return e.getInput();
        }
    }

    /**
     * Sends a multipart request and returns a domain object. The files of
     * {@link ApacheHttpUtils#multipartWithFiles(File...)} are read while it is sent, any other part is held in memory.
     *
     * @param requestBuilder   The request builder
     * @param multipartBuilder The multipart builder
     * @param returnType       The domain object type class
     * @param <T>              The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    @SneakyThrows
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, MultipartEntityBuilder multipartBuilder, Class<T> returnType) {
        MultipartContent content = new MultipartContent();
        String boundary = RandomStringUtils.insecure().nextAlphanumeric(16);
        multipartBuilder.setBoundary(boundary);
        try (HttpEntity entity = multipartBuilder.build()) {
            entity.writeTo(content);
        }
        SimpleHttpRequest request = requestBuilder
                .setHeader(HEADER_CONTENT_TYPE, MULTIPART_FORM_DATA.getMimeType() + "; boundary=" + boundary)
                .build();
        CompletableFuture<SimpleHttpResponse> exchange = new CompletableFuture<>();
        AsyncRequestProducer producer = new BasicRequestProducer(request, new MultipartProducer(content, exchange));
        return read(execute(request, producer, exchange), response -> deserialize(response.getBodyText(), objectMapper.constructType(returnType)));
    }

    /**
     * Creates a local context for the query to be launched.
     * It names the authentication as its user, which keeps its connection for the query: over HTTP/2, the client shares
     * a connection between queries without user, and closes it for all of them once one fails.
     *
     * @return The corresponding context
     */
    protected HttpContext createContext() {
        HttpClientContext localContext = HttpClientContext.create();
        BasicCookieStore cookieStore = new BasicCookieStore();
        getAuthentication().fillCookies((key, value) -> addCookie(cookieStore, key, value));
        localContext.setCookieStore(cookieStore);
        localContext.setUserToken(getAuthentication());
        return localContext;
    }

    /**
     * Adds a cookie to the given store.
     *
     * @param store The cookie store
     * @param key   The cookie key
     * @param value The cookie value
     */
    protected void addCookie(CookieStore store, String key, String value) {
        BasicClientCookie cookie = new BasicClientCookie(key, value);
        cookie.setDomain(URI.create(getBaseUrl()).getHost());
        cookie.setPath("/");
        store.addCookie(cookie);
    }

    /**
     * Closes the Apache HTTP client, for everything else using it as well, waiting up to five seconds for its
     * connections to close. The requests under way that have not ended by then fail, as do those waiting for a
     * connection and any later one. If another implementation uses the client too, its requests waiting for a
     * connection only fail once it is closed as well.
     */
    @Override
    public void close() throws IOException {
        client.close();
        // The client forgets the requests waiting for a connection, without telling them
        exchanges.forEach(exchange -> exchange.completeExceptionally(new ConnectionClosedException("Client closed")));
    }

}

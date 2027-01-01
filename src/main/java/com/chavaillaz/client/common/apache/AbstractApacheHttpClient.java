package com.chavaillaz.client.common.apache;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static org.apache.commons.lang3.StringUtils.EMPTY;
import static org.apache.commons.lang3.StringUtils.substringBeforeLast;
import static org.apache.hc.core5.http.ContentType.MULTIPART_FORM_DATA;
import static org.apache.hc.core5.http.Method.CONNECT;
import static org.apache.hc.core5.http.Method.GET;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

import org.apache.commons.lang3.RandomStringUtils;
import org.apache.hc.client5.http.async.methods.SimpleHttpRequest;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.async.methods.SimpleRequestProducer;
import org.apache.hc.client5.http.async.methods.SimpleResponseConsumer;
import org.apache.hc.client5.http.cookie.BasicCookieStore;
import org.apache.hc.client5.http.cookie.Cookie;
import org.apache.hc.client5.http.cookie.CookieStore;
import org.apache.hc.client5.http.cookie.SetCookie;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.impl.cookie.BasicClientCookie;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.protocol.RedirectLocations;
import org.apache.hc.core5.http.ConnectionClosedException;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.MessageHeaders;
import org.apache.hc.core5.http.nio.AsyncRequestProducer;
import org.apache.hc.core5.http.nio.support.BasicRequestProducer;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.net.URIAuthority;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for Apache HTTP.
 */
@SuppressWarnings("exports")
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
     * The request is declared as JSON: replace its {@code Content-Type} for another body, such as a form.
     *
     * @param builder    The request builder to use
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request builder having the URL set, and the authentication if the URL is {@link #isTrusted trusted},
     * and encoding the entries of a form in UTF-8
     */
    protected SimpleRequestBuilder requestBuilder(SimpleRequestBuilder builder, String url, Object... parameters) {
        URI uri = url(url, parameters);
        builder.setUri(uri)
                .setCharset(UTF_8)
                .setHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        if (isTrusted(uri)) {
            fillHeaders(builder::setHeader);
        }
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
     * Sends a request and returns an object of a generic type, such as {@code new TypeReference<List<User>>() {}}.
     *
     * @param requestBuilder The request builder
     * @param returnType     The domain object type
     * @param <T>            The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, TypeReference<T> returnType) {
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
        SimpleHttpRequest request = requestBuilder.build();
        return read(sendAsyncBase(requestBuilder), response -> handleResponse(request, response, returnType));
    }

    /**
     * Sends a request and returns an input stream. The whole body is held in memory, however long it is.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the input stream, empty for a response without body
     */
    protected CompletableFuture<InputStream> sendAsync(SimpleRequestBuilder requestBuilder) {
        SimpleHttpRequest request = requestBuilder.build();
        return read(sendAsyncBase(requestBuilder), response -> {
            // A response without content, such as a 204, has no body at all rather than an empty one
            byte[] body = checkRedirect(request, response, InputStream.class).getBodyBytes();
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
        if (context instanceof QueryContext query) {
            // The client may tell of another request first: one changed by an interceptor, or redirected by a proxy
            query.credentials = credentials(request);
        }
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
        return checkRedirect(request, response, Void.class);
    }

    private static SimpleHttpResponse checkRedirect(SimpleHttpRequest request, SimpleHttpResponse response, Class<?> type) {
        checkRedirect(request.getMethod(), url(request), response.getCode(), getHeader(response, HEADER_LOCATION), type);
        return response;
    }

    private <T> @Nullable T handleResponse(SimpleHttpRequest request, SimpleHttpResponse response, JavaType type) {
        String body = checkRedirect(request, response, type.getRawClass()).getBodyText();
        return deserialize(request.getMethod(), url(request), body, type);
    }

    private static @Nullable String getHeader(MessageHeaders message, String name) {
        Header header = message.getFirstHeader(name);
        return header != null ? header.getValue() : null;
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
     * Gives the URL of a request, without its path if {@link URI} refuses it: where the request goes is enough to know
     * whether it has the credentials.
     */
    private static URI uri(HttpRequest request) {
        try {
            return request.getUri();
        } catch (URISyntaxException e) {
            return URI.create(substringBeforeLast(e.getInput(), request.getPath()));
        }
    }

    private SentCredentials credentials(HttpRequest request) {
        return new SentCredentials(uri(request), name -> getHeader(request, name));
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
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, MultipartEntityBuilder multipartBuilder, Class<T> returnType) {
        return sendAsync(requestBuilder, multipartBuilder, objectMapper.constructType(returnType));
    }

    /**
     * Sends a multipart request and returns an object of a generic type, such as
     * {@code new TypeReference<List<User>>() {}}. The files of {@link ApacheHttpUtils#multipartWithFiles(File...)} are
     * read while it is sent, any other part is held in memory.
     *
     * @param requestBuilder   The request builder
     * @param multipartBuilder The multipart builder
     * @param returnType       The domain object type
     * @param <T>              The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, MultipartEntityBuilder multipartBuilder, TypeReference<T> returnType) {
        return sendAsync(requestBuilder, multipartBuilder, objectMapper.constructType(returnType));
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
    protected <T> CompletableFuture<@Nullable T> sendAsync(SimpleRequestBuilder requestBuilder, MultipartEntityBuilder multipartBuilder, JavaType returnType) {
        MultipartContent content = new MultipartContent();
        String boundary = RandomStringUtils.insecure().nextAlphanumeric(16);
        multipartBuilder.setBoundary(boundary);
        SimpleHttpRequest request = requestBuilder
                .setHeader(HEADER_CONTENT_TYPE, MULTIPART_FORM_DATA.getMimeType() + "; boundary=" + boundary)
                .build();
        try (HttpEntity entity = multipartBuilder.build()) {
            entity.writeTo(content);
        } catch (IOException e) {
            return failedFuture(new RequestException(request.getMethod(), url(request), e));
        }
        CompletableFuture<SimpleHttpResponse> exchange = new CompletableFuture<>();
        AsyncRequestProducer producer = new BasicRequestProducer(request, new MultipartProducer(content, exchange));
        return read(execute(request, producer, exchange), response -> handleResponse(request, response, returnType));
    }

    /**
     * Creates a local context for the query to be launched, and for no other one. It has the cookies of the
     * authentication, which the client only finds there for a request to a URL that is {@link #isTrusted trusted}.
     * It names the authentication as its user, which keeps its connection for the query: over HTTP/2, the client shares
     * a connection between queries without user, and closes it for all of them once one fails.
     * An override starts from this context: with another one, a redirect to another service keeps the credentials.
     * To send a service its cookies back, it gives the context a cookie store it keeps for all queries, having added the
     * cookies of the authentication, if any, with {@link #addCookie}.
     *
     * @return The corresponding context
     */
    protected HttpContext createContext() {
        BasicCookieStore cookieStore = new BasicCookieStore();
        getAuthentication().fillCookies((key, value) -> addCookie(cookieStore, key, value));
        HttpClientContext localContext = new QueryContext(cookieStore.getCookies());
        localContext.setCookieStore(cookieStore);
        localContext.setUserToken(getAuthentication());
        return localContext;
    }

    /**
     * Adds a cookie to the given store, for the host of the service, whatever the port.
     *
     * @param store The cookie store
     * @param key   The cookie key
     * @param value The cookie value
     */
    protected void addCookie(CookieStore store, String key, String value) {
        BasicClientCookie cookie = new BasicClientCookie(key, value);
        // As a request has it, java.net.URI giving no host for a name such as my_service
        URIAuthority service = SimpleHttpRequest.create(GET, url(EMPTY)).getAuthority();
        if (service != null) {
            cookie.setDomain(service.getHostName());
        }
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

    /**
     * Context of a query, whose credentials only go to the service: the client finds the cookies of the authentication
     * there for a request that is trusted, and its redirects are without the credentials once one of them leaves it.
     */
    final class QueryContext extends HttpClientContext {

        private final List<Cookie> cookies;
        private @Nullable SentCredentials credentials;

        private QueryContext(List<Cookie> cookies) {
            this.cookies = cookies;
        }

        /**
         * Called by the client, from version 5.4 on, with each request it is about to send, before it looks for its
         * cookies, and once more before the headers go.
         */
        @Override
        public void setRequest(HttpRequest request) {
            // The one asking a proxy for a tunnel goes to that proxy, not to the service
            if (!CONNECT.isSame(request.getMethod())) {
                if (credentials == null) {
                    // The request of an implementation using the client itself
                    credentials = credentials(request);
                }
                // The second time, it is as the interceptors of the application leave it
                boolean first = request != getRequest();
                boolean kept = credentials.follow(first ? redirect() : null, name -> getHeader(request, name), request::setHeader, request::removeHeaders);
                if (first) {
                    fillCookies(request, kept && isTrusted(uri(request)));
                }
            }
            super.setRequest(request);
        }

        /**
         * Gives the URL the client was last redirected to, or {@code null} if it was not. It is not the one of the
         * request, in which an interceptor of the application may name another host.
         */
        private @Nullable URI redirect() {
            RedirectLocations locations = getRedirectLocations();
            return locations != null && locations.size() > 0 ? locations.get(locations.size() - 1) : null;
        }

        private void fillCookies(HttpRequest request, boolean trusted) {
            List<Cookie> received = getCookieStore().getCookies();
            // The ones the service replaced since are no longer there, nor are they in a store given by an override of createContext()
            cookies.retainAll(received);
            if (received.removeAll(cookies)) {
                BasicCookieStore store = new BasicCookieStore();
                if (trusted) {
                    cookies.forEach(cookie -> {
                        // Another host than the one of the base URL may be trusted
                        if (cookie instanceof SetCookie credential) {
                            credential.setDomain(request.getAuthority().getHostName());
                        }
                        store.addCookie(cookie);
                    });
                }
                received.forEach(store::addCookie);
                setCookieStore(store);
            }
        }

    }

}

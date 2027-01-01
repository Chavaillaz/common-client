package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.okhttp.OkHttpUtils.getBodyOrError;
import static org.apache.commons.lang3.StringUtils.EMPTY;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.concurrent.CompletableFuture;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.AbstractHttpClient;
import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for OkHttp.
 */
@SuppressWarnings("exports")
public abstract class AbstractOkHttpClient extends AbstractHttpClient implements AutoCloseable {

    public static final RequestBody EMPTY_BODY = RequestBody.create(EMPTY, null);
    public static final MediaType MEDIA_TYPE_JSON = MediaType.parse(HEADER_CONTENT_JSON);
    public static final MediaType MEDIA_TYPE_XML = MediaType.parse(HEADER_CONTENT_XML);

    protected final OkHttpClient client;

    /**
     * Creates a new abstract client based on OkHttp client. It uses one built from it, sharing its connections and its
     * threads, which leaves the credentials out of a redirect to another service.
     *
     * @param client         The OkHttp client to use
     * @param baseUrl        The base URL of service API
     * @param authentication The authentication information
     */
    @SuppressWarnings("this-escape")
    protected AbstractOkHttpClient(OkHttpClient client, String baseUrl, Authentication authentication) {
        super(baseUrl, authentication);
        OkHttpClient.Builder builder = client.newBuilder()
                // Added last, to see the URL and the headers the interceptors of the application chose
                .addInterceptor(chain -> chain.proceed(withCredentials(chain.request())));
        // Put first, for the interceptors of the application to have the last word
        builder.networkInterceptors().add(0, chain -> chain.proceed(redirected(chain.request())));
        this.client = builder.build();
    }

    private Request withCredentials(Request request) {
        SentCredentials credentials = new SentCredentials(uri(request), request::header);
        return request.newBuilder().tag(SentCredentials.class, credentials).build();
    }

    private Request redirected(Request request) {
        SentCredentials credentials = request.tag(SentCredentials.class);
        if (credentials == null) {
            // An authenticator of the application wrote the request anew
            return request;
        }
        Request.Builder builder = request.newBuilder();
        credentials.follow(uri(request), request::header, builder::header, builder::removeHeader);
        return builder.build();
    }

    /**
     * Gives the URL of a request without its fragment, which stays here and in which java.net.URI refuses some spaces.
     */
    private static URI uri(Request request) {
        return request.url().newBuilder().fragment(null).build().uri();
    }

    /**
     * Creates a request builder based on the given URL and replaces the parameters in it by the given ones.
     * The request is declared as JSON, unless its body has a type of its own.
     *
     * @param url        The URL with possible parameters in it (using braces)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The request builder having the URL set, and the authentication if the URL is {@link #isTrusted trusted}
     */
    protected Request.Builder requestBuilder(String url, Object... parameters) {
        URI uri = url(url, parameters);
        var requestBuilder = new Request.Builder()
                .url(uri.toString())
                .header(HEADER_CONTENT_TYPE, HEADER_CONTENT_JSON);
        if (isTrusted(uri)) {
            fillHeaders(requestBuilder::header);
            fillCookieHeader(requestBuilder::header);
        }
        return requestBuilder;
    }

    /**
     * Creates a request body with the given object serialized as JSON.
     *
     * @param object The object to serialize
     * @return The corresponding request body
     */
    protected RequestBody body(Object object) {
        return RequestBody.create(serialize(object), MEDIA_TYPE_JSON);
    }

    /**
     * Creates an empty request body.
     *
     * @return The corresponding request body
     */
    protected RequestBody body() {
        return EMPTY_BODY;
    }

    /**
     * Sends a request and returns a domain object.
     *
     * @param requestBuilder The request builder
     * @param returnType     The domain object type class
     * @param <T>            The domain object type
     * @return A {@link CompletableFuture} with the deserialized domain object
     */
    protected <T> CompletableFuture<@Nullable T> sendAsync(Request.Builder requestBuilder, Class<T> returnType) {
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
    protected <T> CompletableFuture<@Nullable T> sendAsync(Request.Builder requestBuilder, TypeReference<T> returnType) {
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
    protected <T> CompletableFuture<@Nullable T> sendAsync(Request.Builder requestBuilder, JavaType returnType) {
        // The tag has the callback receive the body as well, for the executor not to wait for the service
        return read(sendAsyncBase(requestBuilder.build().newBuilder().tag(JavaType.class, returnType)),
                response -> handleResponse(checkRedirect(response, returnType.getRawClass()), returnType));
    }

    /**
     * Sends a request and returns an input stream.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the input stream
     */
    protected CompletableFuture<InputStream> sendAsync(Request.Builder requestBuilder) {
        return read(sendAsyncBase(requestBuilder), response -> checkRedirect(response, InputStream.class).body().byteStream());
    }

    /**
     * Sends a request and returns the corresponding response, whose body is still to be received: reading it waits for
     * the service, and closing it releases the connection.
     *
     * @param requestBuilder The request builder
     * @return A {@link CompletableFuture} with the response
     */
    protected CompletableFuture<Response> sendAsyncBase(Request.Builder requestBuilder) {
        Request request = requestBuilder.build();
        CompletableFuture<Response> exchange = new CompletableFuture<>();
        Call call = client.newCall(request);
        call.enqueue(new CompletableFutureCallback(exchange));
        exchange.whenComplete((response, failure) -> {
            if (exchange.isCancelled()) {
                call.cancel();
            }
        });
        return receive(exchange, request.method(), url(request), response -> checkResponse(request, response));
    }

    private Response checkResponse(Request request, Response response) {
        if (response.code() >= 400) {
            throw responseException(
                    request.method(),
                    url(request),
                    response.code(),
                    getBodyOrError(response)
            );
        }
        return checkRedirect(response, Void.class);
    }

    private static Response checkRedirect(Response response, Class<?> type) {
        checkRedirect(response.request().method(), url(response.request()), response.code(), response.header(HEADER_LOCATION), type);
        return response;
    }

    private static String url(Request request) {
        return request.url().toString();
    }

    /**
     * Handles the response by converting it to the given type.
     *
     * @param response The HTTP response
     * @param type     The type in which convert the response body
     * @param <T>      The desired domain object type
     * @return The instance of the given type
     */
    protected <T> @Nullable T handleResponse(Response response, JavaType type) {
        // A response without content, such as a 204, has an empty body, from which nothing is deserialized
        try (ResponseBody body = response.body()) {
            return deserialize(response.request().method(), url(response.request()), body.string(), type);
        } catch (IOException e) {
            throw new RequestException(response.request().method(), url(response.request()), e);
        }
    }

    /**
     * Shuts down the executor of the OkHttp client and closes its connections, for everything else using them as well,
     * such as a client built from it. The requests under way go on, their connections closing once unused for some
     * minutes, but those waiting for one of them to end fail, as any later one does.
     */
    @Override
    public void close() {
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }

}

package com.chavaillaz.client.common;

import static com.chavaillaz.client.common.utility.Utils.getCookieHeader;
import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;
import static java.lang.String.CASE_INSENSITIVE_ORDER;
import static java.net.URLEncoder.encode;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Locale.ROOT;
import static java.util.regex.Matcher.quoteReplacement;
import static java.util.regex.Pattern.CASE_INSENSITIVE;
import static org.apache.commons.lang3.StringUtils.EMPTY;
import static org.apache.commons.lang3.StringUtils.containsAny;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.lowerCase;
import static org.apache.commons.lang3.StringUtils.removeStart;
import static org.apache.commons.lang3.StringUtils.stripEnd;
import static org.apache.commons.lang3.StringUtils.substringAfter;
import static org.apache.commons.lang3.StringUtils.substringAfterLast;
import static org.apache.commons.lang3.StringUtils.substringBeforeLast;
import static tools.jackson.databind.MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES;
import static tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.chavaillaz.client.common.exception.ClientException;
import com.chavaillaz.client.common.exception.DeserializationException;
import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.exception.SerializationException;
import com.chavaillaz.client.common.security.Authentication;

/**
 * Abstract class implementing common parts for all clients.
 */
@Slf4j
public abstract class AbstractHttpClient {

    public static final String HEADER_COOKIE = "Cookie";
    public static final String HEADER_LOCATION = "Location";
    public static final String HEADER_SET_COOKIE = "Set-Cookie";
    public static final String HEADER_AUTHORIZATION = "Authorization";
    public static final String HEADER_CONTENT_TYPE = "Content-Type";
    public static final String HEADER_CONTENT_JSON = "application/json";
    public static final String HEADER_CONTENT_XML = "application/xml";
    public static final String HEADER_CONTENT_FORM = "application/x-www-form-urlencoded";

    private static final Pattern FULL_URL = Pattern.compile("^https?://", CASE_INSENSITIVE);

    // A host is matched to be left as it is: the name of one outside ASCII is encoded in another way. The user name and
    // the password before it are left out: no HTTP client sends them, but every message naming the URL would show them.
    private static final Pattern HOST_OR_NOT_ASCII = Pattern.compile("(^[^/?#]*//)(?:[^/?#]*@)?([^/?#]*)|[^\\p{ASCII}]+");

    private static final Pattern NOT_ASCII = Pattern.compile("[^\\p{ASCII}]+");

    private static final Pattern PORT = Pattern.compile(":\\d+$");

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    // The number format changes nothing: a template used it to keep the grouping of the default locale out of a number
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\+?)(\\d+)(,number,#)?}");

    protected final Authentication authentication;
    protected final String baseUrl;

    private final Set<String> credentialHeaders = new ConcurrentSkipListSet<>(CASE_INSENSITIVE_ORDER);

    protected ObjectMapper objectMapper = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion
                    .withValueInclusion(NON_NULL)
                    .withContentInclusion(NON_NULL))
            .enable(ACCEPT_CASE_INSENSITIVE_PROPERTIES)
            .disable(WRITE_DATES_AS_TIMESTAMPS)
            .build();

    /**
     * Creates a new abstract client.
     *
     * @param baseUrl        The base URL of endpoints
     * @param authentication The authentication information
     */
    protected AbstractHttpClient(String baseUrl, Authentication authentication) {
        this.baseUrl = baseUrl;
        this.authentication = authentication;
        this.credentialHeaders.add(HEADER_AUTHORIZATION);
        this.credentialHeaders.add(HEADER_COOKIE);
    }

    /**
     * Gets the authentication, whose headers and cookies the requests to the service have.
     *
     * @return The authentication information
     */
    public Authentication getAuthentication() {
        return authentication;
    }

    /**
     * Gets the base URL as it was given, with the user name and the password it may have, which no request has.
     *
     * @return The base URL of endpoints
     */
    public String getBaseUrl() {
        return baseUrl;
    }

    /**
     * Gets the mapper writing the objects sent and reading the ones received, which an implementation can replace by
     * setting {@link #objectMapper}.
     *
     * @return The JSON mapper
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    /**
     * Gets the names of the headers having credentials, which a request redirected to another service goes on without:
     * {@code Authorization}, {@code Cookie} and those of the authentication. An implementation adds the name of any other
     * one its requests have.
     *
     * @return The names of the headers, whatever their case
     */
    protected Set<String> getCredentialHeaders() {
        return credentialHeaders;
    }

    /**
     * Creates a URL and replaces the parameters in it with the given method parameters.
     * A value is percent-encoded, to stay one segment of the path or one value of the query whatever it holds, unless
     * a plus sign precedes its index (like {+0}): it is then taken as it is, to give several segments of the path or a
     * value already encoded.
     * One slash joins the base URL and a path, whether one of them has it, both or none.
     * Text outside ASCII is encoded in UTF-8 wherever it is, but for the name of the host.
     * The user name and the password that a URL can have before its host are left out.
     * Note that by giving a full URL (starting with {@code http://} or {@code https://}) it will not add the base URL
     * to it.
     *
     * @param url        The URL with possible parameters in it (using braces like {0}, {1}, ...)
     * @param parameters The parameters value to replace in the URL (in the right order)
     * @return The final URL incorporating parameters values
     * @throws IllegalArgumentException If the URL is not valid, if a parameter is missing, or if a value of the path is
     *                                  {@code .} or {@code ..}, which lead to another path even when encoded
     */
    protected URI url(String url, Object... parameters) {
        String path = PLACEHOLDER.matcher(url).replaceAll(placeholder -> {
            int index = Integer.parseInt(placeholder.group(2));
            if (index >= parameters.length) {
                throw new IllegalArgumentException("No parameter for " + placeholder.group() + " in " + url);
            }
            String value = toText(parameters[index]);
            if (!placeholder.group(1).isEmpty()) {
                return quoteReplacement(value);
            }
            boolean inPath = url.lastIndexOf('?', placeholder.start()) < 0;
            if (inPath && (value.equals(".") || value.equals(".."))) {
                throw new IllegalArgumentException("Value " + value + " for " + placeholder.group() + " leads out of " + url);
            }
            // The encoding of a form, but for the space and the tilde
            return encode(value, UTF_8).replace("+", "%20").replace("%7E", "~");
        });
        String fullUrl = FULL_URL.matcher(url).find() ? path : join(this.baseUrl, path);
        return URI.create(HOST_OR_NOT_ASCII.matcher(fullUrl).replaceAll(text -> text.group(1) == null
                ? encode(text.group(), UTF_8)
                : quoteReplacement(text.group(1) + text.group(2))));
    }

    private static String join(String baseUrl, String path) {
        // No path starts there: what is given is nothing, a query, or the rest of the one the base URL has
        if (path.isEmpty() || path.startsWith("?") || baseUrl.contains("?")) {
            return baseUrl + path;
        }
        return stripEnd(baseUrl, "/") + (path.startsWith("/") ? path : "/" + path);
    }

    /**
     * Tells whether a request to the given URL has the credentials of the authentication. By default, only one to the
     * service does: the URL has the scheme, the host and the port of the base URL or, where the base URL has HTTP, its
     * host with HTTPS, whatever the port.
     * Override this method for a service having another address, such as the one it writes in the URLs it answers with.
     *
     * @param url The URL of the request
     * @return {@code true} if the request has the credentials, {@code false} if it goes without them
     */
    protected boolean isTrusted(URI url) {
        String origin = origin(url);
        String service = origin(url(EMPTY));
        return origin.equals(service)
                || origin.startsWith("https:") && service.startsWith("http:") && host(origin).equals(host(service));
    }

    /**
     * Tells whether a request keeps its credentials when it is redirected. By default, it does within the service, whose
     * URLs are {@link #isTrusted trusted}, and one sent elsewhere does within its scheme, host and port.
     *
     * @param from The URL redirected
     * @param to   The URL it is redirected to
     * @return {@code true} if the request keeps its credentials, {@code false} if it goes on without them
     */
    protected boolean keepsCredentials(URI from, URI to) {
        return isTrusted(from) ? isTrusted(to) : origin(from).equals(origin(to));
    }

    /**
     * Fills the headers of a request with the ones of the authentication, and adds their names to
     * {@link #getCredentialHeaders()}.
     *
     * @param setHeader The function setting a header of the request
     * @throws IllegalArgumentException If the HTTP client refuses a header, whose value the message does not show
     */
    protected void fillHeaders(BiConsumer<String, String> setHeader) {
        getAuthentication().fillHeaders((name, value) -> {
            credentialHeaders.add(name);
            setCredential(setHeader, name, value);
        });
    }

    /**
     * Fills the {@code Cookie} header of a request with the cookies of the authentication, if it has any.
     *
     * @param setHeader The function setting a header of the request
     * @throws IllegalArgumentException If the HTTP client refuses the header, whose value the message does not show
     */
    protected void fillCookieHeader(BiConsumer<String, String> setHeader) {
        getCookieHeader(getAuthentication()).ifPresent(value -> setCredential(setHeader, HEADER_COOKIE, value));
    }

    private static void setCredential(BiConsumer<String, String> setHeader, String name, String value) {
        try {
            setHeader.accept(name, value);
        } catch (IllegalArgumentException e) {
            // Without the exception of the HTTP client, whose message shows the value
            throw new IllegalArgumentException("The HTTP client refuses the header " + name + " of the authentication, "
                    + "for its name or for a character of its value, such as a line break");
        }
    }

    /**
     * Gives the URL a response redirects to.
     *
     * @param url      The URL redirected
     * @param code     The status code returned
     * @param location The {@code Location} returned, a whole URL or one relative to the URL redirected
     * @return The URL it is redirected to, or empty if the code is another one than 301, 302, 303, 307 and 308, or if
     * the location is missing, not valid, or not one of HTTP
     */
    protected static Optional<URI> redirection(URI url, int code, @Nullable String location) {
        try {
            return Optional.ofNullable(location)
                    .filter(text -> REDIRECTS.contains(code) && !text.isEmpty())
                    .map(text -> NOT_ASCII.matcher(text).replaceAll(part -> encode(decode(part.group()), UTF_8)))
                    // A query alone is for the whole path, where java.net.URI would leave out its last segment
                    .map(text -> url.resolve(text.startsWith("?") ? url.getRawPath() + text : text))
                    .filter(target -> FULL_URL.matcher(target.toString()).find());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Decodes a part of a header, which the HTTP client gives with each byte as a character: a service writes it in
     * UTF-8 or, if it is not valid there, in ISO-8859-1, whose characters are these ones.
     */
    private static String decode(String part) {
        byte[] bytes = part.getBytes(ISO_8859_1);
        String text = new String(bytes, UTF_8);
        return Arrays.equals(text.getBytes(UTF_8), bytes) ? text : part;
    }

    private static String origin(URI url) {
        // From the authority, as java.net.URI gives neither the host nor the port of a name such as my_service
        String authority = substringAfterLast("@" + url.getRawAuthority(), "@");
        if (!PORT.matcher(authority).find()) {
            authority = stripEnd(authority, ":") + ("https".equalsIgnoreCase(url.getScheme()) ? ":443" : ":80");
        }
        return lowerCase(url.getScheme() + "://" + authority, ROOT);
    }

    private static String host(String origin) {
        return substringBeforeLast(substringAfter(origin, "://"), ":");
    }

    private static String toText(Object value) {
        String text = String.valueOf(value);
        // A decimal is written in full, as a service may not read an exponent
        return value instanceof Number && containsAny(text, '.', 'E')
                ? new BigDecimal(text).stripTrailingZeros().toPlainString()
                : text;
    }

    /**
     * Deserializes a JSON content to the given type.
     *
     * @param content The object to deserialize
     * @param type    The object class type
     * @param <T>     The object type
     * @return The object instance of the given type, or {@code null} for a blank content or the {@link Void} type
     */
    public <T> @Nullable T deserialize(@Nullable String content, Class<T> type) {
        return deserialize(content, objectMapper.constructType(type));
    }

    /**
     * Deserializes a JSON content to the given type, such as {@code new TypeReference<List<User>>() {}}.
     *
     * @param content The object to deserialize
     * @param type    The object type
     * @param <T>     The object type
     * @return The object instance of the given type, or {@code null} for a blank content or the {@link Void} type
     */
    public <T> @Nullable T deserialize(@Nullable String content, TypeReference<T> type) {
        return deserialize(content, objectMapper.constructType(type));
    }

    /**
     * Deserializes a JSON content to the given type.
     *
     * @param content The object to deserialize
     * @param type    The object class type
     * @param <T>     The object type
     * @return The object instance of the given type, or {@code null} for a blank content or the {@link Void} type
     */
    public <T> @Nullable T deserialize(@Nullable String content, JavaType type) {
        // Jackson only skips a byte order mark when it reads bytes
        String json = removeStart(content, '\uFEFF');
        if (type.getRawClass() == Void.class || isBlank(json)) {
            return null;
        }

        try {
            log.trace("Response to deserialize: {}", content);
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new DeserializationException(content, type, e);
        }
    }

    /**
     * Deserializes the JSON content of a response to the given type, or fails with an exception naming the request.
     *
     * @param method  The request method
     * @param url     The request URL
     * @param content The object to deserialize
     * @param type    The object class type
     * @param <T>     The object type
     * @return The object instance of the given type, or {@code null} for a blank content or the {@link Void} type
     */
    protected <T> @Nullable T deserialize(String method, String url, @Nullable String content, JavaType type) {
        try {
            return deserialize(content, type);
        } catch (DeserializationException e) {
            throw named(method, url, e);
        }
    }

    /**
     * Gives the exception naming the request, or the same one if it is of an implementation, whose type callers expect.
     */
    private static DeserializationException named(String method, String url, DeserializationException exception) {
        return exception.getClass() == DeserializationException.class
                ? new DeserializationException(method, url, exception)
                : exception;
    }

    /**
     * Serializes an object to JSON.
     *
     * @param content The object to serialize
     * @return The corresponding JSON value
     */
    public String serialize(Object content) {
        try {
            String json = objectMapper.writeValueAsString(content);
            log.trace("Request serialized: {}", json);
            return json;
        } catch (Exception e) {
            throw new SerializationException(content, e);
        }
    }

    /**
     * Creates a new response exception, called in case the request didn't return a success code.
     * Override this method to parse the body returned in order to obtain an understandable error message.
     *
     * @param method The request method
     * @param url    The request URL
     * @param code   The status code returned
     * @param body   The content body
     * @return The response exception
     */
    public ResponseException responseException(String method, String url, int code, @Nullable String body) {
        return new ResponseException(method, url, code, body);
    }

    /**
     * Checks that a response is not a redirect nobody followed: what was asked for is then at another address.
     *
     * @param method   The request method
     * @param url      The request URL
     * @param code     The status code returned
     * @param location The {@code Location} returned, or {@code null} if there is none
     * @param type     The type of what was asked for. With {@link Void}, a 302 or a 303 is no failure: many services
     *                 answer so once they did what a request asks for.
     * @throws ResponseException If the response is such a redirect
     */
    protected static void checkRedirect(String method, String url, int code, @Nullable String location, Class<?> type) {
        boolean done = type == Void.class && (code == 302 || code == 303);
        if (REDIRECTS.contains(code) && !done) {
            throw new ResponseException(code, null, "Service responded with " + code + " for " + method + " " + url
                    + ": redirect to " + location + " not followed");
        }
    }

    /**
     * Gives the executor on which requests end: it deserializes their responses, and runs the continuations of the
     * futures returned. The HTTP client would receive no other response on a thread of its own meanwhile, not even one
     * that a continuation waits for.
     * Override this method to give another executor than the default one of {@link CompletableFuture}, in general the
     * common pool.
     *
     * @return The executor
     */
    protected Executor executor() {
        return new CompletableFuture<Void>().defaultExecutor();
    }

    /**
     * Gives the response of a request once checked, on {@link #executor()}, or fails with a {@link ClientException},
     * whatever the HTTP client fails with: a {@link RequestException} having it as cause, unless the check throws
     * another one. An {@link Error} and the cancellation of the exchange stay what they are.
     *
     * @param exchange The future response of the HTTP client, cancelled once the caller gives up the future returned
     * @param method   The request method
     * @param url      The request URL
     * @param check    The function giving the response back, or throwing the exception of an error response
     * @param <T>      The response type
     * @return A {@link CompletableFuture} with the response
     */
    protected <T> CompletableFuture<T> receive(CompletableFuture<T> exchange, String method, String url, UnaryOperator<T> check) {
        CompletableFuture<T> checked = exchange.whenCompleteAsync((response, failure) -> {
            // Nothing but leaving the thread of the HTTP client
        }, executor()).thenApply(check);
        return result(exchange, checked, failure -> failure(method, url, failure));
    }

    /**
     * Reads the response of a request, for a caller giving up the future returned to give up the request as well:
     * cancelling that future, limiting its time or completing it in any other way aborts the request, or closes its
     * response if it is already there. The future of {@link CompletableFuture#thenApply} would only give up itself.
     *
     * @param response The future response
     * @param reader   The function reading the response
     * @param <S>      The response type
     * @param <T>      The type of what is read
     * @return A {@link CompletableFuture} with what is read
     */
    protected static <S, T extends @Nullable Object> CompletableFuture<T> read(CompletableFuture<S> response, Function<S, T> reader) {
        return result(response, response.thenApply(reader), UnaryOperator.identity());
    }

    private static <S, T extends @Nullable Object> CompletableFuture<T> result(CompletableFuture<S> response, CompletableFuture<T> read,
                                                                               UnaryOperator<Throwable> failures) {
        // As with the JDK client itself, cancelling its future or any one derived from it aborts the request
        CompletableFuture<T> result = response.newIncompleteFuture();
        // Cancels nothing unless the caller ends the result before the response does
        result.whenComplete((value, failure) -> response.cancel(true));
        read.whenComplete((value, failure) -> {
            if (failure != null) {
                response.thenAccept(AbstractHttpClient::close);
                // With Java HTTP, cancelling a future derived from the result ends the response, then the result here
                result.completeExceptionally(failure.getCause() instanceof CancellationException cancellation ? cancellation : failures.apply(failure));
            } else if (!result.complete(value)) {
                close(value);
            }
        });
        return result;
    }

    /**
     * Closes a response nobody reads, as its body may keep a connection open.
     *
     * @param response The response, which may be {@code null}
     */
    protected static void close(@Nullable Object response) {
        // The response of the JDK client is not closeable itself
        Object content = response instanceof HttpResponse<?> answer ? answer.body() : response;
        if (content instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.debug("Closing {} failed", content, e);
            }
        }
    }

    private static Throwable failure(String method, String url, Throwable failure) {
        if (failure instanceof CompletionException && failure.getCause() != null) {
            return failure(method, url, failure.getCause());
        }
        if (failure instanceof DeserializationException unreadable) {
            // The body of an error, which an override of responseException reads
            return named(method, url, unreadable);
        }
        return failure instanceof ClientException || failure instanceof Error
                ? failure
                : new RequestException(method, url, failure);
    }

    /**
     * The credentials in the headers of a request, for a client following the redirects itself: once one of them leads
     * where the request does not {@link #keepsCredentials keep them}, it goes on without them up to its end.
     */
    protected final class SentCredentials {

        // The values each header was sent with, and null for a request sent without it
        private final Map<String, List<@Nullable String>> headers = new HashMap<>();
        private URI url;
        private boolean kept = true;

        /**
         * Takes note of the credentials of a request.
         *
         * @param url    The URL of the request
         * @param header The function giving the value of one of its headers, {@code null} if the request does not have it
         */
        public SentCredentials(URI url, UnaryOperator<@Nullable String> header) {
            this.url = url;
            for (String name : credentialHeaders) {
                String value = header.apply(name);
                if (value != null) {
                    headers.put(name, new ArrayList<>(List.of(value)));
                }
            }
        }

        /**
         * Corrects the credentials of a request about to be sent: it gets back the ones the client took from it, if the
         * request before had them or, once it goes elsewhere, loses the ones the service has got. Any other one stays,
         * as the client has it for where the request goes.
         *
         * @param next   The URL of the request about to be sent, the same as before if the client repeats it, or
         *               {@code null} if the client took none of them from it, as it only does once redirected
         * @param header The function giving the value of one of its headers, {@code null} if the request does not have it
         * @param set    The function setting one of its headers
         * @param remove The function removing one of its headers
         * @return {@code true} if the request keeps the credentials, {@code false} if it goes without them
         */
        public boolean follow(@Nullable URI next, UnaryOperator<@Nullable String> header, BiConsumer<String, String> set, Consumer<String> remove) {
            if (next != null) {
                kept = kept && keepsCredentials(url, next);
                url = next;
            }
            headers.forEach((name, values) -> {
                String current = header.apply(name);
                String before = values.get(values.size() - 1);
                if (!kept && values.contains(current)) {
                    remove.accept(name);
                } else if (kept && next != null && current == null && before != null) {
                    set.accept(name, before);
                } else if (kept) {
                    values.add(current);
                }
            });
            return kept;
        }

    }

}

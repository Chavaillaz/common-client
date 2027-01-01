package com.chavaillaz.client.common;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static java.util.function.UnaryOperator.identity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JavaType;

import com.chavaillaz.client.common.exception.ClientException;
import com.chavaillaz.client.common.exception.DeserializationException;
import com.chavaillaz.client.common.exception.RequestException;
import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.exception.SerializationException;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.security.AnonymousAuthentication;
import com.chavaillaz.client.common.security.TokenAuthentication;

@DisplayName("AbstractHttpClient")
class AbstractHttpClientTest {

    private final AbstractHttpClient client = newClient("http://localhost:8080");

    @Test
    @DisplayName("Prefixes a path with the base URL, replacing its placeholders with the parameters")
    void testUrlOfPath() {
        assertThat(client.url("/users/{0}/groups/{1}", "chuck", 7))
                .hasToString("http://localhost:8080/users/chuck/groups/7");
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost, users/chuck, http://localhost/users/chuck",
            "http://localhost:8080, users/chuck, http://localhost:8080/users/chuck",
            "http://localhost:8080/, /users/chuck, http://localhost:8080/users/chuck",
            "http://localhost:8080/api, users/chuck, http://localhost:8080/api/users/chuck",
            "http://localhost:8080/api, /users/chuck, http://localhost:8080/api/users/chuck",
            "http://localhost:8080/api/, users/chuck, http://localhost:8080/api/users/chuck",
            "http://localhost:8080/api//, /users/chuck, http://localhost:8080/api/users/chuck"
    })
    @DisplayName("Joins the base URL and a path by one slash, whether one of them has it, both or none")
    void testUrlJoinedByOneSlash(String baseUrl, String path, String url) {
        assertThat(newClient(baseUrl).url(path)).hasToString(url);
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost:8080/api, '', http://localhost:8080/api",
            "http://localhost:8080/api/, '', http://localhost:8080/api/",
            "http://localhost:8080/api, ?page=2, http://localhost:8080/api?page=2",
            "http://localhost:8080/api?key=1, &page=2, http://localhost:8080/api?key=1&page=2",
            "http://localhost:8080/api, /files//report, http://localhost:8080/api/files//report"
    })
    @DisplayName("Adds no slash where no path starts, and keeps the ones inside a path")
    void testUrlWithoutPath(String baseUrl, String path, String url) {
        assertThat(newClient(baseUrl).url(path)).hasToString(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://other.host/users/{0}", "HTTP://other.host:8080/users/{0}"})
    @DisplayName("Keeps a URL with a scheme as it is, but for its placeholders")
    void testUrlWithScheme(String url) {
        assertThat(client.url(url, "chuck"))
                .hasToString(url.replace("{0}", "chuck"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http-hooks/{0}", "https/{0}", "httpd:8080/{0}"})
    @DisplayName("Prefixes a path which only starts like a scheme with the base URL")
    void testUrlOfPathLikeScheme(String path) {
        assertThat(client.url(path, 7))
                .hasToString("http://localhost:8080/" + path.replace("{0}", "7"));
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost:8080, /cafés?city=Zürich, http://localhost:8080/caf%C3%A9s?city=Z%C3%BCrich",
            "http://localhost:8080/日本, /😀, http://localhost:8080/%E6%97%A5%E6%9C%AC/%F0%9F%98%80",
            "http://localhost:8080/, https://other.host/50%25/été, https://other.host/50%25/%C3%A9t%C3%A9",
            "http://localhost:8080/, /Zoe\u0308, http://localhost:8080/Zoe%CC%88",
            "http://bücher.example/é, /à, http://bücher.example/%C3%A9/%C3%A0"
    })
    @DisplayName("Encodes in UTF-8 what the base URL and a path have outside ASCII, but for the name of a host")
    void testUrlOutsideAscii(String baseUrl, String path, String url) {
        assertThat(newClient(baseUrl).url(path)).hasToString(url);
    }

    @ParameterizedTest
    @CsvSource({
            "http://chuck:p@ss@localhost:8080/api, /users, http://localhost:8080/api/users",
            "http://localhost:8080, HTTPS://chuck@other.host/users?mail=chuck@other.host, HTTPS://other.host/users?mail=chuck@other.host",
            "http://localhost:8080, /users/@chuck, http://localhost:8080/users/@chuck"
    })
    @DisplayName("Leaves out the user name and the password of a URL, which the messages would show")
    void testUrlWithUserName(String baseUrl, String path, String url) {
        assertThat(newClient(baseUrl).url(path)).hasToString(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            " http://chuck:password@localhost",
            "\uFEFFhttp://chuck:password@localhost",
            "http://chuck:password@local host"
    })
    @DisplayName("Does not show the password of a URL that is not valid")
    void testInvalidUrlWithPassword(String baseUrl) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> newClient(baseUrl).url("/users"))
                .withMessageNotContaining("password");
    }

    @ParameterizedTest
    @CsvSource({
            "http://service.corp, http://service.corp/users",
            "http://service.corp, HTTP://Service.Corp:80/users",
            "http://service.corp:80/api, http://service.corp/users",
            "https://service.corp/api, https://service.corp:443/users",
            "http://service.corp:8080, http://user:password@service.corp:8080/users",
            "http://user@service.corp, http://service.corp:/users",
            "http://my_service:8080, http://my_service:8080/users",
            "http://my_service, http://user@my_service:80/users",
            "http://[::1]:8080, http://[::1]:8080/users",
            "https://[::1], https://[::1]:443/users",
            "http://service.corp, https://service.corp/users",
            "http://service.corp:8080, https://service.corp:8443/users",
            "http://my_service:8080, https://my_service/users",
            "http://[::1]:8080, https://[::1]:8443/users"
    })
    @DisplayName("Trusts the URL having the scheme, the host and the port of the service, or its host over HTTPS")
    void testTrustedUrl(String baseUrl, URI url) {
        assertThat(newClient(baseUrl).isTrusted(url)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "http://service.corp, http://other.corp/users",
            "http://service.corp, http://service.corp.other/users",
            "http://service.corp, http://service.corp@other.corp/users",
            "http://service.corp, http://service.corp:80@other.corp/users",
            "http://service.corp, http://service.corp:8080/users",
            "http://service.corp:8080, http://service.corp/users",
            "http://service.corp, https://other.corp/users",
            "https://service.corp, http://service.corp/users",
            "https://service.corp, https://service.corp:8443/users",
            "http://my_service, http://your_service/users",
            "http://my_service:8080, http://my_service:8081/users",
            "http://my_service, https://your_service/users",
            "http://[::1]:8080, http://[::1]:8081/users",
            "http://[::1]:8080, http://[::2]:8080/users",
            "http://service.corp, /users"
    })
    @DisplayName("Trusts no URL of another scheme, host or port")
    void testUntrustedUrl(String baseUrl, URI url) {
        assertThat(newClient(baseUrl).isTrusted(url)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "http://service/users/1?all=true, 301, /people/1, http://service/people/1",
            "http://service/users/1?all=true, 302, 2, http://service/users/2",
            "http://service/users/1?all=true, 303, ?page=2, http://service/users/1?page=2",
            "http://service/users/1, 307, //other/users, http://other/users",
            "http://service/users/1, 308, HTTPS://other/users?path=%2F, HTTPS://other/users?path=%2F",
            "http://my_service:8080/users, 302, /people, http://my_service:8080/people",
            "http://service, 302, users, http://service/users"
    })
    @DisplayName("Finds the address of a redirect, whole or relative to the URL redirected")
    void testRedirection(URI url, int code, String location, URI expected) {
        assertThat(AbstractHttpClient.redirection(url, code, location)).contains(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTF-8", "ISO-8859-1"})
    @DisplayName("Finds the address of a redirect in either charset, which the HTTP client gives byte by byte")
    void testRedirectionOutsideAscii(Charset charset) {
        String location = new String("/été?city=Zürich".getBytes(charset), ISO_8859_1);

        assertThat(AbstractHttpClient.redirection(URI.create("http://service/users/1"), 302, location))
                .contains(URI.create("http://service/%C3%A9t%C3%A9?city=Z%C3%BCrich"));
    }

    @ParameterizedTest
    @CsvSource({"302,", "302, ''", "302, mailto:chuck@service", "302, ftp://service/users", "302, http://[service", "302, /all users", "300, /users", "304, /users"})
    @DisplayName("Finds no address in a response that redirects to none, or to none of HTTP")
    void testNoRedirection(int code, @Nullable String location) {
        assertThat(AbstractHttpClient.redirection(URI.create("http://service/users/1"), code, location)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"en-US", "de-CH", "fr-CH", "ar-EG"})
    @DisplayName("Writes a number with its digits alone, whatever the default locale")
    void testUrlOfNumber(String languageTag) {
        Locale defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag(languageTag));
        try {
            assertThat(client.url("/users?startAt={0}&maxResults={1,number,#}", 1000, 5000L))
                    .hasToString("http://localhost:8080/users?startAt=1000&maxResults=5000");
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Test
    @DisplayName("Writes a decimal in full, without exponent")
    void testUrlOfDecimal() {
        assertThat(client.url("/places?lat={0}&lon={1}&radius={2}&limit={3}", 46.8064123, 0.00001f, 1.5e10, new BigDecimal("1E+3")))
                .hasToString("http://localhost:8080/places?lat=46.8064123&lon=0.00001&radius=15000000000&limit=1000");
    }

    @ParameterizedTest
    @CsvSource({
            "John Doe, John%20Doe",
            "x&role=admin, x%26role%3Dadmin",
            "a/../../admin, a%2F..%2F..%2Fadmin",
            "C#, C%23",
            "50%, 50%25",
            "1+1, 1%2B1",
            "Zoë 日本, Zo%C3%AB%20%E6%97%A5%E6%9C%AC",
            "~a_b-c.d, ~a_b-c.d"
    })
    @DisplayName("Encodes a value, which stays one segment of the path and one value of the query whatever it holds")
    void testUrlOfEncodedValue(String value, String encoded) {
        assertThat(client.url("/users/{0}/avatar?name={0}", value))
                .hasToString("http://localhost:8080/users/" + encoded + "/avatar?name=" + encoded);
    }

    @ParameterizedTest
    @ValueSource(strings = {".", ".."})
    @DisplayName("Refuses a value leading to another path, which encoding it would not prevent, but in the query")
    void testUrlOfDots(String value) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> client.url("/users/{0}", value))
                .withMessage("Value " + value + " for {0} leads out of /users/{0}");
        assertThat(client.url("/files?folder={0}", value))
                .hasToString("http://localhost:8080/files?folder=" + value);
    }

    @Test
    @DisplayName("Takes a value as it is when its placeholder asks for it")
    void testUrlOfValueAsItIs() {
        assertThat(client.url("/files/{+0}?{+1}", "folder/$1/a%20file.txt", "version=2&raw=true"))
                .hasToString("http://localhost:8080/files/folder/$1/a%20file.txt?version=2&raw=true");
    }

    @Test
    @DisplayName("Keeps the apostrophes of a URL, replacing the placeholders between and after them")
    void testUrlWithApostrophe() {
        assertThat(client.url("/users?filter=name='{0}'&startAt={1}", "chuck", 7))
                .hasToString("http://localhost:8080/users?filter=name='chuck'&startAt=7");
    }

    @Test
    @DisplayName("Refuses a placeholder without parameter, naming it")
    void testUrlWithoutParameter() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> client.url("/users/{0}/groups/{1}", "chuck"))
                .withMessage("No parameter for {1} in /users/{0}/groups/{1}");
    }

    @Test
    @DisplayName("Names the header of the authentication which the HTTP client refuses, without showing its value")
    void testRefusedHeader() {
        AbstractHttpClient client = new AbstractHttpClient("http://localhost:8080", new TokenAuthentication("Token")) {
            // Nothing more than what every client has
        };

        assertThatIllegalArgumentException()
                .isThrownBy(() -> client.fillHeaders((name, value) -> {
                    throw new IllegalArgumentException("Invalid value: " + value);
                }))
                .withMessageContaining("Authorization")
                .withMessageNotContaining("Token")
                .withNoCause();
    }

    @Test
    @DisplayName("Deserializes a collection of the types given")
    void testDeserializeCollection() {
        List<User> users = client.deserialize(
                "[{\"username\": \"First\"}, {\"username\": \"Second\"}]", new TypeReference<>() {});

        assertThat(users)
                .extracting(User::getUsername)
                .containsExactly("First", "Second");
    }

    @Test
    @DisplayName("Fails to deserialize a collection from another content, naming the type of its elements")
    void testDeserializeCollectionFailure() {
        assertThatExceptionOfType(DeserializationException.class)
                .isThrownBy(() -> client.deserialize("{\"username\": \"First\"}", new TypeReference<List<User>>() {}))
                .withMessageContaining("User");
    }

    @Test
    @DisplayName("Deserializes a map of the types given")
    void testDeserializeMap() {
        Map<String, User> users = client.deserialize(
                "{\"first\": {\"username\": \"First\"}}", new TypeReference<>() {});

        assertThat(users).containsOnlyKeys("first");
        assertThat(users.get("first"))
                .extracting(User::getUsername)
                .isEqualTo("First");
    }

    @Test
    @DisplayName("Fails to deserialize a map from another content, naming the type of its values")
    void testDeserializeMapFailure() {
        assertThatExceptionOfType(DeserializationException.class)
                .isThrownBy(() -> client.deserialize("[]", new TypeReference<Map<String, User>>() {}))
                .withMessageContaining("User");
    }

    @Test
    @DisplayName("Keeps the exception of an implementation having its own way to deserialize")
    void testDeserializeFailureOfImplementation() {
        JavaType type = client.getObjectMapper().constructType(User.class);
        DeserializationException failure = new DeserializationException("Content", type, new Exception("Root")) {};
        AbstractHttpClient implementation = new AbstractHttpClient("http://service", new AnonymousAuthentication()) {

            @Override
            public <T> T deserialize(@Nullable String content, JavaType type) {
                throw failure;
            }

        };

        assertThatExceptionOfType(DeserializationException.class)
                .isThrownBy(() -> implementation.deserialize("GET", "http://service/user", "Content", type))
                .isSameAs(failure);
    }

    @Test
    @DisplayName("Deserializes an object, whatever the case of its properties")
    void testDeserialize() {
        assertThat(client.deserialize("{\"USERNAME\": \"Chuck\"}", User.class))
                .extracting(User::getUsername)
                .isEqualTo("Chuck");
    }

    @Test
    @DisplayName("Deserializes nothing from a blank content, nor as Void")
    void testDeserializeNothing() {
        assertThat(client.deserialize(null, User.class)).isNull();
        assertThat(client.deserialize(" ", User.class)).isNull();
        assertThat(client.deserialize("{}", Void.class)).isNull();
    }

    @Test
    @DisplayName("Deserializes a content after the byte order mark it starts with")
    void testDeserializeWithByteOrderMark() {
        assertThat(client.deserialize("\uFEFF{\"username\": \"Chuck\"}", User.class))
                .extracting(User::getUsername)
                .isEqualTo("Chuck");
        assertThat(client.deserialize("\uFEFF", User.class)).isNull();
    }

    @Test
    @DisplayName("Fails to deserialize an invalid content, naming it")
    void testDeserializeFailure() {
        assertThatExceptionOfType(DeserializationException.class)
                .isThrownBy(() -> client.deserialize("{invalid", User.class))
                .withMessageContaining("{invalid");
    }

    @Test
    @DisplayName("Serializes an object as JSON, leaving its null properties out")
    void testSerialize() {
        User user = new User();
        assertThat(client.serialize(user)).isEqualTo("{}");

        user.setUsername("Chuck");
        assertThat(client.serialize(user)).isEqualTo("{\"username\":\"Chuck\"}");
    }

    @Test
    @DisplayName("Fails to serialize an object Jackson cannot write, naming its class")
    void testSerializeFailure() {
        assertThatExceptionOfType(SerializationException.class)
                .isThrownBy(() -> client.serialize(new SelfReference()))
                .withMessageContaining("SelfReference");
    }

    @Test
    @DisplayName("Fails to serialize an object holding itself, whose text has no end")
    void testSerializeObjectHoldingItself() {
        Group group = new Group(new ArrayList<>());
        group.members().add(group);

        assertThatExceptionOfType(SerializationException.class).isThrownBy(() -> client.serialize(group));
    }

    @Test
    @DisplayName("Creates the exception of an error response, naming the request")
    void testResponseException() {
        assertThat(client.responseException("GET", "http://localhost:8080/user", 404, "Not Found"))
                .hasMessage("Service responded with 404: Not Found for GET http://localhost:8080/user")
                .extracting(ResponseException::getStatusCode, ResponseException::getBody)
                .containsExactly(404, "Not Found");
    }

    @Test
    @DisplayName("Ends a request on the executor, whichever thread the HTTP client answers on")
    void testReceiveOnExecutor() {
        Queue<Runnable> tasks = new ArrayDeque<>();
        AbstractHttpClient client = newClient(tasks::add);
        CompletableFuture<String> answered = new CompletableFuture<>();
        CompletableFuture<String> failed = new CompletableFuture<>();
        List<CompletableFuture<String>> responses = Stream.of(answered, failed)
                .map(exchange -> client.receive(exchange, "GET", "http://localhost:8080/user", identity()))
                .toList();

        answered.complete("Answer");
        failed.completeExceptionally(new IOException("Connection reset"));
        assertThat(responses).noneMatch(CompletableFuture::isDone);

        tasks.forEach(Runnable::run);
        assertThat(responses).allMatch(CompletableFuture::isDone);
    }

    @Test
    @DisplayName("Fails a request the executor refuses to end")
    void testReceiveWithoutExecutor() {
        AbstractHttpClient client = newClient(task -> {
            throw new RejectedExecutionException();
        });

        assertThat(client.receive(completedFuture("Answer"), "GET", "http://localhost:8080/user", identity()))
                .failsWithin(Duration.ZERO)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(RequestException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("waysToGiveUp")
    @DisplayName("Gives up the exchange once the caller gives up what is read from its response")
    void testGivenUpExchange(Consumer<CompletableFuture<String>> caller) {
        CompletableFuture<String> exchange = new CompletableFuture<>();
        CompletableFuture<String> response = client.receive(exchange, "GET", "http://localhost:8080/user", identity());

        caller.accept(AbstractHttpClient.read(response, identity()));

        assertThat(exchange).isCancelled();
    }

    static Stream<Named<Consumer<CompletableFuture<String>>>> waysToGiveUp() {
        return Stream.of(
                Named.of("cancel", future -> future.cancel(false)),
                Named.of("orTimeout", future -> future.completeExceptionally(new TimeoutException())),
                Named.of("completeOnTimeout", future -> future.complete("Default")));
    }

    @Test
    @DisplayName("Closes the response of a request given up before the executor ends it")
    void testGivenUpResponse() {
        Queue<Runnable> tasks = new ArrayDeque<>();
        AtomicBoolean closed = new AtomicBoolean();
        CompletableFuture<Closeable> exchange = new CompletableFuture<>();
        CompletableFuture<Closeable> response = newClient(tasks::add).receive(exchange, "GET", "http://localhost:8080/user", identity());

        exchange.complete(() -> closed.set(true));
        response.cancel(false);
        tasks.forEach(Runnable::run);

        assertThat(closed).isTrue();
    }

    @Test
    @DisplayName("Closes the response that cannot be read")
    void testUnreadableResponse() {
        AtomicBoolean closed = new AtomicBoolean();
        CompletableFuture<Closeable> response = completedFuture(() -> closed.set(true));

        assertThat(AbstractHttpClient.read(response, content -> Objects.requireNonNull(null))).isCompletedExceptionally();
        assertThat(closed).isTrue();
    }

    private static AbstractHttpClient newClient(String baseUrl) {
        return new AbstractHttpClient(baseUrl, new AnonymousAuthentication()) {
            // Nothing more than what every client has
        };
    }

    private static AbstractHttpClient newClient(Executor executor) {
        return new AbstractHttpClient("http://localhost:8080", new AnonymousAuthentication()) {

            @Override
            protected Executor executor() {
                return executor;
            }

        };
    }

    @Test
    @DisplayName("Fails with the exception of the HTTP client as cause of one naming the request")
    void testReceiveFailure() {
        Exception failure = new IOException("Connection reset");

        assertThat(client.receive(failedFuture(failure), "GET", "http://localhost:8080/user", identity()))
                .failsWithin(Duration.ofSeconds(30))
                .withThrowableOfType(ExecutionException.class)
                .havingCause()
                .isInstanceOf(RequestException.class)
                .withMessage("Request GET http://localhost:8080/user failed")
                .withCause(failure);
    }

    @ParameterizedTest
    @MethodSource("failuresToKeep")
    @DisplayName("Fails with a client exception, an error or a cancellation as it is")
    void testReceiveFailureToKeep(Throwable failure) {
        CompletableFuture<?> response = client.receive(failedFuture(failure), "GET", "http://localhost:8080/user", identity());

        assertThat(response.handle((received, thrown) -> thrown))
                .succeedsWithin(Duration.ofSeconds(30))
                .isSameAs(failure);
    }

    static Stream<Throwable> failuresToKeep() {
        return Stream.of(new ClientException("Unreadable"), new OutOfMemoryError(), new CancellationException());
    }

    /**
     * An object whose property is the object itself, which Jackson refuses to write rather than recursing forever.
     */
    private static class SelfReference {

        public SelfReference getSelf() {
            return this;
        }

    }

    private record Group(List<Object> members) {

    }

}

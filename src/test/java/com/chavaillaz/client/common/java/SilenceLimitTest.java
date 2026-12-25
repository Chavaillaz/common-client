package com.chavaillaz.client.common.java;

import static java.net.http.HttpClient.Version.HTTP_2;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpResponse.BodySubscribers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeoutException;

import io.vertx.core.Vertx;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plays the service on a socket, and the time on timers which only fail when a test says so.
 */
@DisplayName("SilenceLimit")
class SilenceLimitTest {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final String HEADERS = "HTTP/1.1 200 OK\r\nContent-Length: %s\r\n\r\n";

    private final HttpClient client = HttpClient.newHttpClient();
    private final BlockingQueue<Timer> timers = new LinkedBlockingQueue<>();
    private Executor executor = ForkJoinPool.commonPool();
    private ServerSocket service;

    @BeforeEach
    void startService() throws IOException {
        service = new ServerSocket(0);
        service.setSoTimeout((int) PATIENCE.toMillis());
    }

    @AfterEach
    void stopService() throws IOException {
        service.close();
    }

    @Test
    @DisplayName("Counts anew for the response and for each part of its body")
    void testDownload() throws Exception {
        CompletableFuture<HttpResponse<String>> response = send(client, request(), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            Timer timer = timers.take();
            assertThat(timer.limit).hasSeconds(31);
            for (String part : List.of(HEADERS.formatted(3), "a", "b", "c")) {
                write(connection, part);
                assertThat(timer).succeedsWithin(PATIENCE);
                timer = timers.take();
                assertThat(timer.limit).hasSeconds(30);
            }
            assertThat(timer).succeedsWithin(PATIENCE);
        }

        assertThat(response).succeedsWithin(PATIENCE)
                .extracting(HttpResponse::body)
                .isEqualTo("abc");
        assertThat(timers).isEmpty();
    }

    @Test
    @DisplayName("Counts anew for each part of the body sent, then for the response")
    void testUpload() throws Exception {
        BodyPublisher body = BodyPublishers.ofByteArrays(List.of("a".getBytes(), "b".getBytes()));
        CompletableFuture<HttpResponse<String>> response =
                send(client, request().POST(BodyPublishers.fromPublisher(body, 2)), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            for (String event : List.of("start", "a", "b")) {
                assertThat(timers.take()).as(event).succeedsWithin(PATIENCE);
            }
            Timer end = timers.take();
            assertThat(end).isNotDone();
            write(connection, HEADERS.formatted(0));

            assertThat(response).succeedsWithin(PATIENCE);
            assertThat(end).isDone();
        }
    }

    @Test
    @DisplayName("Does not count while the source of a body of unknown length gives it")
    void testUploadFromSlowSource() throws Exception {
        PipedOutputStream source = new PipedOutputStream();
        InputStream body = new PipedInputStream(source);
        CompletableFuture<HttpResponse<String>> response =
                send(client, request().POST(BodyPublishers.ofInputStream(() -> body)), BodyHandlers.ofString());
        assertThat(timers.take()).succeedsWithin(PATIENCE);
        source.write('a');
        assertThat(timers).isEmpty();
        source.close();

        Timer end = timers.take();
        try (Socket connection = accept()) {
            assertThat(end).isNotDone();
            write(connection, HEADERS.formatted(0));

            assertThat(response).succeedsWithin(PATIENCE);
        }
    }

    @Test
    @DisplayName("Sends a long body, or one of unknown length, over HTTP/1.1 unless the request asks for a version")
    void testUploadProtocol() throws Exception {
        List<Boolean> upgrades = new ArrayList<>();
        for (HttpRequest.Builder request : List.of(
                request().POST(BodyPublishers.ofByteArray(new byte[65_535])),
                request().POST(BodyPublishers.ofByteArray(new byte[65_536])),
                request().POST(BodyPublishers.ofInputStream(InputStream::nullInputStream)),
                request().POST(BodyPublishers.ofInputStream(InputStream::nullInputStream)).version(HTTP_2))) {
            send(client, request, BodyHandlers.ofString());
            try (Socket connection = service.accept()) {
                upgrades.add(readHeaders(connection).contains("Upgrade: h2c"));
            }
        }

        assertThat(upgrades).containsExactly(true, false, false, true);
    }

    @Test
    @DisplayName("Does not count while nobody reads a stream")
    void testUnreadStream() throws Exception {
        CompletableFuture<HttpResponse<InputStream>> response = send(client, request(), BodyHandlers.ofInputStream());
        try (Socket connection = accept()) {
            write(connection, HEADERS.formatted(2));
            assertThat(timers.take()).succeedsWithin(PATIENCE);
            Timer first = timers.take();
            write(connection, "a");
            assertThat(first).succeedsWithin(PATIENCE);

            try (InputStream body = response.get().body()) {
                assertThat(body.read()).isEqualTo('a');
                Timer second = timers.take();
                write(connection, "b");
                assertThat(second).succeedsWithin(PATIENCE);
                assertThat(timers).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("Gives up a request the service does not answer in time")
    void testNoResponse() throws Exception {
        CompletableFuture<HttpResponse<String>> response = send(client, request(), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            timers.take().expire();

            assertThatTimesOut(response);
            assertThatIsClosed(connection);
        }
    }

    @Test
    @DisplayName("Gives up a response the service does not finish in time")
    void testUnfinishedResponse() throws Exception {
        CompletableFuture<HttpResponse<String>> response = send(client, request(), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            write(connection, HEADERS.formatted(2));
            assertThat(timers.take()).succeedsWithin(PATIENCE);
            timers.take().expire();

            assertThatTimesOut(response);
            assertThatIsClosed(connection);
        }
    }

    @Test
    @DisplayName("Fails the reading of a stream the service does not finish in time")
    void testUnfinishedStream() throws Exception {
        CompletableFuture<HttpResponse<InputStream>> response = send(client, request(), BodyHandlers.ofInputStream());
        try (Socket connection = accept()) {
            write(connection, HEADERS.formatted(2));
            assertThat(timers.take()).succeedsWithin(PATIENCE);
            try (InputStream body = response.get().body()) {
                timers.take().expire();

                assertThatIOException().isThrownBy(body::read).withCauseInstanceOf(HttpTimeoutException.class);
            }
        }
    }

    @Test
    @DisplayName("Keeps a response coming before the request is given up")
    void testResponseBeforeGivingUp() throws Exception {
        BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        executor = tasks::add;
        // Gives up once the connection is free for another request, but the response not complete yet
        BodyHandler<String> handler = info -> BodySubscribers.mapping(BodyHandlers.ofString().apply(info), body -> {
            tasks.remove().run();
            return body;
        });
        CompletableFuture<HttpResponse<String>> response = send(client, request(), handler);
        try (Socket connection = accept()) {
            timers.take().expire();
            write(connection, HEADERS.formatted(0));

            assertThat(response).succeedsWithin(PATIENCE);
        }
    }

    @Test
    @DisplayName("Starts no task for a request it does not give up")
    void testNoTask() throws Exception {
        BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
        executor = tasks::add;
        CompletableFuture<HttpResponse<String>> response = send(client, request(), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            write(connection, HEADERS.formatted(1) + "a");

            assertThat(response).succeedsWithin(PATIENCE);
            assertThat(tasks).isEmpty();
        }
    }

    @Test
    @DisplayName("Takes the timeout of the request for limit, after the one of the connection")
    void testLimits() throws Exception {
        HttpClient impatient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(45)).build();
        CompletableFuture<HttpResponse<String>> response =
                send(impatient, request().timeout(Duration.ofSeconds(40)), BodyHandlers.ofString());
        try (Socket connection = accept()) {
            assertThat(timers.take().limit).hasSeconds(46);
            write(connection, HEADERS.formatted(2));
            assertThat(timers.take().limit).hasSeconds(40);
        }

        assertThat(response).failsWithin(PATIENCE).withThrowableOfType(ExecutionException.class);
    }

    @Test
    @DisplayName("Stops counting for a request the application cancels")
    void testCancel() throws Exception {
        CompletableFuture<Throwable> givenUp = new CompletableFuture<>();
        CompletableFuture<HttpResponse<String>> response = send(client, request(), BodyHandlers.ofString(), givenUp);
        try (Socket connection = accept()) {
            givenUp.complete(new CancellationException());

            assertThat(timers.take()).succeedsWithin(PATIENCE);
            assertThatIsClosed(connection);
            assertThat(response)
                    .failsWithin(PATIENCE)
                    .withThrowableOfType(ExecutionException.class)
                    .withCauseInstanceOf(CancellationException.class);
        }
    }

    @Test
    @DisplayName("Sends nothing for a caller who has already given up")
    void testGivenUpBefore() {
        assertThat(send(client, request(), BodyHandlers.ofString(), completedFuture(new CancellationException())))
                .isCompletedExceptionally();
        assertThat(timers).isEmpty();
    }

    @Test
    @DisplayName("Cancels the body of a request the application cancels, as the client does not over HTTP/2")
    void testCancelOverHttp2() throws Exception {
        CompletableFuture<@Nullable Void> asked = new CompletableFuture<>();
        CompletableFuture<@Nullable Void> cancelled = new CompletableFuture<>();
        BodyPublisher body = BodyPublishers.fromPublisher(subscriber -> subscriber.onSubscribe(new Subscription() {

            @Override
            public void request(long parts) {
                asked.complete(null);
            }

            @Override
            public void cancel() {
                cancelled.complete(null);
            }

        }));
        Vertx vertx = Vertx.vertx();
        try {
            int port = vertx.createHttpServer()
                    .requestHandler(request -> request.response().end())
                    .listen(0).toCompletionStage().toCompletableFuture().get().actualPort();
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port)).version(HTTP_2);
            assertThat(client.send(request.build(), BodyHandlers.discarding()).version()).isEqualTo(HTTP_2);

            CompletableFuture<Throwable> givenUp = new CompletableFuture<>();
            send(client, request.POST(body), BodyHandlers.discarding(), givenUp);
            asked.join();
            givenUp.complete(new CancellationException());

            assertThat(cancelled).succeedsWithin(PATIENCE);
        } finally {
            vertx.close();
        }
    }

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + service.getLocalPort()));
    }

    private <T> CompletableFuture<HttpResponse<T>> send(HttpClient client, HttpRequest.Builder request, BodyHandler<T> handler) {
        return send(client, request, handler, new CompletableFuture<>());
    }

    private <T> CompletableFuture<HttpResponse<T>> send(HttpClient client, HttpRequest.Builder request, BodyHandler<T> handler,
                                                        CompletableFuture<Throwable> givenUp) {
        return SilenceLimit.sendAsync(client, request, handler, givenUp, limit -> {
            Timer timer = new Timer(limit);
            timers.add(timer);
            return timer;
        });
    }

    private Socket accept() throws IOException {
        Socket connection = service.accept();
        connection.setSoTimeout((int) PATIENCE.toMillis());
        assertThat(readHeaders(connection)).isNotEmpty();
        return connection;
    }

    private List<String> readHeaders(Socket connection) throws IOException {
        BufferedReader request = new BufferedReader(new InputStreamReader(connection.getInputStream()));
        return request.lines().takeWhile(line -> !line.isEmpty()).toList();
    }

    private void write(Socket connection, String answer) throws IOException {
        connection.getOutputStream().write(answer.getBytes());
    }

    private void assertThatTimesOut(CompletableFuture<?> response) {
        assertThat(response)
                .failsWithin(PATIENCE)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(HttpTimeoutException.class);
    }

    private void assertThatIsClosed(Socket connection) throws IOException {
        assertThat(connection.getInputStream().read()).isEqualTo(-1);
    }

    private class Timer extends CompletableFuture<@Nullable Void> {

        private final Duration limit;

        private Timer(Duration limit) {
            this.limit = limit;
        }

        private void expire() {
            completeExceptionally(new TimeoutException());
        }

        @Override
        public Executor defaultExecutor() {
            return executor;
        }

    }

}

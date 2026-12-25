package com.chavaillaz.client.common.java;

import static java.net.http.HttpClient.Version.HTTP_1_1;
import static java.util.concurrent.CompletableFuture.failedFuture;
import static java.util.concurrent.CompletableFuture.runAsync;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.lang.ref.WeakReference;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/**
 * Limit on the time a service takes to accept or to send a byte, after which the request is given up.
 * <p>
 * The timeout of a request is no such limit: it includes the whole upload, which it cuts however steady it is, and ends
 * with the headers of the response or, from Java 26 on, includes the whole download as well.
 * <p>
 * A caller gives a request up in the same way, as only what counts its bytes knows whether the last one has come.
 */
final class SilenceLimit {

    private static final Duration DEFAULT_LIMIT = Duration.ofSeconds(30);
    private static final long HTTP2_INITIAL_WINDOW = 65_535;

    private final Duration limit;
    private final Function<Duration, CompletableFuture<@Nullable Void>> timers;
    private final CompletableFuture<Throwable> reached = new CompletableFuture<>();
    private @Nullable CompletableFuture<@Nullable Void> timer;
    private boolean ended;
    private boolean givenUp;

    private SilenceLimit(Duration limit, Function<Duration, CompletableFuture<@Nullable Void>> timers) {
        this.limit = limit;
        this.timers = timers;
    }

    /**
     * Sends a request, which fails with a {@link HttpTimeoutException} once the service is silent for the timeout of the
     * request, or for 30 seconds if it has none.
     *
     * @param client  The client sending the request
     * @param builder The builder of the request
     * @param handler The handler of the response body
     * @param givenUp The reason for which the caller gives the request up, once they do
     * @param <T>     The response body type
     * @return The future response
     */
    static <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpClient client, HttpRequest.Builder builder, BodyHandler<T> handler,
                                                            CompletableFuture<Throwable> givenUp) {
        return sendAsync(client, builder, handler, givenUp, limit ->
                new CompletableFuture<@Nullable Void>().orTimeout(MILLISECONDS.convert(limit), MILLISECONDS));
    }

    /**
     * Sends a request in the same way, with timers failing once the duration they are created for has elapsed.
     */
    static <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpClient client, HttpRequest.Builder builder, BodyHandler<T> handler,
                                                            CompletableFuture<Throwable> givenUp,
                                                            Function<Duration, CompletableFuture<@Nullable Void>> timers) {
        if (givenUp.isDone()) {
            return failedFuture(givenUp.join());
        }
        HttpRequest request = builder.build();
        Duration limit = request.timeout().orElse(DEFAULT_LIMIT);
        // The wait for the answer includes the connection: a second more lets the client report by itself that it failed
        long answerLimit = Math.max(MILLISECONDS.convert(limit), MILLISECONDS.convert(client.connectTimeout().orElse(limit)));
        SilenceLimit answer = new SilenceLimit(Duration.ofMillis(answerLimit).plusSeconds(1), timers);
        SilenceLimit body = new SilenceLimit(limit, timers);
        CompletableFuture<@Nullable Void> failed = new CompletableFuture<>();
        HttpRequest.Builder watched = builder.copy();
        request.bodyPublisher().ifPresent(publisher -> {
            watched.method(request.method(), new Upload(publisher, answer, failed));
            long length = publisher.contentLength();
            // Over HTTP/2, the client takes all the service allows in memory at once, and nothing tells when it is sent
            if (request.version().isEmpty() && (length < 0 || length > HTTP2_INITIAL_WINDOW)) {
                watched.version(HTTP_1_1);
            }
        });

        answer.start();
        // An answer coming while the request is given up fails for the same reason
        CompletableFuture<HttpResponse<T>> response = client.sendAsync(watched.build(), info ->
                new Download<>(handler.apply(info), answer.end() ? body : answer, new AtomicLong()));
        answer.reached.thenRun(() -> response.cancel(true));
        answer.follow(givenUp);
        body.follow(givenUp);
        return response
                .whenComplete((answered, error) -> {
                    answer.end();
                    if (error != null) {
                        failed.complete(null);
                    }
                })
                .exceptionallyCompose(error -> failedFuture(answer.reached.getNow(body.reached.getNow(error))));
    }

    /**
     * Counts from now on, until the next start or stop.
     */
    private synchronized void start() {
        if (stop() && !ended) {
            CompletableFuture<@Nullable Void> started = timers.apply(limit);
            // Not in the thread of the timers, which the whole application shares, nor by exceptionallyAsync, which
            // starts a task for a timer that is stopped as well
            started.exceptionallyCompose(timeout -> runAsync(() -> giveUp(started), started.defaultExecutor()));
            timer = started;
        }
    }

    /**
     * Stops counting, until the next start.
     *
     * @return {@code true}, or {@code false} if the request is given up
     */
    private synchronized boolean stop() {
        if (timer != null) {
            timer.complete(null);
            timer = null;
        }
        return !givenUp;
    }

    /**
     * Stops counting for good.
     *
     * @return {@code true}, or {@code false} if the request is given up
     */
    private synchronized boolean end() {
        ended = true;
        return stop();
    }

    /**
     * Gives up, unless a byte came since the timer failed: the connection may then already serve another request.
     */
    private void giveUp(CompletableFuture<@Nullable Void> failed) {
        synchronized (this) {
            if (timer != failed) {
                return;
            }
            givenUp = true;
        }
        reached.complete(new HttpTimeoutException("No byte sent or received for " + limit));
    }

    /**
     * Gives up once the caller does.
     */
    private void follow(CompletableFuture<Throwable> caller) {
        // Weak, as the caller may keep the futures that hold this one: the response would stay in memory with them
        WeakReference<SilenceLimit> reference = new WeakReference<>(this);
        caller.thenAccept(reason -> {
            SilenceLimit silence = reference.get();
            if (silence != null) {
                silence.abort(reason);
            }
        });
    }

    /**
     * Gives up as if the limit was reached, unless the last byte has come. Cancelling the future of the client instead
     * would close the connection in any case, although it may then already serve another request.
     */
    private void abort(Throwable reason) {
        synchronized (this) {
            if (ended) {
                return;
            }
            givenUp = true;
        }
        reached.complete(reason);
    }

    /**
     * Body of a request, of which the client takes a part once the previous one is sent. The source of a body of unknown
     * length may be slower than the service, which is then only awaited from the end of the body on.
     */
    private record Upload(BodyPublisher body, SilenceLimit silence, CompletableFuture<?> failed) implements BodyPublisher {

        @Override
        public long contentLength() {
            return body.contentLength();
        }

        @Override
        public void subscribe(Subscriber<? super ByteBuffer> subscriber) {
            boolean lengthKnown = contentLength() >= 0;
            if (!lengthKnown) {
                silence.stop();
            }
            body.subscribe(new Subscriber<>() {
                @Override
                public void onSubscribe(Subscription subscription) {
                    // Over HTTP/2, the client does not tell the body that its request is given up
                    failed.thenRun(subscription::cancel);
                    subscriber.onSubscribe(subscription);
                }

                @Override
                public void onNext(ByteBuffer part) {
                    if (lengthKnown) {
                        silence.start();
                    }
                    subscriber.onNext(part);
                }

                @Override
                public void onError(Throwable error) {
                    subscriber.onError(error);
                }

                @Override
                public void onComplete() {
                    silence.start();
                    subscriber.onComplete();
                }
            });
        }

    }

    /**
     * Body of a response, of which the client asks for a part once it can take one: not while a stream is not read.
     */
    private record Download<T>(BodySubscriber<T> body, SilenceLimit silence, AtomicLong awaited) implements BodySubscriber<T> {

        @Override
        public CompletionStage<T> getBody() {
            return body.getBody();
        }

        @Override
        public void onSubscribe(Subscription subscription) {
            body.onSubscribe(new Subscription() {
                @Override
                public void request(long parts) {
                    if (awaited.getAndUpdate(count -> count + parts < 0 ? Long.MAX_VALUE : count + parts) == 0) {
                        silence.start();
                    }
                    subscription.request(parts);
                }

                @Override
                public void cancel() {
                    silence.end();
                    subscription.cancel();
                }
            });
            silence.reached.thenAccept(reason -> {
                body.onError(reason);
                subscription.cancel();
            });
        }

        @Override
        public void onNext(List<ByteBuffer> part) {
            if (silence.stop()) {
                body.onNext(part);
                if (awaited.decrementAndGet() > 0) {
                    silence.start();
                }
            }
        }

        @Override
        public void onError(Throwable error) {
            if (silence.end()) {
                body.onError(error);
            }
        }

        @Override
        public void onComplete() {
            if (silence.end()) {
                body.onComplete();
            }
        }

    }

}

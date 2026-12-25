package com.chavaillaz.client.common.apache;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;

import org.apache.hc.client5.http.async.AsyncExecCallback;
import org.apache.hc.client5.http.async.AsyncExecChain;
import org.apache.hc.core5.concurrent.Cancellable;
import org.apache.hc.core5.concurrent.CancellableDependency;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.nio.AsyncEntityProducer;
import org.jspecify.annotations.Nullable;

/**
 * Cancellation of a request given up, whichever of its steps is under way: the wait for a connection or the exchange.
 * <p>
 * The client by itself only cancels the last step it was told of, which can be over already: it may tell of the opening
 * of a connection after the exchange on it or, before version 5.7, of the wait for one.
 */
final class RequestCancellation implements CancellableDependency {

    private final Queue<Cancellable> steps = new ConcurrentLinkedQueue<>();
    private volatile boolean cancelled;

    /**
     * Handles a request each time the client sends it, be it redirected or repeated.
     */
    static void execute(HttpRequest request, @Nullable AsyncEntityProducer body, AsyncExecChain.Scope scope, AsyncExecChain chain,
                        AsyncExecCallback callback) throws HttpException, IOException {
        RequestCancellation cancellation = new RequestCancellation();
        scope.cancellableDependency.setDependency(cancellation);
        // Over HTTP/2, the client takes a request given up for one the service has reset, and would send it again
        if (scope.cancellableDependency.isCancelled()) {
            throw new InterruptedIOException("Request given up");
        }
        chain.proceed(request, body, new AsyncExecChain.Scope(scope.exchangeId, scope.route, scope.originalRequest,
                cancellation, scope.clientContext, scope.execRuntime, scope.scheduler, scope.execCount), callback);
    }

    @Override
    public void setDependency(Cancellable step) {
        // The opening of a connection, the only step which is a future, is left to end: before version 5.7, a connection
        // cancelled during its TLS handshake stays open, out of the pool
        if (!(step instanceof Future)) {
            steps.add(step);
            if (cancelled) {
                step.cancel();
            }
        }
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public boolean cancel() {
        cancelled = true;
        steps.forEach(Cancellable::cancel);
        return true;
    }

}

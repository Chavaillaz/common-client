package com.chavaillaz.client.common.apache;

import java.util.concurrent.CompletableFuture;

import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.async.methods.SimpleHttpRequest;
import org.apache.hc.client5.http.async.methods.SimpleHttpResponse;
import org.apache.hc.core5.concurrent.FutureCallback;

/**
 * Future callback for Apache HTTP Client in order to transfer state to a {@link CompletableFuture}.
 * It completes with the response whatever its code, and exceptionally if there is none (e.g. connection failure, timeout).
 */
@SuppressWarnings("exports")
@Slf4j
public class CompletableFutureCallback implements FutureCallback<SimpleHttpResponse> {

    private final SimpleHttpRequest request;
    private final CompletableFuture<SimpleHttpResponse> future;

    /**
     * Creates a callback completing the given future with the response of the request, or failing it.
     *
     * @param request The request sent
     * @param future  The future to complete
     */
    public CompletableFutureCallback(SimpleHttpRequest request, CompletableFuture<SimpleHttpResponse> future) {
        this.request = request;
        this.future = future;
    }

    @Override
    public void completed(SimpleHttpResponse response) {
        log.debug("Request {} completed: {}", request, response);
        future.complete(response);
    }

    @Override
    public void failed(Exception exception) {
        log.debug("Request {} failed: {}", request, exception.getMessage());
        future.completeExceptionally(exception);
    }

    @Override
    public void cancelled() {
        log.debug("Request {} cancelled", request);
        future.cancel(false);
    }

}

package com.chavaillaz.client.common.okhttp;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

/**
 * Callback for OkHttp Client in order to transfer state to a {@link CompletableFuture}.
 * It completes with the response whatever its code, and exceptionally if there is none (e.g. connection failure, timeout).
 */
@Slf4j
public class CompletableFutureCallback implements Callback {

    private final CompletableFuture<Response> future;

    /**
     * Creates a callback completing the given future with the response of the call, or failing it.
     *
     * @param future The future to complete
     */
    public CompletableFutureCallback(CompletableFuture<Response> future) {
        this.future = future;
    }

    @Override
    public void onResponse(Call call, Response response) {
        log.debug("{} completed: {}", call.request(), response);
        future.complete(response);
    }

    @Override
    public void onFailure(Call call, IOException exception) {
        log.debug("{} failed: {}", call.request(), exception.getMessage());
        future.completeExceptionally(exception);
    }

}

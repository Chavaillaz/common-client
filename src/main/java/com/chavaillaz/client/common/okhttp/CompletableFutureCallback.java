package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.okhttp.OkHttpUtils.getBodyOrError;
import static org.apache.commons.lang3.StringUtils.EMPTY;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;
import okhttp3.ResponseBody;
import tools.jackson.databind.JavaType;

/**
 * Callback for OkHttp Client in order to transfer state to a {@link CompletableFuture}.
 * It completes with the response whatever its code, and exceptionally if there is none (e.g. connection failure, timeout).
 * The body is received before for an error, and for a request tagged with the {@link JavaType} it is read as.
 */
@SuppressWarnings("exports")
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
        // Not the whole request, whose text has the headers of the authentication
        log.debug("Request {} {} completed: {}", call.request().method(), call.request().url(), response);
        try {
            Response received = response;
            if (response.code() >= 400) {
                String error = Objects.toString(getBodyOrError(response), EMPTY);
                received = response.newBuilder().body(ResponseBody.create(error, null)).build();
            } else if (call.request().tag(JavaType.class) != null) {
                response.body().source().request(Long.MAX_VALUE);
            }
            if (!future.complete(received)) {
                received.close();
            }
        } catch (Throwable e) {
            // Nothing else ends the future, nor releases the connection
            response.close();
            future.completeExceptionally(e);
        }
    }

    @Override
    public void onFailure(Call call, IOException exception) {
        log.debug("Request {} {} failed: {}", call.request().method(), call.request().url(), exception.getMessage());
        future.completeExceptionally(exception);
    }

}

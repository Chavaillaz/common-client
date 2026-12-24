package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.vertx.VertxUtils.defaultWebClientOptions;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import io.vertx.ext.web.client.WebClientOptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("VertxUtils")
class VertxUtilsTest {

    @Test
    @DisplayName("Limits the connection to a service, and its silence once connected, to 30 seconds")
    void testDefaultTimeouts() {
        WebClientOptions options = defaultWebClientOptions(null);

        assertThat(Duration.ofMillis(options.getConnectTimeout())).hasSeconds(30);
        assertThat(Duration.of(options.getIdleTimeout(), options.getIdleTimeoutUnit().toChronoUnit())).hasSeconds(30);
    }

}

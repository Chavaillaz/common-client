package com.chavaillaz.client.common.apache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.nio.DataStreamChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("MultipartProducer")
class MultipartProducerTest {

    @Test
    @DisplayName("Stops reading a file once its request is given up, and has the client close the connection")
    void testGivenUpRequest(@TempDir Path directory) throws Exception {
        MultipartContent content = new MultipartContent();
        content.add(Files.write(directory.resolve("avatar.png"), new byte[1_000_000]));
        CompletableFuture<Object> exchange = new CompletableFuture<>();
        MultipartProducer producer = new MultipartProducer(content, exchange);
        CompletableFuture<Thread> reader = new CompletableFuture<>();
        DataStreamChannel fullChannel = new DataStreamChannel() {

            @Override
            public void requestOutput() {
                reader.complete(Thread.currentThread());
            }

            @Override
            public int write(ByteBuffer part) {
                return 0;
            }

            @Override
            public void endStream(List<? extends Header> trailers) {
                // Never reached
            }

            @Override
            public void endStream() {
                // Never reached
            }

        };

        producer.produce(fullChannel);
        reader.join();
        exchange.cancel(true);

        reader.join().join(30_000);
        assertThat(reader.join().isAlive()).isFalse();
        assertThat(producer.available()).isPositive();
        assertThatIOException().isThrownBy(() -> producer.produce(fullChannel));
    }

}

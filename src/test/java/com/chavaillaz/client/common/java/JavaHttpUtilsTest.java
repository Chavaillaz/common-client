package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.java.JavaHttpUtils.mimeMultipartData;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpRequest.BodyPublisher;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.stream.Stream;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.chavaillaz.client.common.utility.ProxyConfiguration;

@DisplayName("JavaHttpUtils")
class JavaHttpUtilsTest {

    @Test
    @DisplayName("Leaves the name of a proxy for the client to look up")
    void testProxyName() {
        ProxySelector selector = defaultHttpClientBuilder(ProxyConfiguration.from("localhost", 3128)).build().proxy().orElseThrow();

        assertThat(selector.select(URI.create("http://users.corp")))
                .extracting(Proxy::address)
                .containsExactly(InetSocketAddress.createUnresolved("localhost", 3128));
    }

    @Test
    @DisplayName("Gives the length of the multipart body it builds")
    void testMultipartLength(@TempDir Path directory) throws IOException {
        Path file = Files.writeString(directory.resolve("avatar.txt"), "Avatar");
        List<Pair<String, Object>> data = List.of(Pair.of("file", file), Pair.of("comment", "New avatar"));

        BodyPublisher body = mimeMultipartData(data, "Boundary", UTF_8);

        String expected = "--Boundary\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"avatar.txt\"\r\n"
                + "Content-Type: " + Files.probeContentType(file) + "\r\n\r\n"
                + "Avatar\r\n"
                + "--Boundary\r\n"
                + "Content-Disposition: form-data; name=\"comment\"\r\n\r\n"
                + "New avatar\r\n"
                + "--Boundary--";
        assertThat(body.contentLength()).isEqualTo(expected.getBytes(UTF_8).length);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    @DisplayName("Closes the file of a multipart body whose request is given up")
    void testMultipartGivenUp(@TempDir Path directory) throws IOException {
        Path file = Files.write(directory.resolve("avatar.png"), new byte[1_000_000]);
        Subscription subscription = subscribe(mimeMultipartData(List.of(Pair.of("file", file)), "Boundary", UTF_8));
        subscription.request(5);
        assertThat(isOpen(file)).isTrue();

        subscription.cancel();

        assertThat(isOpen(file)).isFalse();
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    @DisplayName("Closes the file of a multipart body when it is shorter than expected")
    void testMultipartOfShortenedFile(@TempDir Path directory) throws IOException {
        Path file = Files.write(directory.resolve("avatar.png"), new byte[1_000_000]);
        Subscription subscription = subscribe(mimeMultipartData(List.of(Pair.of("file", file)), "Boundary", UTF_8));
        Files.write(file, new byte[10]);

        subscription.request(5);

        assertThat(isOpen(file)).isFalse();
    }

    private static Subscription subscribe(BodyPublisher body) {
        CompletableFuture<Subscription> subscribed = new CompletableFuture<>();
        body.subscribe(new Subscriber<>() {

            @Override
            public void onSubscribe(Subscription subscription) {
                subscribed.complete(subscription);
            }

            @Override
            public void onNext(ByteBuffer part) {
                // Not read
            }

            @Override
            public void onError(Throwable error) {
                // Ends the body
            }

            @Override
            public void onComplete() {
                // Ends the body
            }

        });
        return subscribed.join();
    }

    private static boolean isOpen(Path file) throws IOException {
        try (Stream<Path> descriptors = Files.list(Path.of("/proc/self/fd"))) {
            return descriptors.anyMatch(descriptor -> {
                try {
                    return Files.isSameFile(descriptor, file);
                } catch (IOException e) {
                    // Closed in the meantime
                    return false;
                }
            });
        }
    }

}

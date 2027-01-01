package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.okhttp.AbstractOkHttpClient.MEDIA_TYPE_JSON;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.getBody;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.getBodyOrError;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.multipartWithFiles;
import static java.nio.file.StandardOpenOption.APPEND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.chavaillaz.client.common.utility.ProxyConfiguration;

@DisplayName("OkHttpUtils")
class OkHttpUtilsTest {

    @Test
    @DisplayName("Looks up the name of a proxy each time its address is asked for")
    void testProxyName() {
        Proxy proxy = defaultHttpClientBuilder(ProxyConfiguration.from("localhost", 3128)).build().proxy();

        assertThat(proxy.address())
                .isEqualTo(new InetSocketAddress("localhost", 3128))
                .isNotSameAs(proxy.address());
    }

    @Test
    @DisplayName("Limits the connection to a service, and its silence once connected, to 30 seconds")
    void testDefaultTimeouts() {
        OkHttpClient client = defaultHttpClientBuilder(null).build();

        assertThat(Duration.ofMillis(client.connectTimeoutMillis())).hasSeconds(30);
        assertThat(Duration.ofMillis(client.readTimeoutMillis())).hasSeconds(30);
        assertThat(Duration.ofMillis(client.writeTimeoutMillis())).hasSeconds(30);
    }

    @ParameterizedTest
    @ValueSource(strings = {"First line", ""})
    @DisplayName("Sends a file up to the length it had first, which the request declares, even if it grows")
    void testMultipartOfGrowingFile(String content, @TempDir Path directory) throws IOException {
        Path file = Files.writeString(directory.resolve("application.log"), content);
        MultipartBody body = multipartWithFiles(file.toFile());
        Files.writeString(file, "Second line", APPEND);

        Buffer sent = new Buffer();
        body.writeTo(sent);

        assertThat(sent.size()).isEqualTo(body.contentLength());
        assertThat(sent.readUtf8()).contains(content).doesNotContain("Second line");
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    @DisplayName("Does not take for empty a file that does not know its length")
    void testMultipartOfFileWithoutLength() throws IOException {
        MultipartBody body = multipartWithFiles(new File("/proc/version"));

        Buffer sent = new Buffer();
        body.writeTo(sent);

        assertThat(sent.size()).isEqualTo(body.contentLength());
        assertThat(sent.readUtf8()).contains(Files.readString(Path.of("/proc/version")));
    }

    @Test
    @DisplayName("Only fails for a missing file once the request is sent")
    void testMultipartOfMissingFile(@TempDir Path directory) {
        MultipartBody body = multipartWithFiles(directory.resolve("avatar.txt").toFile());

        assertThatExceptionOfType(FileNotFoundException.class)
                .isThrownBy(() -> body.writeTo(new Buffer()));
    }

    private static Response response(ResponseBody body) {
        return new Response.Builder()
                .request(new Request.Builder().url("http://localhost:8080/user").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build();
    }

    @Test
    @DisplayName("Reads the body of a response, empty for a response without content")
    void testGetBody() throws IOException {
        assertThat(getBody(response(ResponseBody.create("Content", MEDIA_TYPE_JSON)))).isEqualTo("Content");
        assertThat(getBody(response(ResponseBody.EMPTY))).isEmpty();
    }

    @Test
    @DisplayName("Reads the body of a response, or the message of the failure reading it")
    void testGetBodyOrError() {
        assertThat(getBodyOrError(response(ResponseBody.create("Content", MEDIA_TYPE_JSON)))).isEqualTo("Content");
        assertThat(getBodyOrError(response(ResponseBody.EMPTY))).isEmpty();
        assertThat(getBodyOrError(response(new FailingBody()))).isEqualTo("Connection reset");
    }

    /**
     * A body failing to be read, as when the connection is lost while reading it.
     */
    private static class FailingBody extends ResponseBody {

        @Override
        public @Nullable MediaType contentType() {
            return null;
        }

        @Override
        public long contentLength() {
            return -1;
        }

        @Override
        public BufferedSource source() {
            return Okio.buffer(new ForwardingSource(new Buffer()) {

                @Override
                public long read(Buffer sink, long byteCount) throws IOException {
                    throw new IOException("Connection reset");
                }

            });
        }

    }

}

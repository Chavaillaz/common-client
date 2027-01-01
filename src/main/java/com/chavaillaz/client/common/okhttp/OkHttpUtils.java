package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.utility.Utils.encodePartName;
import static com.chavaillaz.client.common.utility.Utils.getContentType;
import static java.net.InetSocketAddress.createUnresolved;
import static java.net.Proxy.Type.HTTP;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import lombok.SneakyThrows;
import okhttp3.FormBody;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.Okio;
import okio.Source;
import org.jspecify.annotations.Nullable;

import com.chavaillaz.client.common.utility.ProxyConfiguration;

/**
 * Utilities for OkHttp Client.
 */
@SuppressWarnings("exports")
public final class OkHttpUtils {

    private OkHttpUtils() {
        // This utility class should not be instantiated
    }

    /**
     * Creates a new asynchronous OkHttp HTTP client builder with default configuration (30 seconds timeout).
     * The client forgets the cookies a service sets: give the builder a {@code cookieJar} to send them back with the next
     * requests, in place of the ones of the authentication.
     * It follows a proxy that moves to another address.
     *
     * @param proxy The proxy configuration
     * @return The corresponding client
     */
    public static OkHttpClient.Builder defaultHttpClientBuilder(@Nullable ProxyConfiguration proxy) {
        return new OkHttpClient.Builder()
                .proxy(Optional.ofNullable(proxy)
                        .map(OkHttpUtils::newProxy)
                        .orElse(null))
                .connectTimeout(Duration.ofSeconds(30))
                .readTimeout(Duration.ofSeconds(30))
                .writeTimeout(Duration.ofSeconds(30))
                .callTimeout(Duration.ofSeconds(0));
    }

    /**
     * Creates a proxy that looks up its name each time its address is asked for. OkHttp would do so itself with an
     * unresolved address, but its {@code JAVA_NET_AUTHENTICATOR} fails with one.
     */
    private static Proxy newProxy(ProxyConfiguration config) {
        return new Proxy(HTTP, createUnresolved(config.getHost(), config.getPort())) {

            @Override
            public SocketAddress address() {
                return new InetSocketAddress(config.getHost(), config.getPort());
            }

        };
    }

    /**
     * Creates a new multipart body with the given files, each of which is sent up to the length it has now.
     *
     * @param files The list of files to include
     * @return The multipart body
     */
    @SneakyThrows
    public static MultipartBody multipartWithFiles(File... files) {
        MultipartBody.Builder multipartBuilder = new MultipartBody.Builder()
                .setType(MultipartBody.FORM);

        for (File file : files) {
            MediaType fileType = MediaType.parse(getContentType(file.toPath()));
            multipartBuilder.addFormDataPart("file", encodePartName(file.getName()), fileBody(file, fileType));
        }

        return multipartBuilder.build();
    }

    /**
     * Creates the body sending a file up to the length it has now, which the request declares, even if the file grows.
     */
    private static RequestBody fileBody(File file, @Nullable MediaType type) {
        long length = file.length();
        if (length == 0) {
            try {
                // Not always empty: a pipe, for example, does not know its length
                return RequestBody.create(Files.readAllBytes(file.toPath()), type);
            } catch (IOException e) {
                // Such as a missing file, for which the request fails
                return RequestBody.create(file, type);
            }
        }
        return new RequestBody() {

            @Override
            public @Nullable MediaType contentType() {
                return type;
            }

            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                try (Source source = Okio.source(file)) {
                    sink.write(source, length);
                }
            }

        };
    }

    /**
     * Creates the request body for form data using a map of key value representing the data to send.
     *
     * @param data The data to format and send as form data
     * @return The corresponding request body, URL-encoded in UTF-8
     */
    public static RequestBody formData(Map<Object, Object> data) {
        FormBody.Builder form = new FormBody.Builder(UTF_8);
        data.forEach((key, value) -> form.add(key.toString(), value.toString()));
        return form.build();
    }

    /**
     * Gets the body of the given response.
     * Note that the body can only be read once.
     *
     * @param response The HTTP response
     * @return The body content, empty for a response without content
     * @throws IOException If an error occurs when reading the body content
     */
    public static String getBody(Response response) throws IOException {
        try (ResponseBody body = response.body()) {
            return body.string();
        }
    }

    /**
     * Gets the body of the given response or the exception message in case of error.
     * Note that the body can only be read once.
     *
     * @param response The HTTP response
     * @return The body content or the exception message when reading it
     */
    public static @Nullable String getBodyOrError(Response response) {
        try (ResponseBody body = response.body()) {
            return body.string();
        } catch (Exception e) {
            return e.getMessage();
        }
    }

}

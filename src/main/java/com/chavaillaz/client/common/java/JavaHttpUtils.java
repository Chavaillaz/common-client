package com.chavaillaz.client.common.java;

import static java.net.InetSocketAddress.createUnresolved;

import java.io.File;
import java.io.IOException;
import java.net.CookieManager;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.tuple.Pair;
import org.jspecify.annotations.Nullable;

import com.chavaillaz.client.common.utility.ProxyConfiguration;
import com.chavaillaz.client.common.utility.Utils;

/**
 * Utilities for Java HTTP Client.
 */
public final class JavaHttpUtils {

    private JavaHttpUtils() {
        // This utility class should not be instantiated
    }

    /**
     * Creates a new asynchronous Java HTTP client builder with default configuration (30 seconds timeout to connect).
     * The client has no limit on the silence of a service, which {@link AbstractJavaHttpClient} gives to its requests.
     * It forgets the cookies a service sets: give the builder a {@code cookieHandler}, such as a {@link CookieManager},
     * to send them back with the next requests.
     * It follows a proxy that moves to another address.
     *
     * @param proxy The proxy configuration
     * @return The corresponding client
     */
    public static HttpClient.Builder defaultHttpClientBuilder(@Nullable ProxyConfiguration proxy) {
        return HttpClient.newBuilder()
                .proxy(Optional.ofNullable(proxy)
                        .map(config -> ProxySelector.of(createUnresolved(config.getHost(), config.getPort())))
                        .orElse(ProxySelector.getDefault()))
                .connectTimeout(Duration.ofSeconds(30));
    }

    /**
     * Creates a body publisher for form data using a map of key value representing the data to send.
     * The request has to declare it, with {@code HEADER_CONTENT_FORM} as {@code Content-Type}.
     *
     * @param data The data to format and send as form data
     * @return The corresponding body publisher
     */
    public static BodyPublisher formData(Map<Object, Object> data) {
        return BodyPublishers.ofString(Utils.encodeQuery(data));
    }

    /**
     * Creates a body publisher for a multipart content, which reads the files each time it is sent rather than holding
     * them in memory. The request fails if a file is missing then, or shorter than it is now.
     * Its {@code Content-Type} has to be {@code multipart/form-data; boundary=} followed by the same boundary.
     *
     * @param data     The data to store in the request
     * @param boundary The boundary to separate them
     * @param charset  The charset to use
     * @return The corresponding body publisher, of the length of the content
     * @throws IOException if the length of a file given in the data parameter cannot be read
     */
    public static BodyPublisher mimeMultipartData(List<Pair<Object, Object>> data, String boundary, Charset charset) throws IOException {
        MultipartPublisher publisher = new MultipartPublisher();
        byte[] separator = ("--" + boundary + "\r\nContent-Disposition: form-data; name=").getBytes(charset);
        for (Pair<Object, Object> entry : data) {
            publisher.add(separator);
            String name = Utils.encodePartName(entry.getKey().toString());

            // If value is type of Path (file) append content type with file name and file binaries, otherwise simply append key=value
            if (entry.getValue() instanceof Path path) {
                String mimeType = Utils.getContentType(path);
                publisher.add(("\"" + name
                        + "\"; filename=\"" + Utils.encodePartName(path.getFileName().toString())
                        + "\"\r\nContent-Type: " + mimeType + "\r\n\r\n").getBytes(charset));
                publisher.add(path);
                publisher.add("\r\n".getBytes(charset));
            } else {
                publisher.add(("\"" + name + "\"\r\n\r\n" + entry.getValue() + "\r\n").getBytes(charset));
            }
        }

        publisher.add(("--" + boundary + "--").getBytes(charset));
        return publisher;
    }

    /**
     * Creates the {@link List} for {@link #mimeMultipartData(List, String, Charset)} with the given files.
     *
     * @param files The files
     * @return The filled list
     */
    public static List<Pair<Object, Object>> multipartWithFiles(File... files) {
        List<Pair<Object, Object>> data = new ArrayList<>();
        for (File file : files) {
            data.add(Pair.of("file", file.toPath()));
        }
        return data;
    }

}

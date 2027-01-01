package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.utility.Utils.encodePartName;
import static com.chavaillaz.client.common.utility.Utils.getContentType;

import java.io.File;
import java.util.Map;
import java.util.Optional;

import io.vertx.core.MultiMap;
import io.vertx.core.net.ProxyOptions;
import io.vertx.ext.web.client.WebClientOptions;
import io.vertx.ext.web.client.WebClientSession;
import io.vertx.ext.web.multipart.MultipartForm;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;

import com.chavaillaz.client.common.utility.ProxyConfiguration;

/**
 * Utilities for Vert.x Client.
 */
@SuppressWarnings("exports")
public final class VertxUtils {

    private VertxUtils() {
        // This utility class should not be instantiated
    }

    /**
     * Creates new options for Vert.x web client with default configuration (30 seconds timeout).
     * The client forgets the cookies a service sets: wrap it in a {@link WebClientSession} to send them back with the next
     * requests.
     *
     * @param proxy The proxy configuration
     * @return The corresponding options
     */
    public static WebClientOptions defaultWebClientOptions(@Nullable ProxyConfiguration proxy) {
        return new WebClientOptions()
                .setProxyOptions(Optional.ofNullable(proxy)
                        .map(config -> new ProxyOptions()
                                .setHost(config.getHost())
                                .setPort(config.getPort()))
                        .orElse(null))
                .setConnectTimeout(30_000)
                // In seconds, unlike the timeout above
                .setIdleTimeout(30);
    }

    /**
     * Creates a new multipart form with the given files.
     * The request has to declare it, with {@code multipart/form-data} as {@code Content-Type}.
     *
     * @param files The list of files to include
     * @return The multipart form
     */
    @SneakyThrows
    public static MultipartForm multipartWithFiles(File... files) {
        MultipartForm form = MultipartForm.create();
        for (File file : files) {
            form.binaryFileUpload("file", encodePartName(file.getName()), file.getAbsolutePath(), getContentType(file.toPath()));
        }
        return form;
    }

    /**
     * Creates the HTTP parameters for form data using a map of key value representing the data to send.
     * The request has to declare it, with {@code HEADER_CONTENT_FORM} as {@code Content-Type}.
     *
     * @param data The data to format and send as form data
     * @return The corresponding parameters
     */
    public static MultiMap formData(Map<Object, Object> data) {
        MultiMap form = MultiMap.caseInsensitiveMultiMap();
        data.forEach((key, value) -> form.add(key.toString(), value.toString()));
        return form;
    }

}

package com.chavaillaz.client.common.utility;

import static java.net.URLEncoder.encode;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNullElse;
import static java.util.Optional.ofNullable;
import static java.util.stream.Collectors.joining;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.tuple.Pair;
import org.jspecify.annotations.Nullable;

import com.chavaillaz.client.common.exception.AsynchronousException;
import com.chavaillaz.client.common.security.Authentication;

/**
 * General utilities for all clients.
 */
@Slf4j
public final class Utils {

    private static final Pattern NOT_IN_PART_NAME = Pattern.compile("[\"\\\\\\p{Cntrl}]+");

    private Utils() {
        // This utility class should not be instantiated
    }

    /**
     * Gets the content of an {@link InputStream} and convert it to a {@link String}.
     * Uses {@link StandardCharsets#UTF_8} as charset.
     *
     * @param inputStream The input stream to read
     * @return The {@link String} representing the content of the input stream
     * @throws IOException If some I/O error occurs when reading the input stream
     */
    public static String readInputStream(InputStream inputStream) throws IOException {
        return readInputStream(inputStream, StandardCharsets.UTF_8);
    }

    /**
     * Gets the content of an {@link InputStream} and convert it to a {@link String}.
     *
     * @param inputStream The input stream to read
     * @param charset     The charset to use to read the input stream
     * @return The {@link String} representing the content of the input stream
     * @throws IOException If some I/O error occurs when reading the input stream
     */
    public static String readInputStream(InputStream inputStream, Charset charset) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        for (int length; (length = inputStream.read(buffer)) != -1; ) {
            result.write(buffer, 0, length);
        }
        return result.toString(charset);
    }

    /**
     * Creates a query representing the given data.
     * For example, {@code Map.of("border", "orange", "background", "black")}
     * will be {@code border=orange&background=black}.
     *
     * @param data The data to format
     * @return the corresponding {@link String}
     */
    public static String encodeQuery(Map<Object, Object> data) {
        StringBuilder result = new StringBuilder();
        data.forEach((key, value) -> {
            if (!result.isEmpty()) {
                result.append("&");
            }
            String encodedName = encode(key.toString(), UTF_8);
            String encodedValue = encode(value.toString(), UTF_8);
            result.append(encodedName);
            if (encodedValue != null) {
                result.append("=");
                result.append(encodedValue);
            }
        });
        return result.toString();
    }

    /**
     * Gets the content type of the given file, as the platform knows it.
     *
     * @param file The file to send
     * @return The content type, or {@code application/octet-stream} if it is unknown
     * @throws IOException If some I/O error occurs when looking for the content type
     */
    public static String getContentType(Path file) throws IOException {
        return requireNonNullElse(Files.probeContentType(file), "application/octet-stream");
    }

    /**
     * Encodes the name of an entry, or of a file, to write it between quotes in a multipart body, where a quote would
     * end it and a line break start another header. Every quote, backslash and control character is percent-encoded,
     * {@code %22} for a quote; the others, a percent sign included, stay as they are.
     *
     * @param name The name to encode
     * @return The encoded name
     */
    public static String encodePartName(String name) {
        return NOT_IN_PART_NAME.matcher(name).replaceAll(match -> encode(match.group(), UTF_8));
    }

    /**
     * Encodes the UTF-8 bytes of a {@link String} to base 64 format.
     *
     * @param value The value to encode
     * @return The encoded value
     */
    public static String encodeBase64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(UTF_8));
    }

    /**
     * Gets the value of the {@code Cookie} header for the given authentication information.
     *
     * @param authentication The authentication to use
     * @return The optional header value
     */
    public static Optional<String> getCookieHeader(Authentication authentication) {
        List<Pair<String, String>> cookies = new ArrayList<>();
        authentication.fillCookies((key, value) -> cookies.add(Pair.of(key, value)));
        return getCookieHeader(cookies);
    }

    /**
     * Gets the value of the {@code Cookie} header for the given cookies.
     *
     * @param cookies The cookies with for each its key and value
     * @return The optional header value
     */
    public static Optional<String> getCookieHeader(List<Pair<String, String>> cookies) {
        if (cookies.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(cookies.stream()
                .map(pair -> pair.getKey() + "=" + pair.getValue())
                .collect(joining("; ")));
    }

    /**
     * Gets a property with priority from environment variable,
     * then from system properties or {@code null}.
     *
     * @param propertyKey The property key to search
     * @return The property value found (environment, system) or {@code null}
     */
    public static @Nullable String getProperty(String propertyKey) {
        return getProperty(propertyKey, null);
    }

    /**
     * Gets a property with priority from environment variable,
     * then from system properties or defaulting to the given value.
     *
     * @param propertyKey  The property key to search
     * @param defaultValue The default value to use if no property was found
     * @return The property value found (environment, system) or the default given value
     */
    public static @Nullable String getProperty(String propertyKey, @Nullable String defaultValue) {
        return ofNullable(System.getenv(propertyKey))
                .or(() -> ofNullable(System.getProperty(propertyKey)))
                .orElse(defaultValue);
    }

    /**
     * Logs the given result or throwable if present.
     * Expected to be used with {@link CompletableFuture#whenComplete(BiConsumer)}.
     *
     * @param result    The result returned by the {@link CompletableFuture}
     * @param throwable The exception thrown by the {@link CompletableFuture}
     */
    public static void logAsynchronousException(@Nullable Object result, @Nullable Throwable throwable) {
        if (throwable != null) {
            log.error("Asynchronous execution failed: {}", throwable.getMessage(), new AsynchronousException(throwable));
        } else {
            log.debug("Asynchronous execution completed: {}", result);
        }
    }

}

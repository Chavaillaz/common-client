package com.chavaillaz.client.common.utility;

import static java.util.Locale.ROOT;
import static java.util.Objects.nonNull;
import static java.util.regex.Pattern.CASE_INSENSITIVE;
import static org.apache.commons.lang3.StringUtils.isBlank;
import static org.apache.commons.lang3.StringUtils.isNotBlank;
import static org.apache.commons.lang3.StringUtils.lowerCase;
import static org.apache.commons.lang3.math.NumberUtils.toInt;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * Proxy configuration to be used in order to access the desired services.
 */
public class ProxyConfiguration {

    /**
     * URL of a proxy, with its scheme, its host and its port as groups, the first and the last of which may be missing.
     * There, java.net.URI finds no host in a name such as my_proxy.
     */
    public static final Pattern PROXY_PATTERN = Pattern.compile(
            "(?:(https?)://)?([^\\s/?#:\\[\\]]+|\\[[^\\s/?#\\[\\]]+])(?::(\\d{1,5}))?(?:/.*)?", CASE_INSENSITIVE);

    private final String host;
    private final Integer port;
    private final @Nullable String scheme;

    /**
     * Creates a new proxy configuration.
     *
     * @param scheme The proxy scheme
     * @param host   The proxy host
     * @param port   The proxy port
     */
    protected ProxyConfiguration(@Nullable String scheme, String host, Integer port) {
        this.scheme = scheme;
        this.host = host;
        this.port = port;
    }

    /**
     * Creates a new proxy configuration from host and port.
     * Note that if the host or the port is {@code null}, the returned value will be {@code null}.
     *
     * @param host The proxy host
     * @param port The proxy port
     * @return The corresponding proxy configuration or {@code null}
     */
    public static @Nullable ProxyConfiguration from(@Nullable String host, @Nullable Integer port) {
        return from(null, host, port);
    }

    /**
     * Creates a new proxy configuration from scheme, host and port.
     * Note that if the host or the port is {@code null}, the returned value will be {@code null}.
     *
     * @param scheme The proxy scheme
     * @param host   The proxy host
     * @param port   The proxy port
     * @return The corresponding proxy configuration or {@code null}
     */
    public static @Nullable ProxyConfiguration from(@Nullable String scheme, @Nullable String host, @Nullable Integer port) {
        if (isNotBlank(host) && nonNull(port)) {
            checkNoUserName(host);
            return new ProxyConfiguration(scheme, host, port);
        }
        return null;
    }

    /**
     * Creates a new proxy configuration from a URL, such as {@code http://proxy.mycompany.com:3128}.
     * The scheme may be missing if there is a port, and the port if there is a scheme: it is then 80, or 443 for
     * {@code https}. Only Apache HTTP encrypts the connection to a proxy whose scheme is {@code https}.
     * Note that if the URL is {@code null} or blank, the returned value will be {@code null}.
     *
     * @param url The proxy URL
     * @return The corresponding proxy configuration or {@code null}
     * @throws IllegalArgumentException If the URL is not one of a proxy, or has a user name, which is not supported
     */
    public static @Nullable ProxyConfiguration from(@Nullable String url) {
        if (isBlank(url)) {
            return null;
        }
        checkNoUserName(url);
        Matcher matcher = PROXY_PATTERN.matcher(url.strip());
        if (matcher.matches() && (matcher.group(1) != null || matcher.group(3) != null)) {
            String scheme = lowerCase(matcher.group(1), ROOT);
            int port = toInt(matcher.group(3), "https".equals(scheme) ? 443 : 80);
            if (port >= 1 && port <= 65_535) {
                return new ProxyConfiguration(scheme, matcher.group(2), port);
            }
        }
        throw new IllegalArgumentException("Proxy URL not understood: it has to be like http://host:port");
    }

    private static void checkNoUserName(String address) {
        if (address.contains("@")) {
            // Without repeating the address, which may have a password
            throw new IllegalArgumentException("Proxy with a user name, which is not supported");
        }
    }

    /**
     * Gets the name or the address of the proxy.
     *
     * @return The proxy host
     */
    public String getHost() {
        return host;
    }

    /**
     * Gets the port of the proxy, the one of its scheme if its URL had none.
     *
     * @return The proxy port
     */
    public Integer getPort() {
        return port;
    }

    /**
     * Gets the scheme to connect to the proxy with, which only Apache HTTP considers: the others connect without TLS.
     *
     * @return The proxy scheme, or {@code null} if none was given
     */
    public @Nullable String getScheme() {
        return scheme;
    }

    /**
     * Gets the full URL with scheme, host and port.
     *
     * @return The full proxy URL
     */
    public String getUrl() {
        StringBuilder url = new StringBuilder();
        if (scheme != null) {
            url.append(scheme);
            url.append("://");
        }
        url.append(host);
        if (port != null) {
            url.append(":");
            url.append(port);
        }
        return url.toString();
    }

    /**
     * Compares the host, the port and the scheme.
     *
     * @param other The object to compare with
     * @return {@code true} for a configuration with the same host, port and scheme
     */
    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ProxyConfiguration configuration
                && configuration.canEqual(this)
                && Objects.equals(host, configuration.host)
                && Objects.equals(port, configuration.port)
                && Objects.equals(scheme, configuration.scheme);
    }

    /**
     * Tells whether an object can be equal to this one. A class extending this one and comparing more in its
     * {@code equals} overrides it as well, for both ways of comparing to agree.
     *
     * @param other The object to compare with
     * @return {@code true} for a proxy configuration
     */
    protected boolean canEqual(@Nullable Object other) {
        return other instanceof ProxyConfiguration;
    }

    @Override
    public int hashCode() {
        return Objects.hash(host, port, scheme);
    }

    /**
     * Gives the host, the port and the scheme.
     *
     * @return The three, as {@code ProxyConfiguration(host=proxy.mycompany.com, port=3128, scheme=http)}
     */
    @Override
    public String toString() {
        return "ProxyConfiguration(host=" + host + ", port=" + port + ", scheme=" + scheme + ")";
    }

}

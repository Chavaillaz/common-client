package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.utility.Utils.encodePartName;
import static org.apache.hc.client5.http.entity.mime.HttpMultipartMode.EXTENDED;
import static org.apache.hc.core5.http.ContentType.DEFAULT_BINARY;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import lombok.SneakyThrows;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.entity.mime.FileBody;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.DefaultRedirectStrategy;
import org.apache.hc.client5.http.impl.async.HttpAsyncClientBuilder;
import org.apache.hc.client5.http.impl.nio.PoolingAsyncClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.NameValuePair;
import org.apache.hc.core5.http.message.BasicNameValuePair;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.reactor.IOReactorConfig;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;

import com.chavaillaz.client.common.utility.ProxyConfiguration;

/**
 * Utilities for Apache HTTP Client.
 */
@SuppressWarnings("exports")
public final class ApacheHttpUtils {

    private ApacheHttpUtils() {
        // This utility class should not be instantiated
    }

    /**
     * Creates a new asynchronous Apache HTTP client builder with default configuration (30 seconds timeout).
     * Once connected, the timeout is on the silence of the connection. The wait for one of the five connections to a
     * service has no limit.
     * A request given up is aborted at any time, which a client built otherwise can miss.
     * A request whose connection is reset is sent once more if its method is idempotent, but not one the service refuses
     * for the moment (429 or 503), which only the caller knows whether to repeat, and when.
     * The cookies a service sets are forgotten, whatever the cookie store of the client: override
     * {@link AbstractApacheHttpClient#createContext()} to send them back with the next requests.
     *
     * @param proxy The proxy configuration
     * @return The corresponding client
     */
    @SuppressWarnings("deprecation") // The strategy replacing this one is missing before version 5.7
    public static HttpAsyncClientBuilder defaultHttpClientBuilder(@Nullable ProxyConfiguration proxy) {
        return HttpAsyncClientBuilder.create()
                .setProxy(Optional.ofNullable(proxy)
                        .map(config -> new HttpHost(config.getScheme(), config.getHost(), config.getPort()))
                        .orElse(null))
                .setConnectionManager(PoolingAsyncClientConnectionManagerBuilder.create()
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(Timeout.ofSeconds(30))
                                .build())
                        .build())
                // Not the response timeout of a request: over HTTP/2, it cuts a long upload and misses a silent connection
                .setIOReactorConfig(IOReactorConfig.custom()
                        .setSoTimeout(Timeout.ofSeconds(30))
                        .build())
                // A request waits for a connection as long as the ones before it take, each limited by its silence
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.DISABLED)
                        .build())
                .addExecInterceptorBefore(ChainElement.PROTOCOL.name(), "cancellation", RequestCancellation::execute)
                .setRedirectStrategy(new DefaultRedirectStrategy() {

                    @Override
                    public boolean isRedirectAllowed(HttpHost current, HttpHost next, HttpRequest redirect, HttpContext context) {
                        // To another service, it goes on without the credentials for which the default strategy refuses
                        return context instanceof AbstractApacheHttpClient.QueryContext
                                || super.isRedirectAllowed(current, next, redirect, context);
                    }

                })
                .setRetryStrategy(new DefaultHttpRequestRetryStrategy() {

                    @Override
                    public boolean retryRequest(HttpResponse response, int execCount, HttpContext context) {
                        return false;
                    }

                });
    }

    /**
     * Creates a new multipart entity builder with the given files. A client of this library reads them each time it sends
     * the request, which fails if one is missing then, or shorter than when the request was made.
     *
     * @param files The list of files to include
     * @return The multipart entity builder
     */
    @SneakyThrows
    public static MultipartEntityBuilder multipartWithFiles(File... files) {
        MultipartEntityBuilder builder = MultipartEntityBuilder.create()
                .setContentType(DEFAULT_BINARY)
                // With this type, the mode writes the headers of the parts in UTF-8, among them the names of the files
                .setMode(EXTENDED);
        Stream.of(files)
                .map(file -> new FileBody(file, DEFAULT_BINARY, encodePartName(file.getName())) {

                    @Override
                    public void writeTo(OutputStream output) throws IOException {
                        if (output instanceof MultipartContent content) {
                            content.add(file.toPath());
                        } else {
                            super.writeTo(output);
                        }
                    }

                })
                .forEach(body -> builder.addPart("file", body));
        return builder;
    }

    /**
     * Creates the HTTP parameters for form data using a map of key value representing the data to send.
     * The request has to declare it, with {@code HEADER_CONTENT_FORM} as {@code Content-Type}.
     *
     * @param data The data to format and send as form data
     * @return The corresponding parameters
     */
    public static NameValuePair[] formData(Map<Object, Object> data) {
        List<NameValuePair> parameters = new ArrayList<>();
        data.forEach((key, value) -> parameters.add(new BasicNameValuePair(key.toString(), value.toString())));
        return parameters.toArray(new NameValuePair[0]);
    }


}

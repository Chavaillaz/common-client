/**
 * Building blocks of asynchronous clients of an HTTP service, answering with a
 * {@link java.util.concurrent.CompletableFuture} through the HTTP client of the application's choice, Jackson
 * (de)serializing what they send and receive.
 * <ul>
 *     <li>{@link com.chavaillaz.client.common}: the client a library gives an application, and the base of every
 *     client of an HTTP API</li>
 *     <li>{@link com.chavaillaz.client.common.java}, {@link com.chavaillaz.client.common.apache},
 *     {@link com.chavaillaz.client.common.okhttp} and {@link com.chavaillaz.client.common.vertx}: the base of a client
 *     of an HTTP API calling it through the HTTP client of the JDK, Apache HttpClient 5, OkHttp or Vert.x</li>
 *     <li>{@link com.chavaillaz.client.common.security}: the authentications a request carries</li>
 *     <li>{@link com.chavaillaz.client.common.exception}: the exceptions a request fails with</li>
 *     <li>{@link com.chavaillaz.client.common.utility}: the proxy configuration, and helpers of the clients</li>
 * </ul>
 * Apache HttpClient 5, OkHttp and Vert.x are optional, the application bringing the one it calls the service
 * through: they are required statically, but not transitively, or a module built on this one would need all of them to
 * compile. It requires the one it calls through itself, as the classes of each expose it, on which the warnings of
 * javac against exposing a module that is not required transitively are suppressed. OkHttp and Vert.x declare their
 * modules, but Apache HttpClient 5 declares none: its jars, httpclient5 and httpcore5, are required by the automatic
 * module names they give, and the warning of javac against requiring such automatic modules is suppressed, Apache
 * HttpClient 5 offering no other module to require. Lombok generates code at compile time only.
 */
@SuppressWarnings("requires-automatic")
module com.chavaillaz.client.common {

    requires transitive java.net.http;
    requires transitive org.apache.commons.lang3;
    requires transitive org.jspecify;
    requires transitive tools.jackson.databind;
    requires org.slf4j;

    requires static io.vertx.core;
    requires static io.vertx.web.client;
    requires static io.vertx.web.common;
    requires static okhttp3;
    requires static org.apache.httpcomponents.client5.httpclient5;
    requires static org.apache.httpcomponents.core5.httpcore5;
    requires static lombok;

    exports com.chavaillaz.client.common;
    exports com.chavaillaz.client.common.apache;
    exports com.chavaillaz.client.common.exception;
    exports com.chavaillaz.client.common.java;
    exports com.chavaillaz.client.common.okhttp;
    exports com.chavaillaz.client.common.security;
    exports com.chavaillaz.client.common.utility;
    exports com.chavaillaz.client.common.vertx;

}

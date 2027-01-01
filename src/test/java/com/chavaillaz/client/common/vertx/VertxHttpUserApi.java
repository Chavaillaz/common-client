package com.chavaillaz.client.common.vertx;

import static com.chavaillaz.client.common.vertx.VertxUtils.formData;
import static com.chavaillaz.client.common.vertx.VertxUtils.multipartWithFiles;
import static io.vertx.core.http.HttpMethod.DELETE;
import static io.vertx.core.http.HttpMethod.GET;
import static io.vertx.core.http.HttpMethod.POST;
import static io.vertx.core.http.HttpMethod.PUT;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import io.vertx.ext.web.client.HttpRequest;
import io.vertx.ext.web.client.WebClient;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;

import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.Authentication;

public class VertxHttpUserApi extends AbstractVertxHttpClient implements UserApi {

    protected VertxHttpUserApi(WebClient client, String baseUrl, Authentication authentication) {
        super(client, baseUrl, authentication);
    }

    @Override
    public CompletableFuture<User> getUser() {
        return handleAsync(requestBuilder(GET, URL_USER), HttpRequest::send, User.class);
    }

    @Override
    public CompletableFuture<User> getUserAt(String url) {
        return handleAsync(requestBuilder(GET, url), HttpRequest::send, User.class);
    }

    @Override
    public CompletableFuture<User> getGroupUser(String group, int startAt) {
        return handleAsync(requestBuilder(GET, URL_GROUP_USER, group, startAt), HttpRequest::send, User.class);
    }

    @Override
    public CompletableFuture<List<User>> getUsers() {
        return handleAsync(requestBuilder(GET, URL_USERS), HttpRequest::send, new TypeReference<>() {});
    }

    @Override
    public CompletableFuture<InputStream> getAvatar() {
        return handleAsync(requestBuilder(GET, URL_AVATAR), HttpRequest::send);
    }

    @Override
    public CompletableFuture<User> updateUser(User user) {
        return handleAsync(requestBuilder(PUT, URL_USER), request -> request.sendBuffer(body(user)), User.class);
    }

    @Override
    public CompletableFuture<Void> deleteUser() {
        return handleAsync(requestBuilder(DELETE, URL_USER), HttpRequest::send, Void.class);
    }

    @Override
    public CompletableFuture<Void> uploadAvatar(File... files) {
        return handleAsync(requestBuilder(POST, URL_AVATAR).putHeader(HEADER_CONTENT_TYPE, "multipart/form-data"),
                request -> request.sendMultipartForm(multipartWithFiles(files)), Void.class);
    }

    @Override
    public CompletableFuture<Void> updatePreferences(Map<String, String> preferences) {
        return handleAsync(requestBuilder(POST, URL_PREFERENCES).putHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_FORM),
                request -> request.sendForm(formData(preferences)), Void.class);
    }

    @Override
    public ResponseException responseException(String method, String url, int code, @Nullable String body) {
        return super.responseException(method, url, code, deserialize(body, String.class));
    }

}

package com.chavaillaz.client.common.java;

import static com.chavaillaz.client.common.java.JavaHttpUtils.formData;
import static com.chavaillaz.client.common.java.JavaHttpUtils.mimeMultipartData;
import static com.chavaillaz.client.common.java.JavaHttpUtils.multipartWithFiles;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;

import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.Authentication;

public class JavaHttpUserApi extends AbstractJavaHttpClient implements UserApi {

    private static final String BOUNDARY = "UserApiBoundary";

    public JavaHttpUserApi(HttpClient client, String baseUrl, Authentication authentication) {
        super(client, baseUrl, authentication);
    }

    @Override
    public CompletableFuture<User> getUser() {
        return sendAsync(requestBuilder(URL_USER).GET(), User.class);
    }

    @Override
    public CompletableFuture<User> getUserAt(String url) {
        return sendAsync(requestBuilder(url).GET(), User.class);
    }

    @Override
    public CompletableFuture<User> getGroupUser(String group, int startAt) {
        return sendAsync(requestBuilder(URL_GROUP_USER, group, startAt).GET(), User.class);
    }

    @Override
    public CompletableFuture<List<User>> getUsers() {
        return sendAsync(requestBuilder(URL_USERS).GET(), new TypeReference<>() {});
    }

    @Override
    public CompletableFuture<InputStream> getAvatar() {
        return sendAsync(requestBuilder(URL_AVATAR).GET());
    }

    @Override
    public CompletableFuture<User> updateUser(User user) {
        return sendAsync(requestBuilder(URL_USER).PUT(body(user)), User.class);
    }

    @Override
    public CompletableFuture<Void> deleteUser() {
        return sendAsync(requestBuilder(URL_USER).DELETE(), Void.class);
    }

    @Override
    public CompletableFuture<Void> uploadAvatar(File... files) throws IOException {
        return sendAsync(requestBuilder(URL_AVATAR)
                .setHeader(HEADER_CONTENT_TYPE, "multipart/form-data; boundary=" + BOUNDARY)
                .POST(mimeMultipartData(multipartWithFiles(files), BOUNDARY, UTF_8)), Void.class);
    }

    @Override
    public CompletableFuture<Void> updatePreferences(Map<String, String> preferences) {
        return sendAsync(requestBuilder(URL_PREFERENCES)
                .setHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_FORM)
                .POST(formData(preferences)), Void.class);
    }

    @Override
    public ResponseException responseException(String method, String url, int code, @Nullable String body) {
        return super.responseException(method, url, code, deserialize(body, String.class));
    }

}

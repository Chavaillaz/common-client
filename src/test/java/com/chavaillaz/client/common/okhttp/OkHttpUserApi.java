package com.chavaillaz.client.common.okhttp;

import static com.chavaillaz.client.common.okhttp.OkHttpUtils.formData;
import static com.chavaillaz.client.common.okhttp.OkHttpUtils.multipartWithFiles;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import okhttp3.OkHttpClient;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;

import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.Authentication;

public class OkHttpUserApi extends AbstractOkHttpClient implements UserApi {

    public OkHttpUserApi(OkHttpClient client, String baseUrl, Authentication authentication) {
        super(client, baseUrl, authentication);
    }

    @Override
    public CompletableFuture<User> getUser() {
        return sendAsync(requestBuilder(URL_USER).get(), User.class);
    }

    @Override
    public CompletableFuture<User> getUserAt(String url) {
        return sendAsync(requestBuilder(url).get(), User.class);
    }

    @Override
    public CompletableFuture<User> getGroupUser(String group, int startAt) {
        return sendAsync(requestBuilder(URL_GROUP_USER, group, startAt).get(), User.class);
    }

    @Override
    public CompletableFuture<List<User>> getUsers() {
        return sendAsync(requestBuilder(URL_USERS).get(), new TypeReference<>() {});
    }

    @Override
    public CompletableFuture<InputStream> getAvatar() {
        return sendAsync(requestBuilder(URL_AVATAR).get());
    }

    @Override
    public CompletableFuture<User> updateUser(User user) {
        return sendAsync(requestBuilder(URL_USER).put(body(user)), User.class);
    }

    @Override
    public CompletableFuture<Void> deleteUser() {
        return sendAsync(requestBuilder(URL_USER).delete(body()), Void.class);
    }

    @Override
    public CompletableFuture<Void> uploadAvatar(File... files) {
        return sendAsync(requestBuilder(URL_AVATAR).post(multipartWithFiles(files)), Void.class);
    }

    @Override
    public CompletableFuture<Void> updatePreferences(Map<String, String> preferences) {
        return sendAsync(requestBuilder(URL_PREFERENCES).post(formData(preferences)), Void.class);
    }

    @Override
    public ResponseException responseException(String method, String url, int code, @Nullable String body) {
        return super.responseException(method, url, code, deserialize(body, String.class));
    }

}

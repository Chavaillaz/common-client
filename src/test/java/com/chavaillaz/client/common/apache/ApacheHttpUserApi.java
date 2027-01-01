package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.formData;
import static com.chavaillaz.client.common.apache.ApacheHttpUtils.multipartWithFiles;
import static org.apache.hc.client5.http.async.methods.SimpleRequestBuilder.delete;
import static org.apache.hc.client5.http.async.methods.SimpleRequestBuilder.get;
import static org.apache.hc.client5.http.async.methods.SimpleRequestBuilder.post;
import static org.apache.hc.client5.http.async.methods.SimpleRequestBuilder.put;
import static org.apache.hc.core5.http.ContentType.APPLICATION_JSON;

import java.io.File;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;

import com.chavaillaz.client.common.exception.ResponseException;
import com.chavaillaz.client.common.model.User;
import com.chavaillaz.client.common.model.UserApi;
import com.chavaillaz.client.common.security.Authentication;

public class ApacheHttpUserApi extends AbstractApacheHttpClient implements UserApi {

    public ApacheHttpUserApi(CloseableHttpAsyncClient client, String baseUrl, Authentication authentication) {
        super(client, baseUrl, authentication);
    }

    @Override
    public CompletableFuture<User> getUser() {
        return sendAsync(requestBuilder(get(), URL_USER), User.class);
    }

    @Override
    public CompletableFuture<User> getUserAt(String url) {
        return sendAsync(requestBuilder(get(), url), User.class);
    }

    @Override
    public CompletableFuture<User> getGroupUser(String group, int startAt) {
        return sendAsync(requestBuilder(get(), URL_GROUP_USER, group, startAt), User.class);
    }

    @Override
    public CompletableFuture<List<User>> getUsers() {
        return sendAsync(requestBuilder(get(), URL_USERS), new TypeReference<>() {});
    }

    @Override
    public CompletableFuture<InputStream> getAvatar() {
        return sendAsync(requestBuilder(get(), URL_AVATAR));
    }

    @Override
    public CompletableFuture<User> updateUser(User user) {
        return sendAsync(requestBuilder(put(), URL_USER).setBody(serialize(user), APPLICATION_JSON), User.class);
    }

    @Override
    public CompletableFuture<Void> deleteUser() {
        return sendAsync(requestBuilder(delete(), URL_USER), Void.class);
    }

    @Override
    public CompletableFuture<Void> uploadAvatar(File... files) {
        return sendAsync(requestBuilder(post(), URL_AVATAR), multipartWithFiles(files), Void.class);
    }

    @Override
    public CompletableFuture<Void> updatePreferences(Map<String, String> preferences) {
        return sendAsync(requestBuilder(post(), URL_PREFERENCES)
                .setHeader(HEADER_CONTENT_TYPE, HEADER_CONTENT_FORM)
                .addParameters(formData(preferences)), Void.class);
    }

    @Override
    public ResponseException responseException(String method, String url, int code, @Nullable String body) {
        return super.responseException(method, url, code, deserialize(body, String.class));
    }

}

package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static com.chavaillaz.client.common.apache.ApacheHttpUtils.multipartWithFiles;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.hc.core5.http.ContentType.APPLICATION_JSON;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import org.apache.hc.client5.http.async.methods.SimpleRequestBuilder;
import org.apache.hc.client5.http.impl.async.CloseableHttpAsyncClient;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.util.Timeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@WireMockTest
@DisplayName("ApacheHttpUtils")
class ApacheHttpUtilsTest {

    @Test
    @DisplayName("Limits the silence of a service to 30 seconds")
    void testDefaultSocketTimeout(WireMockRuntimeInfo wiremock) throws Exception {
        HttpClientContext context = HttpClientContext.create();
        try (CloseableHttpAsyncClient client = defaultHttpClientBuilder(null).build()) {
            client.start();
            client.execute(SimpleRequestBuilder.get(wiremock.getHttpBaseUrl()).build(), context, null).get();
        }

        assertThat(context.getEndpointDetails().getSocketTimeout()).isEqualTo(Timeout.ofSeconds(30));
    }

    @Test
    @DisplayName("Lets a request wait for a connection as long as the ones before it take")
    void testDefaultConnectionRequestTimeout(WireMockRuntimeInfo wiremock) throws Exception {
        HttpClientContext context = HttpClientContext.create();
        try (CloseableHttpAsyncClient client = defaultHttpClientBuilder(null).build()) {
            client.start();
            client.execute(SimpleRequestBuilder.get(wiremock.getHttpBaseUrl()).build(), context, null).get();
        }

        assertThat(context.getRequestConfigOrDefault().getConnectionRequestTimeout()).isEqualTo(Timeout.DISABLED);
    }

    @Test
    @DisplayName("Tells the type of a part added to the files")
    void testMultipartWithJson() throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();

        multipartWithFiles().addTextBody("user", "{}", APPLICATION_JSON).build().writeTo(body);

        assertThat(body.toString(UTF_8)).contains("Content-Type: application/json");
    }

}

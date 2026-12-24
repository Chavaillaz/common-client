package com.chavaillaz.client.common.apache;

import static com.chavaillaz.client.common.apache.ApacheHttpUtils.defaultHttpClientBuilder;
import static org.assertj.core.api.Assertions.assertThat;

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

}

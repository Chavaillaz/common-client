package com.chavaillaz.client.common.utility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("ProxyConfiguration")
class ProxyConfigurationTest {

    private final String URL = "https://proxy.mycompany.com:8443";

    @Test
    @DisplayName("Reads the scheme, the host and the port of a URL")
    void testFromUrl() {
        ProxyConfiguration proxy = ProxyConfiguration.from(URL);
        assertThat(proxy).isNotNull();
        assertThat(proxy.getUrl()).isEqualTo(URL);
        assertThat(proxy.getScheme()).isEqualTo("https");
        assertThat(proxy.getHost()).isEqualTo("proxy.mycompany.com");
        assertThat(proxy.getPort()).isEqualTo(8443);
    }

    @ParameterizedTest
    @CsvSource({
            "http://proxy.mycompany.com, http, proxy.mycompany.com, 80",
            "https://proxy.mycompany.com/, https, proxy.mycompany.com, 443",
            "HTTP://proxy.mycompany.com:3128/path, http, proxy.mycompany.com, 3128",
            "proxy.mycompany.com:3128,, proxy.mycompany.com, 3128",
            "' http://my_proxy:3128 ', http, my_proxy, 3128",
            "http://[::1]:3128, http, [::1], 3128",
            "http://[fe80::1%eth0]:3128, http, [fe80::1%eth0], 3128"
    })
    @DisplayName("Completes the URL of a proxy with the port of its scheme, or takes it without scheme")
    void testFromUrlForms(String url, @Nullable String scheme, String host, int port) {
        ProxyConfiguration proxy = ProxyConfiguration.from(url);

        assertThat(proxy).isEqualTo(ProxyConfiguration.from(scheme, host, port));
        assertThat(ProxyConfiguration.from(proxy.getUrl())).isEqualTo(proxy);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    @DisplayName("Creates no configuration without a URL")
    void testFromMissingUrl(@Nullable String url) {
        assertThat(ProxyConfiguration.from(url)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Not an URL", "proxy.mycompany.com", "socks5://proxy.mycompany.com:1080", "xhttp://proxy.mycompany.com:3128", "http:/proxy.mycompany.com:3128",
            "http://proxy.mycompany.com:0", "http://proxy.mycompany.com:65536", "http://proxy.mycompany.com:99999999999", "http://proxy.mycompany.com:port",
            "http://:3128", "http://::1:3128", "http://"
    })
    @DisplayName("Refuses a URL which is not one of a proxy, without repeating it")
    void testFromWrongUrl(String url) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ProxyConfiguration.from(url))
                .withMessage("Proxy URL not understood: it has to be like http://host:port");
    }

    @Test
    @DisplayName("Refuses a user name, without repeating its password")
    void testFromUserName() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ProxyConfiguration.from("http://chuck:s3cret@proxy.mycompany.com:3128"))
                .withMessage("Proxy with a user name, which is not supported");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ProxyConfiguration.from("chuck:s3cret@proxy.mycompany.com", 3128))
                .withMessage("Proxy with a user name, which is not supported");
    }

    @Test
    @DisplayName("Creates no configuration without a host or a port")
    void testFromMissingHostOrPort() {
        assertThat(ProxyConfiguration.from(null, 8443)).isNull();
        assertThat(ProxyConfiguration.from(" ", 8443)).isNull();
        assertThat(ProxyConfiguration.from("proxy.mycompany.com", null)).isNull();
    }

    @Test
    @DisplayName("Builds the URL of a scheme, a host and a port")
    void testFromSchemeAndHostAndPort() {
        ProxyConfiguration proxy = ProxyConfiguration.from("https", "proxy.mycompany.com", 8443);
        assertThat(proxy).isNotNull();
        assertThat(proxy.getUrl()).isEqualTo(URL);
        assertThat(proxy.getScheme()).isEqualTo("https");
        assertThat(proxy.getHost()).isEqualTo("proxy.mycompany.com");
        assertThat(proxy.getPort()).isEqualTo(8443);
    }

    @Test
    @DisplayName("Builds a URL without scheme from a host and a port")
    void testFromHostAndPort() {
        ProxyConfiguration proxy = ProxyConfiguration.from("proxy.mycompany.com", 8443);
        assertThat(proxy).isNotNull();
        assertThat(proxy.getUrl()).isEqualTo("proxy.mycompany.com:8443");
        assertThat(proxy.getScheme()).isNull();
        assertThat(proxy.getHost()).isEqualTo("proxy.mycompany.com");
        assertThat(proxy.getPort()).isEqualTo(8443);
    }

    @Test
    @DisplayName("Equals a configuration with the same host, port and scheme, and no other one")
    void testEquality() {
        ProxyConfiguration extended = new ProxyConfiguration("https", "proxy.mycompany.com", 8443) {

            @Override
            protected boolean canEqual(@Nullable Object other) {
                return getClass().isInstance(other);
            }

        };

        assertThat(ProxyConfiguration.from(URL))
                .isEqualTo(ProxyConfiguration.from("https", "proxy.mycompany.com", 8443))
                .hasSameHashCodeAs(ProxyConfiguration.from("https", "proxy.mycompany.com", 8443))
                .hasToString("ProxyConfiguration(host=proxy.mycompany.com, port=8443, scheme=https)")
                .isNotEqualTo(ProxyConfiguration.from("https", "other.mycompany.com", 8443))
                .isNotEqualTo(ProxyConfiguration.from("https", "proxy.mycompany.com", 443))
                .isNotEqualTo(ProxyConfiguration.from("proxy.mycompany.com", 8443))
                .isNotEqualTo(extended)
                .isNotEqualTo(URL);
    }

}

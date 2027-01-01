package com.chavaillaz.client.common.security;

import static com.chavaillaz.client.common.utility.Utils.readInputStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("PasswordAuthentication")
class PasswordAuthenticationTest {

    @Test
    @DisplayName("Fills a basic authorization header, and no cookie")
    void testPasswordAuthentication() {
        PasswordAuthentication authentication = new PasswordAuthentication("User", "Password");
        assertThat(authentication.getUsername()).isEqualTo("User");
        assertThat(authentication.getPassword()).isEqualTo("Password");

        Map<String, String> headers = new HashMap<>();
        authentication.fillHeaders(headers::put);
        assertThat(headers).containsOnly(entry("Authorization", "Basic VXNlcjpQYXNzd29yZA=="));

        Map<String, String> cookies = new HashMap<>();
        authentication.fillCookies(cookies::put);
        assertThat(cookies).isEmpty();
    }

    @Test
    @DisplayName("Is not an anonymous authentication")
    void testNotAnonymous() {
        assertThat(new PasswordAuthentication("User", "Password")).isNotInstanceOf(AnonymousAuthentication.class);
    }

    @Test
    @DisplayName("Encodes the user name and the password in UTF-8, whatever the default charset of the machine")
    void testCharset() throws IOException {
        // A virtual machine only takes another default charset when it starts
        Process application = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dfile.encoding=US-ASCII",
                "-cp", System.getProperty("java.class.path"),
                Application.class.getName())
                .redirectErrorStream(true)
                .start();

        assertThat(readInputStream(application.getInputStream())).contains("Basic Wm/Dqzpww6Rzc3fDtnJk");
    }

    /**
     * Prints the header of a user name and a password outside ASCII.
     */
    static final class Application {

        public static void main(String[] args) {
            new PasswordAuthentication("Zoë", "pässwörd").fillHeaders((name, value) -> System.out.print(value));
        }

    }

}

package io.github.cn3shy.dounai.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.github.cn3shy.dounai.config.DounaiServerPorts;

class HttpsRedirectFilterTest {

    private static HttpsRedirectFilter filter(boolean tls, int plainPort) {
        return new HttpsRedirectFilter(new DounaiServerPorts(8443, plainPort, tls));
    }

    @Test
    void plainRequestIsRedirectedToHttps() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin/");
        request.setServerPort(8088);
        request.setLocalPort(8088);
        request.setRemoteAddr("203.0.113.9");
        request.addHeader("Host", "dounai.chat:8088");
        request.setQueryString("a=1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter(true, 8088).doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(308);
        assertThat(response.getHeader("Location")).isEqualTo("https://dounai.chat/admin/?a=1");
    }

    @Test
    void healthzAndAcmePassThrough() throws Exception {
        for (String path : new String[]{"/healthz", "/.well-known/acme-challenge/token"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.setRemoteAddr("203.0.113.9");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
                @Override
                protected void service(jakarta.servlet.http.HttpServletRequest req,
                                        jakarta.servlet.http.HttpServletResponse res) {
                    res.setStatus(200);
                }
            });

            filter(true, 8088).doFilter(request, response, chain);

            assertThat(response.getStatus()).as(path).isEqualTo(200);
            assertThat(response.getHeader("Location")).as(path).isNull();
        }
    }

    @Test
    void loopbackSelfCallIsNotRedirected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/chat/completions");
        request.setRemoteAddr("127.0.0.1");
        request.setContentType("application/json");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
            @Override
            protected void service(jakarta.servlet.http.HttpServletRequest req,
                                    jakarta.servlet.http.HttpServletResponse res) {
                res.setStatus(200);
            }
        });

        filter(true, 8088).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void tlsDisabledNeverRedirects() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.setRemoteAddr("203.0.113.9");
        request.addHeader("Host", "dounai.chat");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
            @Override
            protected void service(jakarta.servlet.http.HttpServletRequest req,
                                    jakarta.servlet.http.HttpServletResponse res) throws java.io.IOException {
                res.setContentType("text/plain");
                res.getOutputStream().write("ok".getBytes(StandardCharsets.UTF_8));
            }
        });

        filter(false, 0).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Location")).isNull();
        assertThat(response.getContentAsString()).isEqualTo("ok");
    }
}

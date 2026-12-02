package io.github.cn3shy.dounai.config;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * TLS 开启时额外挂一个明文连接器（dounai.http-port），只做三件事：
 * 健康检查、ACME HTTP-01 验证、其余请求 308 跳转到 HTTPS（见 HttpsRedirectFilter）。
 * 豆奶页 /api/chat 对网关的自调用也走它，避免绕一圈 TLS 证书校验。
 * TLS 关闭时不挂，主端口本身就是明文。
 */
@Configuration
public class PlainHttpConfig {

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> plainHttpConnector(
            ServerProperties server, DounaiServerPorts ports) {
        return factory -> {
            if (!ports.tlsEnabled() || ports.configuredPlainHttp() <= 0) return;
            Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            connector.setPort(ports.configuredPlainHttp());
            if (server.getAddress() != null) connector.setProperty("address", server.getAddress().getHostAddress());
            factory.addAdditionalTomcatConnectors(connector);
        };
    }
}

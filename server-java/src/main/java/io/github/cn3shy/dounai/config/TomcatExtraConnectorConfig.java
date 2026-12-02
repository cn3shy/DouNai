package io.github.cn3shy.dounai.config;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 同一个 Spring Boot 进程额外监听豆奶端口（默认 127.0.0.1:8099）。 */
@Configuration
public class TomcatExtraConnectorConfig {

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> dounaiConnector(DounaiProperties properties) {
        return factory -> {
            DounaiProperties.Page page = properties.page();
            if (page == null || !page.enabled()) return;
            Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            connector.setPort(page.port());
            connector.setProperty("address", page.host());
            factory.addAdditionalTomcatConnectors(connector);
        };
    }
}

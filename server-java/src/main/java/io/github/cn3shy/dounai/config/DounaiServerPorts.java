package io.github.cn3shy.dounai.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 进程实际监听的端口。TLS 开启时：server.port 是 HTTPS，dounai.http-port 是明文；
 * TLS 关闭时只有 server.port 一个明文口。
 */
@Component
public class DounaiServerPorts {
    /** 明文连接器配置键；0 表示不挂明文连接器。 */
    public static final String HTTP_PORT_PROPERTY = "dounai.http-port";

    private final int tlsPort;
    private final int configuredPlainHttp;
    private final boolean tlsEnabled;

    public DounaiServerPorts(@Value("${server.port:8088}") int serverPort,
                             @Value("${" + HTTP_PORT_PROPERTY + ":0}") int plainHttp,
                             @Value("${server.ssl.enabled:false}") boolean tlsEnabled) {
        this.tlsPort = serverPort;
        this.configuredPlainHttp = plainHttp;
        this.tlsEnabled = tlsEnabled;
    }

    public boolean tlsEnabled() {
        return tlsEnabled;
    }

    /** 配置里的 dounai.http-port 原值（0 = 未配置）。 */
    public int configuredPlainHttp() {
        return configuredPlainHttp;
    }

    /** 进程内自调用（豆奶 → 网关）应该用的明文端口。 */
    public int plainHttp() {
        return tlsEnabled && configuredPlainHttp > 0 ? configuredPlainHttp : tlsPort;
    }
}

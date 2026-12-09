package com.unihh.iot.gateway.config;

import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.util.concurrent.TimeUnit;

/**
 * @Description RestTemplate配置类
 * @Author sq
 * @Version 1.0
 * @Create 2026/12/8 20:27
 * @ClassName RestTemplateConfig
 */
@Configuration
public class RestTemplateConfig {

    @Value("${unihh.gateway.http.connect-timeout:3000}")
    private int connectTimeout;

    @Value("${unihh.gateway.http.read-timeout:8000}")
    private int readTimeout;

    @Value("${unihh.gateway.http.max-total:200}")
    private int maxTotal;

    @Value("${unihh.gateway.http.max-per-route:50}")
    private int maxPerRoute;

    /**
     * 网关转发专用 RestTemplate
     * 核心：setValidateAfterInactivity(5000) 在复用空闲连接前先验活，
     * 避免把 admin 端已关闭的 Keep-Alive 死连接取出来发请求。
     */
    @Bean("gatewayProxyRestTemplate")
    public RestTemplate gatewayProxyRestTemplate() {
        PoolingHttpClientConnectionManager cm = new PoolingHttpClientConnectionManager();
        cm.setMaxTotal(maxTotal);
        cm.setDefaultMaxPerRoute(maxPerRoute);
        cm.setValidateAfterInactivity(5000);

        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(cm)
                .evictIdleConnections(30, TimeUnit.SECONDS)
                .evictExpiredConnections()
                .build();

        HttpComponentsClientHttpRequestFactory factory =
                new HttpComponentsClientHttpRequestFactory(httpClient);
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        return new RestTemplate(factory);
    }
}

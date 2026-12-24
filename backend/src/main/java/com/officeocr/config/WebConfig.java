package com.officeocr.config;

import io.netty.channel.ChannelOption;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties properties;

    public WebConfig(AppProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = properties.cors().allowedOrigins().toArray(String[]::new);
        registry.addMapping("/api/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", "X-Session-Token");
    }

    @Bean
    public WebClient ocrWebClient() {
        int connectMs = properties.ocrService().connectTimeoutMs();
        int requestMs = properties.ocrService().requestTimeoutMs();

        // Prevent Reactor Netty from reusing stale idle sockets closed by Python Uvicorn (default keep-alive = 5s).
        ConnectionProvider pool = ConnectionProvider.builder("ocr-service-pool")
                .maxConnections(32)
                .maxIdleTime(Duration.ofSeconds(3))
                .maxLifeTime(Duration.ofSeconds(30))
                .pendingAcquireTimeout(Duration.ofSeconds(10))
                .evictInBackground(Duration.ofSeconds(5))
                .build();

        HttpClient httpClient = HttpClient.create(pool)
                .keepAlive(false)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectMs)
                .responseTimeout(Duration.ofMillis(requestMs));

        return WebClient.builder()
                .baseUrl(properties.ocrService().baseUrl())
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
    }
}


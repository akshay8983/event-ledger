package com.eventledger.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.web.client.RestTemplate;
import org.slf4j.MDC;
import java.time.Duration;
import java.util.UUID;

@Configuration
public class RestClientConfig {

    @Value("${account-service.base-url}")
    private String accountServiceBaseUrl;

    @Bean
    public RestTemplate accountServiceRestTemplate(RestTemplateBuilder builder) {
        return builder
                .rootUri(accountServiceBaseUrl)
                .connectTimeout(Duration.ofSeconds(2))
                .readTimeout(Duration.ofSeconds(3))
                .additionalInterceptors(tracingInterceptor())
                .build();
    }

    private ClientHttpRequestInterceptor tracingInterceptor() {
        return (request, body, execution) -> {
            String traceId = MDC.get("traceId");
            if (traceId == null || traceId.isEmpty()) {
                traceId = UUID.randomUUID().toString().replace("-", "");
            }
            request.getHeaders().add("X-Trace-Id", traceId);

            String spanId = MDC.get("spanId");
            if (spanId != null) {
                request.getHeaders().add("X-Span-Id", spanId);
            }

            return execution.execute(request, body);
        };
    }
}

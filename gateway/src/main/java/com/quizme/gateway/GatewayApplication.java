package com.quizme.gateway;

import com.quizme.AppProperties;
import com.quizme.gateway.auth.AddAccessTokenCookieFilter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import javax.net.ssl.SSLContext;
import java.net.http.HttpClient;

import static org.springframework.cloud.gateway.server.mvc.filter.LoadBalancerFilterFunctions.lb;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;


@EnableDiscoveryClient // for service discovery
@SpringBootApplication(scanBasePackages = {
        "com.quizme.gateway",
        "com.quizme.auth",
        "com.quizme.services"
})
@EnableJpaRepositories(basePackages = "com.quizme.repos")
@EntityScan(basePackages = "com.quizme.entities")
@EnableConfigurationProperties(AppProperties.class)
public class GatewayApplication {

    static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    public RouterFunction<ServerResponse> myRoutes(AddAccessTokenCookieFilter addAccessTokenCookieFilter) {
        return route("my_backend")
                .route(path("/**"), http())
                .filter(lb("quizme")) // default load balancer uses RoundRobin strategy
                .filter(addAccessTokenCookieFilter)
                .build();
    }

    @Bean
    public ClientHttpRequestFactory gatewayClientHttpRequestFactory(SslBundles sslBundles) {
        SSLContext sslContext = sslBundles.getBundle("sslbundle").createSslContext();

        HttpClient httpClient = HttpClient.newBuilder()
                .sslContext(sslContext)
                .build();

        return new JdkClientHttpRequestFactory(httpClient);
    }
}


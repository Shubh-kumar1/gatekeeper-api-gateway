package io.github.shubhkumar1.gatekeeper.management.release;

import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@Profile("releases")
public class ReleaseSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain releaseEndpoints(HttpSecurity http) throws Exception {
        return http.securityMatcher("/console/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll()).build();
    }
}

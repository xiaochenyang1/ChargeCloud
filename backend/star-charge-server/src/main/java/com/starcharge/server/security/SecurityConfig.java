package com.starcharge.server.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.common.ApiResponse;
import java.io.IOException;
import javax.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {
    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, AdminTokens tokens, OwnerTokens owners, JdbcTemplate db, ObjectMapper json)
            throws Exception {
        http.csrf().disable().requestCache().disable().logout().disable()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS);
        http.authorizeRequests()
                .antMatchers(HttpMethod.POST, "/api/v1/admin/login", "/api/v1/owners/codes", "/api/v1/owners/registration",
                        "/api/v1/payments/alipay/notify", "/api/v1/owners/login/password", "/api/v1/owners/login/code", "/api/v1/device-events/*/heartbeat", "/api/v1/device-events/*/meter",
                        "/api/v1/stations/nearby").permitAll()
                .antMatchers(HttpMethod.GET, "/api/v1/membership-plans", "/api/v1/membership-levels", "/ws/v1/owner-meter", "/api/v1/stations", "/api/v1/stations/*/current-price", "/api/v1/stations/*/details", "/api/v1/scan/guns/*", "/actuator/health", "/v3/api-docs",
                        "/v3/api-docs.yaml", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                .antMatchers("/error").permitAll()
                .antMatchers("/api/v1/admin/**", "/api/v1/owners/**").authenticated()
                .anyRequest().denyAll();
        http.exceptionHandling()
                .authenticationEntryPoint((req, res, ex) -> {
                    res.setHeader("WWW-Authenticate", "Bearer");
                    writeError(res, json, 401, "UNAUTHORIZED", req.getRequestURI().startsWith("/api/v1/owners/") ? "请先登录车主账号" : "请先登录后台");
                })
                .accessDeniedHandler((req, res, ex) -> writeError(res, json, 403, "FORBIDDEN", "无访问权限"));
        http.addFilterBefore(new AccountBearerFilter(tokens, owners, db), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void writeError(HttpServletResponse response, ObjectMapper json, int status,
                                   String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getOutputStream(), ApiResponse.error(code, message));
    }
}

package com.starcharge.server.security;

import com.auth0.jwt.exceptions.JWTVerificationException;
import java.io.IOException;
import java.util.Collections;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

class AdminBearerFilter extends OncePerRequestFilter {
    private final AdminTokens tokens;
    private final JdbcTemplate db;
    private final AntPathRequestMatcher adminPath = new AntPathRequestMatcher("/api/v1/admin/**");
    private final AntPathRequestMatcher login = new AntPathRequestMatcher("/api/v1/admin/login", "POST");

    AdminBearerFilter(AdminTokens tokens, JdbcTemplate db) {
        this.tokens = tokens;
        this.db = db;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !adminPath.matches(request) || login.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String header = request.getHeader("Authorization");
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            try {
                long id = tokens.verify(header.substring(7));
                Integer enabled = db.queryForObject(
                        "SELECT COUNT(*) FROM sys_admin WHERE id = ? AND enabled = TRUE", Integer.class, id);
                if (enabled != null && enabled == 1) {
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(id, null, Collections.emptyList()));
                }
            } catch (JWTVerificationException invalid) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}

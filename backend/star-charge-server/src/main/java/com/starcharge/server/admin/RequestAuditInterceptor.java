package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorRequestAudit.ErrorKind;
import com.starcharge.server.admin.OperatorRequestAudit.Method;
import java.security.Principal;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Component
class RequestAuditInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    private static final Logger LOG = LoggerFactory.getLogger(RequestAuditInterceptor.class);
    private static final String EVENT = RequestAuditInterceptor.class.getName() + ".event";
    private static final String OPERATOR = "/api/v1/admin/operators/{tenantId}";
    private static final String STATION = "/api/v1/admin/stations/";
    private final OperatorRequestAudit audit;

    RequestAuditInterceptor(OperatorRequestAudit audit) { this.audit = audit; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/admin/operators/**", "/api/v1/admin/stations/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Principal principal = request.getUserPrincipal();
        Object mapping = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(handler instanceof HandlerMethod) || !(principal instanceof Authentication) || !(mapping instanceof String)
                || !(variables instanceof Map) || request.getAttribute(EVENT) != null) return true;
        Authentication actor = (Authentication) principal;
        if (!actor.isAuthenticated() || !(actor.getPrincipal() instanceof Long)) return true;
        String route = (String) mapping;
        if (route.equals(OPERATOR + "/request-audit") || route.equals(OPERATOR + "/operation-audit")
                || route.equals(OPERATOR + "/login-audit")) return true;
        String scope = matches(route, OPERATOR) ? "tenantId" : matches(route, STATION + "{stationId}") ? "stationId"
                : matches(route, STATION + "{id}") ? "id" : null;
        if (scope == null || route.length() > 255) return true;
        try {
            Method method = Method.valueOf(request.getMethod());
            Object value = ((Map<?, ?>) variables).get(scope);
            if (!(value instanceof String)) return true;
            long scopeId = Long.parseLong((String) value);
            if (scopeId <= 0) return true;
            long started = System.nanoTime();
            Long tenant = audit.authorizedTenant((Long) actor.getPrincipal(), !"tenantId".equals(scope), scopeId);
            if (tenant != null) request.setAttribute(EVENT, new Event(tenant, method, route, started));
        } catch (IllegalArgumentException unsupported) {
            return true;
        } catch (DataAccessException unavailable) {
            LOG.warn("Unable to resolve request audit scope");
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception failure) {
        Event event = (Event) request.getAttribute(EVENT);
        if (event == null) return;
        request.removeAttribute(EVENT);
        int status = response.getStatus();
        if (failure != null && status < 500) status = 500;
        if (status < 100 || status > 599) return;
        ErrorKind error = failure != null ? ErrorKind.UNHANDLED_EXCEPTION : status >= 500 ? ErrorKind.SERVER_ERROR : null;
        try {
            audit.record(event.tenant, event.method, event.route, status,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - event.started), error);
        } catch (DataAccessException unavailable) {
            LOG.warn("Unable to write request audit record");
        }
    }

    private static boolean matches(String route, String prefix) {
        return route.equals(prefix) || route.startsWith(prefix + "/");
    }

    private static final class Event {
        final long tenant, started;
        final Method method;
        final String route;

        Event(long tenant, Method method, String route, long started) {
            this.tenant = tenant;
            this.method = method;
            this.route = route;
            this.started = started;
        }
    }
}

package dev.secondpost.limits;

import dev.secondpost.tenants.Caller;
import dev.secondpost.web.Failures;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stops a tenant that asks for more than its share, after its key was checked and before anything is done. Not even the
 * body is read, so requests that are too large count as well.
 */
@Component
@Order(0)
class RateLimits extends OncePerRequestFilter {

    private static final String MESSAGES = "/v1/messages";

    private final RateLimiter limiter;
    private final LimitProperties properties;
    private final JsonMapper json;

    RateLimits(RateLimiter limiter, LimitProperties properties, JsonMapper json) {
        this.limiter = limiter;
        this.properties = properties;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        Duration wait = who != null && who.getPrincipal() instanceof Caller caller
                ? take(caller.tenant(), request)
                : Duration.ZERO;
        if (wait.isZero()) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(
                HttpHeaders.RETRY_AFTER, Long.toString(wait.plusMillis(999).toSeconds()));
        Failures.write(
                json,
                response,
                HttpStatus.TOO_MANY_REQUESTS,
                "rate_limited",
                "Too many requests. Nothing was done, try again later.");
    }

    private Duration take(long tenant, HttpServletRequest request) {
        // The service may run below a path of its own.
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return request.getMethod().equals("POST") && path.equals(MESSAGES)
                ? limiter.take(tenant, "messages", properties.messages())
                : limiter.take(tenant, "other", properties.other());
    }
}

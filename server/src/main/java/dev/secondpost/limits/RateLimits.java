package dev.secondpost.limits;

import dev.secondpost.tenants.Caller;
import dev.secondpost.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Stops a tenant that asks for more than its share, after its key was checked and before anything is done. */
@Component
class RateLimits implements HandlerInterceptor, WebMvcConfigurer {

    private static final String MESSAGES = "/v1/messages";

    private final RateLimiter limiter;
    private final LimitProperties properties;

    RateLimits(RateLimiter limiter, LimitProperties properties) {
        this.limiter = limiter;
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/v1/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Authentication who = SecurityContextHolder.getContext().getAuthentication();
        if (who == null || !(who.getPrincipal() instanceof Caller caller)) {
            return true;
        }
        boolean sends =
                request.getMethod().equals("POST") && request.getRequestURI().equals(MESSAGES);
        Duration wait = sends
                ? limiter.take(caller.tenant(), "messages", properties.messages())
                : limiter.take(caller.tenant(), "other", properties.other());
        if (wait.isZero()) {
            return true;
        }
        response.setHeader(
                HttpHeaders.RETRY_AFTER, Long.toString(wait.plusMillis(999).toSeconds()));
        throw new ApiException(
                HttpStatus.TOO_MANY_REQUESTS, "rate_limited", "Too many requests. Nothing was done, try again later.");
    }
}

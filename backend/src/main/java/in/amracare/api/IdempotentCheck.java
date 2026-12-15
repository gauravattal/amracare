package in.amracare.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Refuses calls to @Idempotent controller methods that have no Idempotency-Key header. */
@Configuration
class IdempotentCheck implements WebMvcConfigurer, HandlerInterceptor {
    @Override public void addInterceptors(InterceptorRegistry registry) { registry.addInterceptor(this); }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        if (handler instanceof HandlerMethod m && m.hasMethodAnnotation(Idempotent.class)
                && (req.getHeader(IdempotencyFilter.HEADER) == null || req.getHeader(IdempotencyFilter.HEADER).isBlank()))
            throw new IdempotencyKeyRequired();
        return true;
    }
}

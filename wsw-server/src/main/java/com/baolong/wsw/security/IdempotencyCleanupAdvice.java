package com.baolong.wsw.security;

import com.baolong.wsw.common.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * 幂等记录的失败清理。
 *
 * <p>{@link IdempotentInterceptor} 在请求进来时先插入 {@code idem_record}，用它挡住重复提交。
 * 但业务失败（参数错、余额不足、状态冲突……）时如果记录不删，用户用同一个
 * {@code Idempotency-Key} 重试会被永远判成「重复提交」。这里在响应体写回前检查业务码：
 * 非 0 就把本次记录删掉，让失败请求可以重试；成功请求保持记录，继续防连点。
 */
@Slf4j
@ControllerAdvice
@RequiredArgsConstructor
public class IdempotencyCleanupAdvice implements ResponseBodyAdvice<Object> {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof Result<?> result) || result.code() == 0) {
            return body;
        }
        if (!(request instanceof ServletServerHttpRequest servletRequest)) {
            return body;
        }
        Object key = servletRequest.getServletRequest().getAttribute(IdempotentInterceptor.IDEM_KEY_ATTR);
        Object userId = servletRequest.getServletRequest().getAttribute(IdempotentInterceptor.IDEM_USER_ATTR);
        if (!(key instanceof String idemKey) || idemKey.isBlank()) {
            return body;
        }
        try {
            if (userId instanceof Long uid) {
                jdbcTemplate.update("DELETE FROM idem_record WHERE idem_key = ? AND user_id = ?", idemKey, uid);
            } else {
                jdbcTemplate.update("DELETE FROM idem_record WHERE idem_key = ?", idemKey);
            }
        } catch (Exception e) {
            log.warn("清理失败的幂等记录出错: key={}", idemKey, e);
        }
        return body;
    }
}

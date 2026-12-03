package com.diadiet.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一异常出口。
 * <p>
 * 关键决定：把 {@link IllegalArgumentException} 的 message <b>原样返回</b>。
 * 因为在医学场景里，"血糖 126 mmol/L 超出合理范围，请检查单位"这句提示本身就是产品功能的一部分——
 * 换成笼统的 "参数错误" 反而让用户没法自查。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    /** 认证错误：status + code 都由 AuthException 带出来，前端按 code 分支。 */
    @ExceptionHandler(com.diadiet.auth.AuthException.class)
    public ResponseEntity<Map<String, Object>> auth(com.diadiet.auth.AuthException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getCode());
        body.put("message", e.getMessage());
        return ResponseEntity.status(e.getStatus()).body(body);
    }

    /**
     * 路径不存在：Spring 会抛 NoResourceFoundException，落到通用处理器就变成
     * 500 internal_error —— 打开 http://127.0.0.1:8080/ 看到 "No static resource ."
     * 就是这条路径。这里改成 404，并把"该怎么打开"写清楚。
     */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "not_found");
        body.put("message", "这个地址没有页面或接口。前端在 ../deploy_full（或 ./deploy_full）；纯 API 请用 /api/status");
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    /** 请求体不是合法 JSON：这是客户端的问题，不该报 500。 */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> badJson(Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "bad_json");
        body.put("message", "请求体不是合法 JSON");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "invalid_input");
        body.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> internal(Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "internal_error");
        body.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }
}

package com.diadiet.auth;

/** 带 HTTP 状态码的认证错误：前端按 code 分支，不靠猜文案。 */
public class AuthException extends RuntimeException {

    private final int status;
    private final String code;

    public AuthException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
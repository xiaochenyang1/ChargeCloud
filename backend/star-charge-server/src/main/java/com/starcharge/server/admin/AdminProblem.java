package com.starcharge.server.admin;

import org.springframework.http.HttpStatus;

public class AdminProblem extends RuntimeException {
    public final HttpStatus status;
    public final String code;

    public AdminProblem(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static AdminProblem notFound() {
        return new AdminProblem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "记录不存在或未获授权");
    }
}

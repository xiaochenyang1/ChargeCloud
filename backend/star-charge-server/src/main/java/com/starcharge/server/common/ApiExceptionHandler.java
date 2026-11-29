package com.starcharge.server.common;

import com.starcharge.server.admin.AdminProblem;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import javax.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler({ConstraintViolationException.class, MethodArgumentTypeMismatchException.class,
            MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    public ApiResponse<Void> invalidParameter() {
        return ApiResponse.error("INVALID_PARAMETER", "请求参数格式或取值范围有误");
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> oversizedFile() {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.error("FILE_TOO_LARGE", "上传文件超过大小限制"));
    }

    @ExceptionHandler(AdminProblem.class)
    public ResponseEntity<ApiResponse<Void>> adminProblem(AdminProblem problem) {
        return ResponseEntity.status(problem.status).body(ApiResponse.error(problem.code, problem.getMessage()));
    }

    @ResponseStatus(HttpStatus.CONFLICT)
    @ExceptionHandler(DuplicateKeyException.class)
    public ApiResponse<Void> duplicate() {
        return ApiResponse.error("ALREADY_EXISTS", "账号或编号已被使用");
    }

    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    @ExceptionHandler(DataAccessException.class)
    public ApiResponse<Void> databaseFailure(DataAccessException error) {
        LOG.error("Database operation failed", error);
        return ApiResponse.error("DATABASE_ERROR", "数据库访问失败");
    }
}

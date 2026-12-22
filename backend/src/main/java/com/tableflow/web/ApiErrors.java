package com.tableflow.web;

import java.util.Map;

import com.tableflow.service.BusinessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.databind.DatabindException;

@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorBody> businessError(BusinessException error) {
        return ResponseEntity.status(error.status())
                .body(new ErrorBody(error.code(), error.getMessage(), error.details()));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorBody> missingHeader(MissingRequestHeaderException error) {
        return ResponseEntity.badRequest().body(new ErrorBody(
                "MISSING_HEADER", "请求缺少必要的标头。", Map.of("header", error.getHeaderName())));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorBody> unreadableBody(HttpMessageNotReadableException error) {
        if (error.getCause() instanceof DatabindException bindingError
                && bindingError.getPath().stream().anyMatch(entry -> "partySize".equals(entry.getPropertyName()))) {
            return ResponseEntity.badRequest().body(new ErrorBody(
                    "INVALID_PARTY_SIZE", "请填写 1 到 10 之间的整数，超出范围请联系迎宾台。", Map.of()));
        }
        return ResponseEntity.badRequest()
                .body(new ErrorBody("INVALID_JSON", "请检查请求内容和字段格式。", Map.of()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorBody> invalidArgument(MethodArgumentNotValidException error) {
        var field = error.getFieldError();
        Map<String, String> details = field == null ? Map.of() : Map.of("field", field.getField());
        return ResponseEntity.badRequest()
                .body(new ErrorBody("INVALID_INPUT", "请检查填写的内容。", details));
    }

    record ErrorBody(String code, String message, Map<String, String> details) {
    }
}

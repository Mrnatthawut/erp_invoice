package com.businessflow.shared.api;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail conflict(DataIntegrityViolationException exception, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT, "ข้อมูลซ้ำหรือขัดกับข้อกำหนดของระบบ");
        problem.setType(URI.create("https://businessflow.local/problems/data-conflict"));
        problem.setTitle("บันทึกข้อมูลไม่ได้");
        problem.setProperty("code", "DATA_CONFLICT");
        problem.setProperty("traceId", UUID.randomUUID().toString());
        return problem;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail validation(MethodArgumentNotValidException exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "กรุณาตรวจสอบข้อมูลที่กรอก");
        problem.setType(URI.create("https://businessflow.local/problems/validation"));
        problem.setTitle("ข้อมูลไม่ถูกต้อง");
        problem.setProperty("code", "VALIDATION_FAILED");
        problem.setProperty("violations", exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new Violation(error.getField(), error.getDefaultMessage()))
                .toList());
        return problem;
    }

    record Violation(String field, String message) {}
}


package com.reviewflow;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ProblemDetail> status(ResponseStatusException e, HttpServletRequest req) {
    ProblemDetail p =
        ProblemDetail.forStatusAndDetail(
            e.getStatusCode(), e.getReason() == null ? "Request failed" : e.getReason());
    p.setTitle(HttpStatus.valueOf(e.getStatusCode().value()).getReasonPhrase());
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.status(e.getStatusCode()).body(p);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException e, HttpServletRequest req) {
    var details = new LinkedHashMap<String, String>();
    for (FieldError f : e.getBindingResult().getFieldErrors())
      details.putIfAbsent(f.getField(), f.getDefaultMessage());
    ProblemDetail p =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "One or more fields are invalid");
    p.setTitle("Validation failed");
    p.setProperty("fieldErrors", details);
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.badRequest().body(p);
  }

  @ExceptionHandler(ConstraintViolationException.class)
  ResponseEntity<ProblemDetail> constraint(ConstraintViolationException e, HttpServletRequest req) {
    ProblemDetail p =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed");
    p.setTitle("Validation failed");
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.badRequest().body(p);
  }

  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<ProblemDetail> denied(AccessDeniedException e, HttpServletRequest req) {
    ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Access denied");
    p.setTitle("Forbidden");
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.status(HttpStatus.FORBIDDEN).body(p);
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<ProblemDetail> conflict(
      DataIntegrityViolationException e, HttpServletRequest req) {
    ProblemDetail p =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "The request conflicts with existing data");
    p.setTitle("Conflict");
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.status(HttpStatus.CONFLICT).body(p);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> unexpected(Exception e, HttpServletRequest req) {
    log.error("Unhandled API error at {}", req.getRequestURI(), e);
    ProblemDetail p =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    p.setTitle("Internal server error");
    p.setInstance(java.net.URI.create(req.getRequestURI()));
    return ResponseEntity.internalServerError().body(p);
  }
}

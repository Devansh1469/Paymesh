package com.paymesh.ledger.adapter.in.web;

import com.paymesh.ledger.domain.ConflictException;
import com.paymesh.ledger.domain.LedgerValidationException;
import com.paymesh.ledger.domain.NotFoundException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice; //With @RestControllerAdvice, you write the exception-handling logic once, and Spring can apply it across all your REST controller
import org.springframework.web.context.request.WebRequest; //WebRequest provides access to information about the current HTTP request.
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Single place where exceptions become HTTP responses (RFC 9457 problem details).
 * Extending the Spring base class also covers malformed JSON, bad enum values and type mismatches.
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(LedgerValidationException.class)
    ProblemDetail onRuleViolation(LedgerValidationException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Ledger rule violated", ex.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail onNotFound(NotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail onConflict(ConflictException ex) {
        return problem(HttpStatus.CONFLICT, "Conflict", ex.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Invalid request", "Request validation failed");
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage())))
                .toList();
        problem.setProperty("errors", errors);  // added custom property so response can contain both general information and field-specific validation errors.
        return handleExceptionInternal(ex, problem, headers, status, request); //method inherited from ResponseEntityExceptionHandler. It lets Spring create the final HTTP response
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
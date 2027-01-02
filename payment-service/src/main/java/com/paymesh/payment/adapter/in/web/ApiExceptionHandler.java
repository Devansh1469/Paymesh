package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.application.IdempotencyKeyMismatchException;
import com.paymesh.payment.application.PaymentNotFoundException;
import com.paymesh.payment.application.RequestInProgressException;
import com.paymesh.payment.domain.PaymentValidationException;
import com.paymesh.payment.application.rules.RuleNotFoundException;
import com.paymesh.payment.domain.rules.RuleValidationException;
import com.paymesh.payment.application.RefundNotFoundException;
import com.paymesh.payment.domain.refund.RefundNotAllowedException;
import com.paymesh.payment.application.webhook.WebhookConflictException;
import com.paymesh.payment.application.webhook.WebhookNotFoundException;
import com.paymesh.payment.domain.webhook.WebhookValidationException;
import com.paymesh.payment.application.webhook.DeliveryNotFoundException;
import com.paymesh.payment.application.reconciliation.ProviderNotFoundException;
import com.paymesh.payment.application.reconciliation.SettlementNotFoundException;
import com.paymesh.payment.domain.reconciliation.SettlementFormatException;
import com.paymesh.payment.domain.reconciliation.SettlementSourceException;
import com.paymesh.payment.application.reconciliation.BreakConflictException;
import com.paymesh.payment.application.reconciliation.ReconciliationNotFoundException;
import com.paymesh.payment.application.reconciliation.ResolutionNotAllowedException;
import com.paymesh.payment.application.reconciliation.UpstreamUnavailableException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The one place exceptions become HTTP responses (RFC 9457 problem details).
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(PaymentValidationException.class)
    ProblemDetail onRuleViolation(PaymentValidationException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Payment rule violated", ex.getMessage());
    }

    @ExceptionHandler(IdempotencyKeyMismatchException.class)
    ProblemDetail onKeyMismatch(IdempotencyKeyMismatchException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused", ex.getMessage());
    }

    @ExceptionHandler(RequestInProgressException.class)
    ResponseEntity<ProblemDetail> onInProgress(RequestInProgressException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(problem(HttpStatus.CONFLICT, "Request in progress", ex.getMessage()));
    }

    @ExceptionHandler(PaymentNotFoundException.class)
    ProblemDetail onNotFound(PaymentNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(RuleValidationException.class)
    ProblemDetail onRuleInvalid(RuleValidationException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Routing rule invalid", ex.getMessage());
    }

    @ExceptionHandler(RuleNotFoundException.class)
    ProblemDetail onRuleNotFound(RuleNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(RefundNotAllowedException.class)
    ProblemDetail onRefundNotAllowed(RefundNotAllowedException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Refund not allowed", ex.getMessage());
    }

    @ExceptionHandler(RefundNotFoundException.class)
    ProblemDetail onRefundNotFound(RefundNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(WebhookValidationException.class)
    ProblemDetail onWebhookInvalid(WebhookValidationException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Webhook invalid", ex.getMessage());
    }

    @ExceptionHandler(WebhookConflictException.class)
    ProblemDetail onWebhookConflict(WebhookConflictException ex) {
        return problem(HttpStatus.CONFLICT, "Conflict", ex.getMessage());
    }

    @ExceptionHandler(WebhookNotFoundException.class)
    ProblemDetail onWebhookNotFound(WebhookNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(DeliveryNotFoundException.class)
    ProblemDetail onDeliveryNotFound(DeliveryNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(SettlementFormatException.class)
    ProblemDetail onSettlementRejected(SettlementFormatException ex) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "Settlement file rejected", ex.getMessage());
        problem.setProperty("errors", ex.problems());
        problem.setProperty("omitted", ex.omitted());
        return problem;
    }

    @ExceptionHandler(SettlementSourceException.class)
    ProblemDetail onSettlementSource(SettlementSourceException ex) {
        return problem(HttpStatus.BAD_GATEWAY, "Provider unavailable", ex.getMessage());
    }

    @ExceptionHandler({ ProviderNotFoundException.class, SettlementNotFoundException.class })
    ProblemDetail onSettlementNotFound(RuntimeException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(ReconciliationNotFoundException.class)
    ProblemDetail onReconciliationNotFound(ReconciliationNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not found", ex.getMessage());
    }

    @ExceptionHandler(BreakConflictException.class)
    ProblemDetail onBreakConflict(BreakConflictException ex) {
        return problem(HttpStatus.CONFLICT, "Conflict", ex.getMessage());
    }

    @ExceptionHandler(ResolutionNotAllowedException.class)
    ProblemDetail onResolutionNotAllowed(ResolutionNotAllowedException ex) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Not allowed", ex.getMessage());
    }

    @ExceptionHandler(UpstreamUnavailableException.class)
    ProblemDetail onUpstreamUnavailable(UpstreamUnavailableException ex) {
        return problem(HttpStatus.BAD_GATEWAY, "Provider unavailable", ex.getMessage());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = problem(HttpStatus.BAD_REQUEST, "Invalid request", "Request validation failed");
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage())))
                .toList();
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
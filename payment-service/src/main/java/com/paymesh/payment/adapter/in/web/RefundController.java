package com.paymesh.payment.adapter.in.web;

import com.paymesh.common.money.Money;
import com.paymesh.payment.adapter.in.web.RefundApiModels.CreateRefundRequest;
import com.paymesh.payment.adapter.in.web.RefundApiModels.RefundResponse;
import com.paymesh.payment.application.RefundCommand;
import com.paymesh.payment.application.RefundResult;
import com.paymesh.payment.application.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Translation only: HTTP in, use case call, HTTP out. */
@RestController
@Tag(name = "Refunds")
class RefundController {

    private final RefundService service;

    RefundController(RefundService service) {
        this.service = service;
    }

    @PostMapping("/payments/{paymentId}/refunds")
    @Operation(
            summary = "Refund all or part of a payment",
            description = "The refund goes back to the provider that captured the payment. If that provider cannot "
                    + "be reached the refund stays PENDING and is retried in the background: poll GET /refunds/{id}. "
                    + "Safe to retry with the same Idempotency-Key.")
    @ApiResponse(responseCode = "201", description = "New refund finished; the outcome is in `status`")
    @ApiResponse(responseCode = "202", description = "Refund accepted and still PENDING; poll the Location header")
    @ApiResponse(responseCode = "200", description = "Key already used; the original refund is returned")
    @ApiResponse(responseCode = "400", description = "Malformed request or missing Idempotency-Key")
    @ApiResponse(responseCode = "404", description = "No such payment for this merchant")
    @ApiResponse(responseCode = "422", description = "Not a succeeded payment, more than is left to refund, or the key was used for a different request")
    ResponseEntity<RefundResponse> create(
            @PathVariable UUID paymentId,
            @Parameter(description = "Unique per refund request. 1-128 characters of A-Z a-z 0-9 : . _ -")
                    @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateRefundRequest request) {
        RefundResult result = service.create(
                new RefundCommand(idempotencyKey, paymentId, request.merchantId(), Money.ofPaise(request.amountPaise())));
        RefundResponse body = RefundResponse.from(result.refund());
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/refunds/{id}")
                .buildAndExpand(body.id())
                .toUri();
        if (!result.refund().status().isTerminal()) {
            return ResponseEntity.accepted().location(location).header(HttpHeaders.RETRY_AFTER, "2").body(body);
        }
        return result.created()
                ? ResponseEntity.created(location).body(body)
                : ResponseEntity.ok().location(location).body(body);
    }

    @GetMapping("/refunds/{id}")
    @Operation(summary = "Get a refund")
    @ApiResponse(responseCode = "404", description = "No such refund")
    RefundResponse get(@PathVariable UUID id) {
        return RefundResponse.from(service.get(id));
    }

    @GetMapping("/payments/{paymentId}/refunds")
    @Operation(summary = "List a payment's refunds, oldest first")
    @ApiResponse(responseCode = "404", description = "No such payment")
    List<RefundResponse> list(@PathVariable UUID paymentId) {
        return service.listFor(paymentId).stream().map(RefundResponse::from).toList();
    }
}
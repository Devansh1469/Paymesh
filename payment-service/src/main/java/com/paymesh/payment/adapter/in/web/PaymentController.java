package com.paymesh.payment.adapter.in.web;

import com.paymesh.common.money.Money;
import com.paymesh.payment.adapter.in.web.ApiModels.CreatePaymentRequest;
import com.paymesh.payment.adapter.in.web.ApiModels.PaymentResponse;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentResult;
import com.paymesh.payment.application.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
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
@Tag(name = "Payments")
class PaymentController {

    private final PaymentService service;

    PaymentController(PaymentService service) {
        this.service = service;
    }

    /**
     * 201 means a new payment was processed (its outcome is in the body: a FAILED payment is
     * still a successfully created resource). 200 means the Idempotency-Key was already used
     * and the original payment is returned.
     */
    @PostMapping("/payments")
    @Operation(
            summary = "Create a payment",
            description = "Routes the payment across PSPs, failing over when one is unavailable. "
                    + "Safe to retry with the same Idempotency-Key.")
    @ApiResponse(responseCode = "201", description = "New payment processed; the outcome is in `status`")
    @ApiResponse(responseCode = "200", description = "Key already used; the original payment is returned")
    @ApiResponse(responseCode = "400", description = "Malformed request or missing Idempotency-Key")
    @ApiResponse(responseCode = "409", description = "Original request still running; retry after Retry-After")
    @ApiResponse(responseCode = "422", description = "Key reused for a different request, or a payment rule was violated")
    ResponseEntity<PaymentResponse> create(
            @Parameter(description = "Unique per payment request. 1-128 characters of A-Z a-z 0-9 : . _ -")
                    @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request) {
        PaymentResult result = service.create(new CreatePaymentCommand(
                idempotencyKey, request.merchantId(), Money.ofPaise(request.amountPaise()), request.method()));
        PaymentResponse body = PaymentResponse.from(result.view());
        if (!result.created()) {
            return ResponseEntity.ok(body);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping("/payments/{id}")
    @Operation(summary = "Get a payment with its provider attempts")
    @ApiResponse(responseCode = "404", description = "No such payment")
    PaymentResponse get(@PathVariable UUID id) {
        return PaymentResponse.from(service.get(id));
    }
}
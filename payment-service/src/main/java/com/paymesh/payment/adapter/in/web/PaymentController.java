package com.paymesh.payment.adapter.in.web;

import com.paymesh.common.money.Money;
import com.paymesh.payment.adapter.in.web.ApiModels.CreatePaymentRequest;
import com.paymesh.payment.adapter.in.web.ApiModels.PaymentResponse;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentResult;
import com.paymesh.payment.application.PaymentService;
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
    ResponseEntity<PaymentResponse> create(
            @RequestHeader("Idempotency-Key") String idempotencyKey, @Valid @RequestBody CreatePaymentRequest request) {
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
    PaymentResponse get(@PathVariable UUID id) {
        return PaymentResponse.from(service.get(id));
    }
}
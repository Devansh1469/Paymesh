package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.adapter.in.web.WebhookApiModels.CreateEndpointRequest;
import com.paymesh.payment.adapter.in.web.WebhookApiModels.DeliveryResponse;
import com.paymesh.payment.adapter.in.web.WebhookApiModels.EndpointResponse;
import com.paymesh.payment.adapter.in.web.WebhookApiModels.EndpointWithSecretResponse;
import com.paymesh.payment.adapter.in.web.WebhookApiModels.MerchantScope;
import com.paymesh.payment.adapter.in.web.WebhookApiModels.RotateSecretRequest;
import com.paymesh.payment.application.webhook.CreateEndpointCommand;
import com.paymesh.payment.application.webhook.CreatedEndpoint;
import com.paymesh.payment.application.webhook.WebhookDeliveryService;
import com.paymesh.payment.application.webhook.WebhookEndpointService;
import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Translation only: HTTP in, use case call, HTTP out. */
@RestController
@RequestMapping("/webhooks")
@Tag(name = "Webhooks")
class WebhookController {

    private final WebhookEndpointService endpoints;
    private final WebhookDeliveryService deliveries;
    private final Clock clock;

    WebhookController(WebhookEndpointService endpoints, WebhookDeliveryService deliveries, Clock clock) {
        this.endpoints = endpoints;
        this.deliveries = deliveries;
        this.clock = clock;
    }

    @PostMapping("/endpoints")
    @Operation(
            summary = "Register a webhook endpoint",
            description = "Events are sent to the URL, signed with the returned secret. The secret is shown only in this "
                    + "response. Omit eventTypes to receive every event.")
    @ApiResponse(responseCode = "201", description = "Endpoint registered; the response contains its secret")
    @ApiResponse(responseCode = "409", description = "This merchant already has an endpoint for that URL")
    @ApiResponse(responseCode = "422", description = "The URL is not acceptable, an event type is unknown, or the limit is reached")
    ResponseEntity<EndpointWithSecretResponse> create(@Valid @RequestBody CreateEndpointRequest request) {
        CreatedEndpoint created = endpoints.create(
                new CreateEndpointCommand(request.merchantId(), request.url(), request.eventTypes()));
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/webhooks/endpoints")
                .queryParam("merchantId", request.merchantId())
                .build()
                .toUri();
        return ResponseEntity.created(location).body(EndpointWithSecretResponse.from(created.endpoint(), created.secret()));
    }

    @GetMapping("/endpoints")
    @Operation(summary = "List a merchant's webhook endpoints (secrets are never returned)")
    List<EndpointResponse> list(@RequestParam String merchantId) {
        return endpoints.list(merchantId).stream().map(e -> EndpointResponse.from(e, clock.instant())).toList();
    }

    @PostMapping("/endpoints/{id}/rotate-secret")
    @Operation(
            summary = "Issue a new signing secret",
            description = "The previous secret keeps signing alongside the new one for overlapMinutes (default 24 hours), "
                    + "so the new one can be deployed without downtime. The new secret is shown only in this response.")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this merchant")
    @ApiResponse(responseCode = "422", description = "The overlap is outside 1 minute to 7 days")
    EndpointWithSecretResponse rotateSecret(@PathVariable UUID id, @Valid @RequestBody RotateSecretRequest request) {
        Duration overlap = request.overlapMinutes() == null ? null : Duration.ofMinutes(request.overlapMinutes());
        CreatedEndpoint rotated = endpoints.rotateSecret(id, request.merchantId(), overlap);
        return EndpointWithSecretResponse.from(rotated.endpoint(), rotated.secret());
    }

    @PostMapping("/endpoints/{id}/disable")
    @Operation(summary = "Stop sending new events to an endpoint", description = "Events already queued wait until it is enabled again.")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this merchant")
    EndpointResponse disable(@PathVariable UUID id, @Valid @RequestBody MerchantScope scope) {
        return EndpointResponse.from(endpoints.setEnabled(id, scope.merchantId(), false), clock.instant());
    }

    @PostMapping("/endpoints/{id}/enable")
    @Operation(summary = "Resume sending events to an endpoint")
    @ApiResponse(responseCode = "404", description = "No such endpoint for this merchant")
    EndpointResponse enable(@PathVariable UUID id, @Valid @RequestBody MerchantScope scope) {
        return EndpointResponse.from(endpoints.setEnabled(id, scope.merchantId(), true), clock.instant());
    }

    @GetMapping("/deliveries")
    @Operation(summary = "List a merchant's webhook deliveries, newest first")
    List<DeliveryResponse> deliveries(
            @RequestParam String merchantId,
            @RequestParam(required = false) DeliveryStatus status,
            @RequestParam(defaultValue = "50") int limit) {
        return deliveries.list(merchantId, status, limit).stream().map(DeliveryResponse::from).toList();
    }

    @PostMapping("/deliveries/{id}/replay")
    @Operation(
            summary = "Send an event to an endpoint again",
            description = "For a merchant that lost an event. It becomes a new delivery with its own retries. "
                    + "Refused while the event is still waiting to be sent to that endpoint.")
    @ApiResponse(responseCode = "201", description = "The event was queued again")
    @ApiResponse(responseCode = "404", description = "No such delivery for this merchant")
    @ApiResponse(responseCode = "409", description = "The delivery, or a replay of it, is still waiting")
    ResponseEntity<DeliveryResponse> replay(@PathVariable long id, @Valid @RequestBody MerchantScope scope) {
        DeliverySummary created = this.deliveries.replay(id, scope.merchantId());
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/webhooks/deliveries")
                .queryParam("merchantId", scope.merchantId())
                .build()
                .toUri();
        return ResponseEntity.created(location).body(DeliveryResponse.from(created));
    }
}
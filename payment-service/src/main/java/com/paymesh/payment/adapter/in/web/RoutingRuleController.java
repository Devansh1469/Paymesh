package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.adapter.in.web.RuleApiModels.CreateRuleRequest;
import com.paymesh.payment.adapter.in.web.RuleApiModels.RuleResponse;
import com.paymesh.payment.application.rules.RuleService;
import com.paymesh.payment.domain.rules.Rule;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Translation only: HTTP in, use case call, HTTP out. */
@RestController
@RequestMapping("/routing-rules")
@Tag(name = "Routing rules")
class RoutingRuleController {

    private final RuleService rules;

    RoutingRuleController(RuleService rules) {
        this.rules = rules;
    }

    @PostMapping
    @Operation(
            summary = "Create a routing rule",
            description = "PREFER moves a provider to the front for matching payments; EXCLUDE removes it. "
                    + "EXCLUDE beats PREFER. Among PREFER rules a higher priority wins, then the older rule.")
    @ApiResponse(responseCode = "201", description = "Rule created and active")
    @ApiResponse(responseCode = "422", description = "Unknown provider, or inconsistent criteria")
    ResponseEntity<RuleResponse> create(@Valid @RequestBody CreateRuleRequest request) {
        Rule rule = rules.create(request.toCommand());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(rule.id())
                .toUri();
        return ResponseEntity.created(location).body(RuleResponse.from(rule));
    }

    @GetMapping
    @Operation(summary = "List all rules, including disabled ones")
    List<RuleResponse> list() {
        return rules.list().stream().map(RuleResponse::from).toList();
    }

    @PostMapping("/{id}/enable")
    @Operation(summary = "Enable a rule")
    @ApiResponse(responseCode = "404", description = "No such rule")
    RuleResponse enable(@PathVariable UUID id) {
        return RuleResponse.from(rules.setEnabled(id, true));
    }

    @PostMapping("/{id}/disable")
    @Operation(summary = "Disable a rule", description = "Rules are never deleted, so routing history is kept.")
    @ApiResponse(responseCode = "404", description = "No such rule")
    RuleResponse disable(@PathVariable UUID id) {
        return RuleResponse.from(rules.setEnabled(id, false));
    }
}
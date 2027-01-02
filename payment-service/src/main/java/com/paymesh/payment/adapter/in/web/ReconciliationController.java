package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.adapter.in.web.ReconciliationApiModels.BreakResponse;
import com.paymesh.payment.adapter.in.web.ReconciliationApiModels.ResolveRequest;
import com.paymesh.payment.adapter.in.web.ReconciliationApiModels.RunRequest;
import com.paymesh.payment.adapter.in.web.ReconciliationApiModels.RunResponse;
import com.paymesh.payment.application.reconciliation.BreakService;
import com.paymesh.payment.application.reconciliation.ReconciliationService;
import com.paymesh.payment.application.reconciliation.ResolveCommand;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakType;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Translation only: HTTP in, use case call, HTTP out. */
@RestController
@RequestMapping("/reconciliation")
@Tag(name = "Reconciliation")
class ReconciliationController {

    private final ReconciliationService reconciliation;
    private final BreakService breaks;

    ReconciliationController(ReconciliationService reconciliation, BreakService breaks) {
        this.reconciliation = reconciliation;
        this.breaks = breaks;
    }

    @PostMapping("/runs")
    @Operation(summary = "Reconcile an imported settlement file",
            description = "Compares the file with our payments, refunds and the ledger and records the disagreements as breaks. "
                    + "Safe to repeat: a break is never duplicated, and one that has healed is cleared.")
    @ApiResponse(responseCode = "201", description = "Run completed; ledgerChecked says whether the ledger could be read")
    @ApiResponse(responseCode = "404", description = "No such settlement file")
    ResponseEntity<RunResponse> run(@Valid @RequestBody RunRequest request) {
        RunResponse body = RunResponse.from(reconciliation.run(request.settlementFileId(), request.marginSeconds()));
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath().path("/reconciliation/runs/{id}").buildAndExpand(body.id()).toUri();
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping("/runs")
    @Operation(summary = "List reconciliation runs, newest first")
    List<RunResponse> runs(@RequestParam(required = false) String provider, @RequestParam(defaultValue = "50") int limit) {
        return reconciliation.listRuns(provider, limit).stream().map(RunResponse::from).toList();
    }

    @GetMapping("/runs/{id}")
    @Operation(summary = "Get a reconciliation run")
    @ApiResponse(responseCode = "404", description = "No such run")
    RunResponse run(@PathVariable UUID id) {
        return RunResponse.from(reconciliation.getRun(id));
    }

    @GetMapping("/breaks")
    @Operation(summary = "List breaks, newest first")
    List<BreakResponse> breaks(
            @RequestParam(required = false) BreakStatus status,
            @RequestParam(required = false) String provider,
            @RequestParam(required = false) BreakType type,
            @RequestParam(defaultValue = "50") int limit) {
        return breaks.list(status, provider, type, limit).stream().map(BreakResponse::from).toList();
    }

    @GetMapping("/breaks/{id}")
    @Operation(summary = "Get a break")
    @ApiResponse(responseCode = "404", description = "No such break")
    BreakResponse get(@PathVariable UUID id) {
        return BreakResponse.from(breaks.get(id));
    }

    @PostMapping("/breaks/{id}/resolve")
    @Operation(summary = "Resolve a break",
            description = "REVERSE_CHARGE refunds a stray charge at its provider (UNCONFIRMED charges only). REPUBLISH re-queues a "
                    + "capture or refund for the ledger (MISSING_IN_LEDGER only) and leaves the break open. ACKNOWLEDGE closes any "
                    + "open break. A note saying why is required, except for REPUBLISH.")
    @ApiResponse(responseCode = "404", description = "No such break")
    @ApiResponse(responseCode = "409", description = "The break is not open, or the provider refused. Nothing was changed")
    @ApiResponse(responseCode = "422", description = "That action does not apply to this break, or the request is incomplete")
    @ApiResponse(responseCode = "502", description = "The provider could not be reached. Nothing was changed; try again")
    BreakResponse resolve(@PathVariable UUID id, @Valid @RequestBody ResolveRequest request) {
        return BreakResponse.from(breaks.resolve(id, new ResolveCommand(request.action(), request.note(), request.resolvedBy())));
    }
}
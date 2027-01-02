package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.adapter.in.web.SettlementApiModels.FetchRequest;
import com.paymesh.payment.adapter.in.web.SettlementApiModels.SettlementFileResponse;
import com.paymesh.payment.application.reconciliation.ImportResult;
import com.paymesh.payment.application.reconciliation.SettlementFetchService;
import com.paymesh.payment.application.reconciliation.SettlementImportService;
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
@RequestMapping("/reconciliation/settlement-files")
@Tag(name = "Reconciliation")
class SettlementController {

    private final SettlementImportService imports;
    private final SettlementFetchService fetches;

    SettlementController(SettlementImportService imports, SettlementFetchService fetches) {
        this.imports = imports;
        this.fetches = fetches;
    }

    @PostMapping(consumes = {"text/csv", "text/plain"})
    @Operation(
            summary = "Import a provider's settlement file",
            description = "The body is the file exactly as the provider sent it. It is checked completely and imported "
                    + "all or nothing. Sending the same file again changes nothing.")
    @ApiResponse(responseCode = "201", description = "File imported")
    @ApiResponse(responseCode = "200", description = "This exact file had already been imported")
    @ApiResponse(responseCode = "422", description = "The file cannot be trusted; nothing was imported. The problems are listed")
    ResponseEntity<SettlementFileResponse> upload(@RequestBody String content) {
        return respond(imports.importFile(content));
    }

    @PostMapping("/fetch")
    @Operation(
            summary = "Fetch a provider's settlement file and import it",
            description = "Asks the provider for the file for the window, then imports it exactly like an uploaded one.")
    @ApiResponse(responseCode = "201", description = "File imported")
    @ApiResponse(responseCode = "200", description = "This exact file had already been imported")
    @ApiResponse(responseCode = "404", description = "No such provider")
    @ApiResponse(responseCode = "422", description = "The file cannot be trusted, or is for another window; nothing was imported")
    @ApiResponse(responseCode = "502", description = "The provider could not deliver a file")
    ResponseEntity<SettlementFileResponse> fetch(@Valid @RequestBody FetchRequest request) {
        return respond(fetches.fetch(request.provider(), request.from(), request.to()));
    }

    @GetMapping
    @Operation(summary = "List imported settlement files, newest first")
    List<SettlementFileResponse> list(@RequestParam(required = false) String provider, @RequestParam(defaultValue = "50") int limit) {
        return imports.list(provider, limit).stream().map(SettlementFileResponse::from).toList();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an imported settlement file")
    @ApiResponse(responseCode = "404", description = "No such file")
    SettlementFileResponse get(@PathVariable UUID id) {
        return SettlementFileResponse.from(imports.get(id));
    }

    private static ResponseEntity<SettlementFileResponse> respond(ImportResult result) {
        SettlementFileResponse body = SettlementFileResponse.from(result.file());
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/reconciliation/settlement-files/{id}")
                .buildAndExpand(body.id())
                .toUri();
        return result.created() ? ResponseEntity.created(location).body(body) : ResponseEntity.ok().location(location).body(body);
    }
}
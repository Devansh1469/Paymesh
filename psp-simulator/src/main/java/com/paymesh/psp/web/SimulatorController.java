package com.paymesh.psp.web;

import com.paymesh.psp.simulator.ChargeRequest;
import com.paymesh.psp.simulator.ChargeResponse;
import com.paymesh.psp.simulator.PspConfig;
import com.paymesh.psp.simulator.PspSimulator;
import com.paymesh.psp.simulator.RefundRequest;
import com.paymesh.psp.simulator.RefundResponse;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SimulatorController {

    private final PspSimulator simulator;

    SimulatorController(PspSimulator simulator) {
        this.simulator = simulator;
    }

    @PostMapping("/psps/{psp}/charges")
    ChargeResponse charge(@PathVariable String psp, @Valid @RequestBody ChargeRequest request) {
        return simulator.charge(psp, request);
    }

    @PostMapping("/psps/{psp}/refunds")
    RefundResponse refund(@PathVariable String psp, @Valid @RequestBody RefundRequest request) {
        return simulator.refund(psp, request);
    }

    /** Control plane, used by the demo and chaos scripts to degrade or kill a PSP at runtime. */
    @GetMapping("/admin/psps")
    Map<String, PspConfig> configs() {
        return simulator.configs();
    }

    @PutMapping("/admin/psps/{psp}")
    PspConfig configure(@PathVariable String psp, @RequestBody PspConfig config) {
        return simulator.configure(psp, config);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail onInvalidConfig(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }
}
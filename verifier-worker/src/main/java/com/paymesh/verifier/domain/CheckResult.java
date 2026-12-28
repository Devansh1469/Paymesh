package com.paymesh.verifier.domain;

import java.util.List;

public record CheckResult(Check check, Status status, long violations, String detail, List<String> examples) {

    public CheckResult {
        examples = List.copyOf(examples);
    }

    public static CheckResult pass(Check check, String detail) {
        return new CheckResult(check, Status.PASS, 0, detail, List.of());
    }

    public static CheckResult fail(Check check, long violations, String detail, List<String> examples) {
        return new CheckResult(check, Status.FAIL, violations, detail, examples);
    }

    public static CheckResult error(Check check, String detail) {
        return new CheckResult(check, Status.ERROR, 0, detail, List.of());
    }
}
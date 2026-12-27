package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.application.rules.CreateRuleCommand;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Wire format for routing rules, kept apart from the domain so the API can evolve independently. */
public final class RuleApiModels {

    private RuleApiModels() {}

    public record CreateRuleRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull RuleEffect effect,
            @NotBlank @Size(max = 32) String provider,
            Integer priority,
            @Size(max = 64) String merchantId,
            PaymentMethod method,
            @PositiveOrZero Long minAmountPaise,
            @PositiveOrZero Long maxAmountPaise) {

        CreateRuleCommand toCommand() {
            RuleCriteria criteria = new RuleCriteria(merchantId, method, minAmountPaise, maxAmountPaise);
            return new CreateRuleCommand(name, effect, provider, priority == null ? 0 : priority, criteria);
        }
    }

    public record RuleResponse(
            UUID id,
            String name,
            RuleEffect effect,
            String provider,
            int priority,
            boolean enabled,
            String merchantId,
            PaymentMethod method,
            Long minAmountPaise,
            Long maxAmountPaise,
            Instant createdAt,
            Instant updatedAt) {

        static RuleResponse from(Rule rule) {
            RuleCriteria c = rule.criteria();
            return new RuleResponse(
                    rule.id(), rule.name(), rule.effect(), rule.provider(), rule.priority(), rule.enabled(),
                    c.merchantId(), c.method(), c.minAmountPaise(), c.maxAmountPaise(),
                    rule.createdAt(), rule.updatedAt());
        }
    }
}
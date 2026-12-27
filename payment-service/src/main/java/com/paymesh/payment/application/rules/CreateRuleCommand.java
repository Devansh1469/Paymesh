package com.paymesh.payment.application.rules;

import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;

public record CreateRuleCommand(String name, RuleEffect effect, String provider, int priority, RuleCriteria criteria) {}
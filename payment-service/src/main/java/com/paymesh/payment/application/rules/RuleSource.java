package com.paymesh.payment.application.rules;

import com.paymesh.payment.domain.rules.Rule;
import java.util.List;

/** Where routing gets the currently enabled rules. Must be cheap: it is called for every payment. */
public interface RuleSource {

    List<Rule> activeRules();
}
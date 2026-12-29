package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.PaymentProvider;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConfiguredProviderDirectoryTest {

    private static PaymentProvider provider(String name) {
        return ScriptedProvider.returning(name, new ChargeOutcome.Approved("ref"));
    }

    @Test
    void findsAProviderByName() {
        PaymentProvider alpha = provider("alpha");
        ConfiguredProviderDirectory directory = new ConfiguredProviderDirectory(List.of(alpha, provider("bravo")));

        assertThat(directory.find("alpha")).containsSame(alpha);
    }

    @Test
    void anUnknownNameFindsNothing() {
        assertThat(new ConfiguredProviderDirectory(List.of(provider("alpha"))).find("nope")).isEmpty();
    }

    @Test
    void listsEveryProviderInTheConfiguredOrder() {
        PaymentProvider alpha = provider("alpha");
        PaymentProvider bravo = provider("bravo");
        PaymentProvider charlie = provider("charlie");

        assertThat(new ConfiguredProviderDirectory(List.of(bravo, charlie, alpha)).all()).containsExactly(bravo, charlie, alpha);
    }

    @Test
    void aProviderConfiguredTwiceIsAMistakeNotASilentOverride() {
        assertThatThrownBy(() -> new ConfiguredProviderDirectory(List.of(provider("alpha"), provider("alpha"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("alpha");
    }
}
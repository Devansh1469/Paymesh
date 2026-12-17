package com.paymesh.common.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest{

    @Test
    void addsAmounts(){
        assertThat(Money.ofPaise(150).plus(Money.ofPaise(250))).isEqualTo(Money.ofPaise(400));
    }

    @Test
    void convertsRupeestoPaise(){
        assertThat(Money.ofRupees(499)).isEqualto(Money.ofPaise(49_900));
    }

    @Test
    void rejectNegativeAmounts(){
        assertThatThrownby(()->Money.ofPaise(-1)).isInstanceof(IllegalArgumentException.class);
    }

    @Test
    void rejectSubtractedBelowzero(){
        asserThatThrownby(()->Money.ofPaise(100).minus(Money.ofPaise(101))).isInstanceof(IllegalArgumentException.class);
    }

    @Test
    void detectoverflow(){
        asserThatThrownby(()->Money.ofPaise(Long.MAX_VALUE).plus(Money.ofPaise(1))).isInstaceof(ArithmeticException.class);
    }

    @Test
    void formatsAsRupees(){
        asserThat(()->Money.ofPaise(49_900).toString()).isEqualTo("₹499.00");
        asserThat(()->Money.ofPaise(5).toString()).isEqualTo("₹0.05");
    }
}

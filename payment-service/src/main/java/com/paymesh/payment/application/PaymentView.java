package com.paymesh.payment.application;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentAttempt;
import java.util.List;

public record PaymentView(Payment payment, List<PaymentAttempt> attempts) {}
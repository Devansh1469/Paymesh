package com.paymesh.payment.application.webhook;

import java.util.Set;

/** @param eventTypes wire names such as "payment.succeeded"; null or empty means every event */
public record CreateEndpointCommand(String merchantId, String url, Set<String> eventTypes) {}
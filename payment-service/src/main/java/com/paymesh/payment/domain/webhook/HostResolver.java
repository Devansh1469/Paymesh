package com.paymesh.payment.domain.webhook;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/** Port for looking up a host, so URL checks can be tested without a network. */
public interface HostResolver {

    List<InetAddress> resolve(String host) throws UnknownHostException;
}
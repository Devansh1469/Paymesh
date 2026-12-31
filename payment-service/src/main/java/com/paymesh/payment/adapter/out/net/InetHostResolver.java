package com.paymesh.payment.adapter.out.net;

import com.paymesh.payment.domain.webhook.HostResolver;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

public final class InetHostResolver implements HostResolver {

    @Override
    public List<InetAddress> resolve(String host) throws UnknownHostException {
        return List.of(InetAddress.getAllByName(host));
    }
}
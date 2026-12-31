package com.paymesh.payment.adapter.out.http;

import com.paymesh.payment.domain.webhook.SendOutcome;
import com.paymesh.payment.domain.webhook.WebhookRequest;
import com.paymesh.payment.domain.webhook.WebhookSender;
import com.paymesh.payment.domain.webhook.WebhookUrlPolicy;
import com.paymesh.payment.domain.webhook.WebhookValidationException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.net.ssl.SSLException;

/**
 * Calls a merchant's endpoint. We are making requests to addresses strangers chose, so:
 * <ul>
 *   <li>the URL is checked again immediately before connecting (a merchant's DNS can change after registration);</li>
 *   <li>redirects are never followed, because a redirect could lead somewhere the URL check would have refused;</li>
 *   <li>the response body is discarded, never stored or shown;</li>
 *   <li>a failure is reported from a fixed vocabulary, never with an exception message: that text can contain
 *       addresses from our own network, and the merchant can read the stored reason through our API.</li>
 * </ul>
 */
public final class JdkHttpWebhookSender implements WebhookSender {

    private final HttpClient client;
    private final WebhookUrlPolicy policy;
    private final Duration requestTimeout;

    public JdkHttpWebhookSender(WebhookUrlPolicy policy, Duration connectTimeout, Duration requestTimeout) {
        this.policy = policy;
        this.requestTimeout = requestTimeout;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(connectTimeout)
                .build();
    }

    @Override
    public SendOutcome send(WebhookRequest request) {
        try {
            policy.validate(request.url());
        } catch (WebhookValidationException e) {
            return new SendOutcome.Failed(null, "blocked: " + e.getMessage());
        }
        HttpRequest http;
        try {
            http = HttpRequest.newBuilder(URI.create(request.url()))
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "Paymesh-Webhooks/1")
                    .header("Paymesh-Signature", request.signatureHeader())
                    .header("Paymesh-Event-Id", request.eventId().toString())
                    .header("Paymesh-Event-Type", request.type().wireName())
                    .header("Paymesh-Delivery-Attempt", Integer.toString(request.attempt()))
                    .POST(HttpRequest.BodyPublishers.ofString(request.body(), StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            return new SendOutcome.Failed(null, "invalid url");
        }
        try {
            HttpResponse<Void> response = client.send(http, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return new SendOutcome.Delivered(status);
            }
            boolean redirect = status >= 300 && status < 400;
            return new SendOutcome.Failed(status, redirect ? "redirect not followed (HTTP " + status + ")" : "HTTP " + status);
        } catch (HttpTimeoutException e) {
            return new SendOutcome.Failed(null, "timed out");
        } catch (ConnectException e) {
            return new SendOutcome.Failed(null, "connection failed");
        } catch (SSLException e) {
            return new SendOutcome.Failed(null, "TLS handshake failed");
        } catch (IOException e) {
            return new SendOutcome.Failed(null, "network error");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SendOutcome.Failed(null, "interrupted");
        }
    }
}
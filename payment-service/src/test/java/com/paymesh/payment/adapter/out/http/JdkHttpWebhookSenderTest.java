package com.paymesh.payment.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.domain.webhook.SendOutcome;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import com.paymesh.payment.domain.webhook.WebhookRequest;
import com.paymesh.payment.domain.webhook.WebhookUrlPolicy;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JdkHttpWebhookSenderTest {

    private record Seen(String path, Map<String, String> headers, byte[] body) {}

    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String base;

    // Relaxed, because the "merchant" is on loopback. A resolver that never touches DNS.
    private final WebhookUrlPolicy relaxed = new WebhookUrlPolicy(true, true, host -> List.of(InetAddress.getByName(host)));
    private final WebhookUrlPolicy strict = new WebhookUrlPolicy(true, false, host -> List.of(InetAddress.getByName(host)));

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/ok", exchange -> respond(exchange, 200, null));
        server.createContext("/no-content", exchange -> respond(exchange, 204, null));
        server.createContext("/error", exchange -> respond(exchange, 500, "secret internal stack trace"));
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", base + "/landed");
            respond(exchange, 302, null);
        });
        server.createContext("/landed", exchange -> respond(exchange, 200, null));
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, null);
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        Map<String, String> headers = new java.util.HashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), values.get(0)));
        seen.add(new Seen(exchange.getRequestURI().getPath(), headers, exchange.getRequestBody().readAllBytes()));
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }

    private JdkHttpWebhookSender sender(WebhookUrlPolicy policy) {
        return new JdkHttpWebhookSender(policy, Duration.ofSeconds(2), Duration.ofMillis(500));
    }

    private WebhookRequest request(String path) {
        return new WebhookRequest(base + path, "{\"note\":\"refund of ₹499\"}", "t=1700000000,v1=abc123", UUID.randomUUID(),
                WebhookEventType.REFUND_SUCCEEDED, 3);
    }

    @Test
    void sendsTheExactBodyAndTheDocumentedHeaders() {
        WebhookRequest request = request("/ok");

        SendOutcome outcome = sender(relaxed).send(request);

        assertThat(outcome).isEqualTo(new SendOutcome.Delivered(200));
        assertThat(seen).singleElement().satisfies(received -> {
            assertThat(received.body()).isEqualTo(request.body().getBytes(StandardCharsets.UTF_8));
            assertThat(received.headers())
                    .containsEntry("content-type", "application/json")
                    .containsEntry("paymesh-signature", "t=1700000000,v1=abc123")
                    .containsEntry("paymesh-event-id", request.eventId().toString())
                    .containsEntry("paymesh-event-type", "refund.succeeded")
                    .containsEntry("paymesh-delivery-attempt", "3");
            assertThat(received.headers().get("user-agent")).startsWith("Paymesh-Webhooks");
        });
    }

    @Test
    void anyTwoHundredIsDelivered() {
        assertThat(sender(relaxed).send(request("/no-content"))).isEqualTo(new SendOutcome.Delivered(204));
    }

    @Test
    void aServerErrorFailsWithItsStatusCodeAndNeverQuotesTheResponseBody() {
        SendOutcome outcome = sender(relaxed).send(request("/error"));

        assertThat(outcome).isInstanceOf(SendOutcome.Failed.class);
        SendOutcome.Failed failed = (SendOutcome.Failed) outcome;
        assertThat(failed.statusCode()).isEqualTo(500);
        assertThat(failed.reason()).isEqualTo("HTTP 500").doesNotContain("stack trace");
    }

    @Test
    void aRedirectIsNotFollowedAndIsAFailure() {
        SendOutcome outcome = sender(relaxed).send(request("/redirect"));

        assertThat(outcome).isInstanceOf(SendOutcome.Failed.class);
        assertThat(((SendOutcome.Failed) outcome).statusCode()).isEqualTo(302);
        assertThat(((SendOutcome.Failed) outcome).reason()).contains("redirect not followed");
        assertThat(seen).extracting(Seen::path).containsExactly("/redirect"); // /landed was never contacted
    }

    @Test
    void aSlowMerchantTimesOut() {
        SendOutcome outcome = sender(relaxed).send(request("/slow"));

        assertThat(outcome).isEqualTo(new SendOutcome.Failed(null, "timed out"));
    }

    @Test
    void anUnreachableMerchantIsAFailureThatRevealsNoAddress() {
        server.stop(0);

        SendOutcome outcome = sender(relaxed).send(request("/ok"));

        assertThat(outcome).isInstanceOf(SendOutcome.Failed.class);
        SendOutcome.Failed failed = (SendOutcome.Failed) outcome;
        assertThat(failed.statusCode()).isNull();
        assertThat(failed.reason()).isEqualTo("connection failed").doesNotContain("127.0.0.1");
    }

    @Test
    void aUrlThatIsNoLongerAllowedIsNeverContacted() {
        SendOutcome outcome = sender(strict).send(request("/ok"));

        assertThat(outcome).isInstanceOf(SendOutcome.Failed.class);
        assertThat(((SendOutcome.Failed) outcome).reason()).startsWith("blocked: ");
        assertThat(seen).isEmpty();
    }
}
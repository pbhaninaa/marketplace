package com.agrimarket.service;

import com.agrimarket.api.error.ApiException;
import com.agrimarket.config.PaystackProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class PaystackHttpClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    public record InitializeResult(String authorizationUrl, String reference) {}

    public record Transaction(String status, String reference, long amountCents, String currency, String channel) {
        public boolean success() {
            return "success".equalsIgnoreCase(status);
        }
    }

    private final PaystackProperties properties;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public PaystackHttpClient(PaystackProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.mapper = mapper;
    }

    public InitializeResult initialize(
            String email, long amountCents, String reference, String callbackUrl, List<String> channels) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("amount", amountCents);
        body.put("currency", "ZAR");
        body.put("reference", reference);
        body.put("callback_url", callbackUrl);
        body.put("channels", channels);
        JsonNode data = post("/transaction/initialize", body);
        String url = text(data, "authorization_url");
        if (url == null || url.isBlank()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYSTACK", "Paystack did not return a checkout URL");
        }
        return new InitializeResult(url, text(data, "reference"));
    }

    public Transaction verify(String reference) {
        JsonNode data = get("/transaction/verify/" + reference);
        return new Transaction(
                text(data, "status"),
                text(data, "reference"),
                data.path("amount").asLong(0),
                text(data, "currency"),
                text(data, "channel"));
    }

    public boolean signatureMatches(byte[] rawBody, String signature) {
        String secret = properties.getSecretKey();
        if (rawBody == null || signature == null || signature.isBlank() || secret.isEmpty()) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            byte[] expected = HexFormat.of().formatHex(mac.doFinal(rawBody)).getBytes(StandardCharsets.US_ASCII);
            byte[] received = signature.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
            return MessageDigest.isEqual(expected, received);
        } catch (Exception e) {
            return false;
        }
    }

    private JsonNode post(String path, Map<String, Object> body) {
        try {
            HttpRequest request = authorized(path)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            return successData(http.send(request, HttpResponse.BodyHandlers.ofString()));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYSTACK", "Unable to reach Paystack");
        }
    }

    private JsonNode get(String path) {
        try {
            HttpRequest request = authorized(path).GET().build();
            return successData(http.send(request, HttpResponse.BodyHandlers.ofString()));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYSTACK", "Unable to reach Paystack");
        }
    }

    private HttpRequest.Builder authorized(String path) {
        return HttpRequest.newBuilder(URI.create(properties.getBaseUrl() + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + properties.getSecretKey());
    }

    private JsonNode successData(HttpResponse<String> response) {
        try {
            JsonNode node = mapper.readTree(response.body() == null ? "{}" : response.body());
            if (response.statusCode() / 100 != 2 || !node.path("status").asBoolean(false)) {
                String message = node.path("message").asText("Paystack request failed");
                throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYSTACK", message);
            }
            return node.path("data");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PAYSTACK", "Invalid Paystack response");
        }
    }

    private static String text(JsonNode node, String field) {
        String value = node == null ? null : node.path(field).asText(null);
        return value == null || value.isBlank() ? null : value;
    }
}

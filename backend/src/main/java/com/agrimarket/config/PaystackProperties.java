package com.agrimarket.config;

import java.net.URI;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Platform Paystack account for in-app card / Instant EFT checkout. */
@Component
public class PaystackProperties {

    public static final String DEFAULT_BASE_URL = "https://api.paystack.co";

    @Value("${paystack.enabled:false}")
    private boolean enabled;

    @Value("${paystack.secret-key:}")
    private String secretKey;

    @Value("${paystack.base-url:" + DEFAULT_BASE_URL + "}")
    private String baseUrl;

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isConfigured() {
        return enabled && !getSecretKey().isEmpty() && !getBaseUrl().isEmpty();
    }

    public String getSecretKey() {
        return secretKey != null ? secretKey.trim() : "";
    }

    public String getBaseUrl() {
        String value = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) {
                return "";
            }
            boolean local = host.equals("localhost") || host.equals("127.0.0.1");
            if (scheme.equals("https") || (scheme.equals("http") && local)) {
                return value;
            }
            return "";
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}

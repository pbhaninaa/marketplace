package com.agrimarket.domain;

/**
 * Platform setting that picks the gateway behind the single online "Card / Instant EFT" option.
 * {@link #AUTO} uses Paystack when it is configured. In-app online payments are Paystack only.
 */
public enum OnlineGatewayPreference {
    AUTO,
    PAYFAST,
    PEACH,
    PAYSTACK
}

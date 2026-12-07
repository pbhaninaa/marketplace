package com.agrimarket.service;

import com.agrimarket.api.dto.PeachCheckoutResponse;
import com.agrimarket.api.error.ApiException;
import com.agrimarket.config.PasswordResetProperties;
import com.agrimarket.config.PaystackProperties;
import com.agrimarket.domain.PaymentGateway;
import com.agrimarket.domain.PaymentRecord;
import com.agrimarket.domain.PaymentRecordStatus;
import com.agrimarket.domain.PeachPaymentMethod;
import com.agrimarket.domain.SubscriptionActivationIntent;
import com.agrimarket.repo.PaymentRecordRepository;
import com.agrimarket.repo.SubscriptionActivationIntentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

@Service
@RequiredArgsConstructor
public class PaystackPaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaystackPaymentService.class);

    private final PaystackProperties properties;
    private final PaystackHttpClient paystack;
    private final PasswordResetProperties passwordResetProperties;
    private final PaymentRecordRepository paymentRecordRepository;
    private final SubscriptionActivationIntentRepository intentRepository;
    private final OnlinePaymentService onlinePaymentService;
    private final ObjectMapper objectMapper;

    public boolean isConfigured() {
        return properties.isConfigured();
    }

    @Transactional
    public PeachCheckoutResponse initiateCartCheckout(
            List<PaymentRecord> payments, PeachPaymentMethod method, String guestEmail) {
        requireConfigured();
        if (payments == null || payments.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PAYSTACK", "Nothing to pay for");
        }
        BigDecimal total = payments.stream().map(PaymentRecord::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        String reference = newReference();
        PaystackHttpClient.InitializeResult started = paystack.initialize(
                emailOrPlaceholder(guestEmail),
                toCents(total),
                reference,
                frontendReturnUrl(reference),
                channels(method));
        for (PaymentRecord pr : payments) {
            pr.setGatewayMerchantRef(reference);
            pr.setGatewayCheckoutId(started.reference());
            pr.setGateway(PaymentGateway.PAYSTACK);
            paymentRecordRepository.save(pr);
        }
        return new PeachCheckoutResponse(started.authorizationUrl(), started.reference(), reference);
    }

    @Transactional
    public PeachCheckoutResponse initiateSubscriptionCheckout(
            Long providerId, Long intentId, PeachPaymentMethod method, String email) {
        requireConfigured();
        SubscriptionActivationIntent intent = intentRepository
                .findByIdAndProviderId(intentId, providerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SUBSCRIPTION", "Payment quote not found"));
        if (intent.isUsed()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SUBSCRIPTION", "This payment quote was already used");
        }
        String reference = newReference();
        PaystackHttpClient.InitializeResult started = paystack.initialize(
                emailOrPlaceholder(email),
                toCents(intent.getAmountDue()),
                reference,
                frontendSubscriptionReturnUrl(reference),
                channels(method));
        intent.setGatewayMerchantRef(reference);
        intent.setGatewayCheckoutId(started.reference());
        intent.setGateway(PaymentGateway.PAYSTACK);
        intentRepository.save(intent);
        return new PeachCheckoutResponse(started.authorizationUrl(), started.reference(), reference);
    }

    @Transactional
    public void handleWebhook(byte[] rawBody, String signature) {
        if (!paystack.signatureMatches(rawBody, signature)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "PAYSTACK", "Invalid Paystack signature");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody == null ? new byte[0] : rawBody);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PAYSTACK", "Invalid Paystack webhook");
        }
        String event = root.path("event").asText("");
        JsonNode data = root.path("data");
        String reference = data.path("reference").asText("");
        if (reference.isBlank()) {
            return;
        }
        if ("charge.success".equals(event) || "success".equalsIgnoreCase(data.path("status").asText())) {
            settle(reference, data.path("id").asText(null));
            return;
        }
        if ("charge.failed".equals(event)) {
            List<PaymentRecord> payments = paymentRecordRepository.findAllByGatewayMerchantRefForUpdate(reference);
            if (!payments.isEmpty()
                    && payments.stream().noneMatch(p -> p.getStatus() == PaymentRecordStatus.PAID)) {
                onlinePaymentService.releaseUnpaidRentals(payments);
            }
        }
    }

    /** Return-page confirmation: ask Paystack if the webhook has not landed yet. */
    @Transactional
    public void verifyIfPending(String reference) {
        if (reference == null || reference.isBlank() || !isConfigured()) {
            return;
        }
        List<PaymentRecord> payments = paymentRecordRepository.findAllByGatewayMerchantRef(reference);
        boolean alreadyPaid = !payments.isEmpty()
                && payments.stream().allMatch(p -> p.getStatus() == PaymentRecordStatus.PAID);
        var intent = intentRepository.findByGatewayMerchantRef(reference);
        if (alreadyPaid || (intent.isPresent() && intent.get().isUsed())) {
            return;
        }
        PaystackHttpClient.Transaction tx = paystack.verify(reference);
        if (tx.success()) {
            settle(reference, tx.reference());
        }
    }

    private void settle(String reference, String gatewayTransactionId) {
        List<PaymentRecord> payments = paymentRecordRepository.findAllByGatewayMerchantRefForUpdate(reference);
        if (!payments.isEmpty()) {
            if (payments.stream().allMatch(p -> p.getStatus() == PaymentRecordStatus.PAID)) {
                return;
            }
            BigDecimal total = payments.stream().map(PaymentRecord::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            PaystackHttpClient.Transaction tx = paystack.verify(reference);
            if (!tx.success()) {
                return;
            }
            if (tx.amountCents() != toCents(total)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "PAYSTACK", "Paystack amount does not match order total");
            }
            onlinePaymentService.confirmCheckoutPaid(payments, gatewayTransactionId);
            return;
        }
        intentRepository.findByGatewayMerchantRefForUpdate(reference).ifPresent(intent -> {
            if (intent.isUsed()) {
                return;
            }
            PaystackHttpClient.Transaction tx = paystack.verify(reference);
            if (!tx.success()) {
                return;
            }
            if (tx.amountCents() != toCents(intent.getAmountDue())) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST, "PAYSTACK", "Paystack amount does not match subscription quote");
            }
            onlinePaymentService.activateSubscription(intent, gatewayTransactionId, "Paystack");
        });
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "PAYSTACK_NOT_CONFIGURED",
                    "Online payments are not available right now. Choose Cash or Manual EFT.");
        }
    }

    private static List<String> channels(PeachPaymentMethod method) {
        return List.of(method == PeachPaymentMethod.EFT ? "eft" : "card");
    }

    private static long toCents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private static String newReference() {
        return "ps_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String emailOrPlaceholder(String email) {
        if (email != null && email.contains("@")) {
            return email.trim();
        }
        return "checkout@marketplace.local";
    }

    private String frontendReturnUrl(String reference) {
        return UriComponentsBuilder.fromUriString(frontendBaseUrl())
                .path("/payment/return")
                .queryParam("ref", reference)
                .build()
                .encode()
                .toUriString();
    }

    private String frontendSubscriptionReturnUrl(String reference) {
        return UriComponentsBuilder.fromUriString(frontendBaseUrl())
                .path("/provider/subscription")
                .queryParam("peachRef", reference)
                .build()
                .encode()
                .toUriString();
    }

    private String frontendBaseUrl() {
        return PeachPaymentService.frontendBaseUrl(passwordResetProperties);
    }
}

package com.agrimarket.service;

import com.agrimarket.api.error.ApiException;
import com.agrimarket.config.PayFastProperties;
import com.agrimarket.config.PaystackProperties;
import com.agrimarket.config.PeachProperties;
import com.agrimarket.domain.OnlineGatewayPreference;
import com.agrimarket.domain.PaymentGateway;
import com.agrimarket.domain.PlatformSettings;
import com.agrimarket.repo.PlatformSettingsRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Picks the gateway behind the single online "Card / Instant EFT" option.
 * New in-app payments go through Paystack when it is configured.
 */
@Service
@RequiredArgsConstructor
public class OnlinePaymentGatewayResolver {

    private final PeachProperties peachProperties;
    private final PayFastProperties payFastProperties;
    private final PaystackProperties paystackProperties;
    private final PlatformSettingsRepository platformSettingsRepository;

    /** The gateway new online payments go through, or empty when online payments are unavailable. */
    public Optional<PaymentGateway> activeGateway() {
        return resolve(
                preference(),
                paystackProperties.isConfigured(),
                payFastProperties.isConfigured(),
                peachProperties.isConfigured());
    }

    public boolean isOnlineAvailable() {
        return activeGateway().isPresent();
    }

    public PaymentGateway requireActiveGateway() {
        return activeGateway()
                .orElseThrow(() -> new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "PAYSTACK_NOT_CONFIGURED",
                        "Online payments are not available right now. Choose Cash or Manual EFT."));
    }

    public OnlineGatewayPreference preference() {
        return platformSettingsRepository
                .findById(PlatformSettingsService.SINGLETON_ID)
                .map(PlatformSettings::getOnlinePaymentGateway)
                .orElse(OnlineGatewayPreference.AUTO);
    }

    public boolean isPayFastConfigured() {
        return payFastProperties.isConfigured();
    }

    public boolean isPeachConfigured() {
        return peachProperties.isConfigured();
    }

    public boolean isPaystackConfigured() {
        return paystackProperties.isConfigured();
    }

    /**
     * In-app online checkout is Paystack only. AUTO / PAYSTACK use Paystack when configured.
     * Legacy PayFast / Peach admin choices no longer start new checkouts.
     */
    static Optional<PaymentGateway> resolve(
            OnlineGatewayPreference preference,
            boolean paystackConfigured,
            boolean payFastConfigured,
            boolean peachConfigured) {
        if (paystackConfigured) {
            return Optional.of(PaymentGateway.PAYSTACK);
        }
        return Optional.empty();
    }
}

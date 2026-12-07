package com.agrimarket.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agrimarket.config.PayFastProperties;
import com.agrimarket.config.PaystackProperties;
import com.agrimarket.config.PeachProperties;
import com.agrimarket.domain.OnlineGatewayPreference;
import com.agrimarket.domain.PaymentGateway;
import com.agrimarket.domain.PlatformSettings;
import com.agrimarket.repo.PlatformSettingsRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class OnlinePaymentGatewayResolverTest {

    @Test
    void inAppOnlineCheckoutIsPaystackOnly() {
        assertThat(OnlinePaymentGatewayResolver.resolve(OnlineGatewayPreference.AUTO, true, true, true))
                .contains(PaymentGateway.PAYSTACK);
        assertThat(OnlinePaymentGatewayResolver.resolve(OnlineGatewayPreference.PAYFAST, true, true, true))
                .contains(PaymentGateway.PAYSTACK);
        assertThat(OnlinePaymentGatewayResolver.resolve(OnlineGatewayPreference.PEACH, false, true, true)).isEmpty();
        assertThat(OnlinePaymentGatewayResolver.resolve(null, false, true, true)).isEmpty();
    }

    @Test
    void readsPaystackConfiguration() {
        PaystackProperties paystack = new PaystackProperties();
        ReflectionTestUtils.setField(paystack, "enabled", true);
        ReflectionTestUtils.setField(paystack, "secretKey", "sk_test_example");
        ReflectionTestUtils.setField(paystack, "baseUrl", "https://api.paystack.co");
        PayFastProperties payFast = new PayFastProperties();
        PeachProperties peach = new PeachProperties();
        PlatformSettingsRepository repo = mock(PlatformSettingsRepository.class);
        PlatformSettings settings = new PlatformSettings();
        when(repo.findById(PlatformSettingsService.SINGLETON_ID)).thenReturn(Optional.of(settings));
        OnlinePaymentGatewayResolver resolver = new OnlinePaymentGatewayResolver(peach, payFast, paystack, repo);

        assertThat(resolver.activeGateway()).contains(PaymentGateway.PAYSTACK);
        assertThat(resolver.isPaystackConfigured()).isTrue();
        assertThat(resolver.isOnlineAvailable()).isTrue();
    }
}

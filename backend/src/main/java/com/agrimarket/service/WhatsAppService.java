package com.agrimarket.service;

import com.agrimarket.config.SmsProperties;
import com.twilio.Twilio;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * WhatsApp via Twilio. Same account as SMS ({@code TWILIO_ACCOUNT_SID} / {@code TWILIO_AUTH_TOKEN})
 * plus {@code TWILIO_WHATSAPP_FROM}.
 */
@Service
public class WhatsAppService {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppService.class);

    private final SmsProperties props;
    private volatile boolean initialized = false;

    public WhatsAppService(SmsProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        String sid = trim(props.getTwilioAccountSid());
        String token = trim(props.getTwilioAuthToken());
        String from = trim(props.getWhatsappFrom());
        return !sid.isEmpty() && !token.isEmpty() && !from.isEmpty();
    }

    public void sendMessage(String toRaw, String body) {
        if (!isConfigured() || toRaw == null || toRaw.isBlank() || body == null || body.isBlank()) {
            return;
        }
        String to = normalizePhone(toRaw);
        if (to == null) {
            log.debug("WhatsApp skipped: could not normalize phone {}", toRaw);
            return;
        }
        ensureInit();
        try {
            String from = trim(props.getWhatsappFrom());
            if (!from.startsWith("whatsapp:")) {
                from = "whatsapp:" + from;
            }
            Message.creator(new PhoneNumber("whatsapp:" + to), new PhoneNumber(from), body).create();
            log.info("WhatsApp sent to {}", to);
        } catch (Exception e) {
            log.warn("WhatsApp failed to {}: {}", to, e.getMessage());
        }
    }

    private void ensureInit() {
        if (initialized) {
            return;
        }
        synchronized (this) {
            if (initialized) {
                return;
            }
            Twilio.init(trim(props.getTwilioAccountSid()), trim(props.getTwilioAuthToken()));
            initialized = true;
            log.info("Twilio WhatsApp initialized");
        }
    }

    private String normalizePhone(String raw) {
        String digits = raw.replaceAll("[^0-9+]", "");
        if (digits.startsWith("00")) {
            digits = "+" + digits.substring(2);
        }
        if (digits.startsWith("+")) {
            return digits.length() >= 10 ? digits : null;
        }
        String cc = trim(props.getDefaultCountryCode());
        if (cc.isEmpty()) {
            cc = "+27";
        }
        if (!cc.startsWith("+")) {
            cc = "+" + cc;
        }
        if (digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        String full = cc + digits;
        return full.length() >= 10 ? full : null;
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}

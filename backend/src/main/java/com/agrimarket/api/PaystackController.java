package com.agrimarket.api;

import com.agrimarket.service.PaystackPaymentService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/paystack")
public class PaystackController {

    static final int MAX_WEBHOOK_BYTES = 64 * 1024;

    private final PaystackPaymentService paystack;

    public PaystackController(PaystackPaymentService paystack) {
        this.paystack = paystack;
    }

    @PostMapping("/webhook")
    public ResponseEntity<Void> webhook(
            @RequestHeader(value = "x-paystack-signature", required = false) String signature,
            HttpServletRequest request)
            throws IOException {
        if (request.getContentLengthLong() > MAX_WEBHOOK_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        byte[] rawBody = readAtMost(request.getInputStream(), MAX_WEBHOOK_BYTES);
        if (rawBody == null) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        paystack.handleWebhook(rawBody, signature);
        return ResponseEntity.ok().build();
    }

    static byte[] readAtMost(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > max) {
                return null;
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}

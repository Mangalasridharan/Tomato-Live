package com.tomato_live.backend.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;

@Service
public class WebhookSignatureService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final String webhookSecret;
    private final long toleranceSeconds;

    public WebhookSignatureService(
            @Value("${app.payment.webhook-secret:}") String webhookSecret,
            @Value("${app.payment.webhook-tolerance-seconds:300}") long toleranceSeconds
    ) {
        this.webhookSecret = webhookSecret != null ? webhookSecret : "";
        this.toleranceSeconds = toleranceSeconds;
    }

    /**
     * Verifies X-Signature formatted as: t=<epochSeconds>,v1=<hexHmacSha256>
     * where the signed payload is "<epochSeconds>.<rawBody>".
     */
    public void verify(byte[] rawBody, String signatureHeader) {
        if (webhookSecret.isBlank()) {
            throw new InvalidSignatureException("Webhook secret is not configured");
        }
        if (rawBody == null) {
            throw new InvalidSignatureException("Missing webhook payload");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new InvalidSignatureException("Missing X-Signature header");
        }

        String timestampPart = null;
        String signaturePart = null;

        for (String segment : signatureHeader.split(",")) {
            String trimmed = segment.trim();
            if (trimmed.startsWith("t=")) {
                timestampPart = trimmed.substring(2).trim();
            } else if (trimmed.startsWith("v1=")) {
                signaturePart = trimmed.substring(3).trim();
            }
        }

        if (timestampPart == null || timestampPart.isBlank() || signaturePart == null || signaturePart.isBlank()) {
            throw new InvalidSignatureException("Invalid X-Signature header format (expected t=<timestamp>,v1=<hmac>)");
        }

        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampPart);
        } catch (NumberFormatException e) {
            throw new InvalidSignatureException("Invalid webhook timestamp");
        }

        long nowSeconds = Instant.now().getEpochSecond();
        if (Math.abs(nowSeconds - timestampSeconds) > toleranceSeconds) {
            throw new InvalidSignatureException("Webhook timestamp is expired or too far in the future");
        }

        byte[] expectedMac = computeHmac(timestampPart, rawBody);
        byte[] providedMac;
        try {
            providedMac = HexFormat.of().parseHex(signaturePart);
        } catch (IllegalArgumentException e) {
            throw new InvalidSignatureException("Invalid webhook signature encoding");
        }

        if (!MessageDigest.isEqual(expectedMac, providedMac)) {
            throw new InvalidSignatureException("Invalid webhook signature");
        }
    }

    private byte[] computeHmac(String timestamp, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8),
                    HMAC_ALGORITHM
            );
            mac.init(keySpec);
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(rawBody);
        } catch (GeneralSecurityException e) {
            throw new RuntimeException("Failed to compute HMAC-SHA256 signature", e);
        }
    }

    public static class InvalidSignatureException extends RuntimeException {
        public InvalidSignatureException(String message) {
            super(message);
        }
    }
}

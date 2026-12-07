package com.example.quant.news;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

record NewsHeadline(String source, String externalId, String title, String url, Instant publishedAt,
                    List<String> symbols) {
    static NewsHeadline of(String source, String id, String title, String url, Instant time, List<String> symbols) {
        String stable = !id.isBlank() ? id : !url.isBlank() ? url : title + "|" + time;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((source + "|" + stable).getBytes(StandardCharsets.UTF_8));
            return new NewsHeadline(source, HexFormat.of().formatHex(hash), text(title, 512),
                    url.matches("(?i)^https?://.*") ? text(url, 2048) : "", time, symbols);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String text(String value, int max) {
        String plain = value.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        return plain.substring(0, Math.min(plain.length(), max));
    }
}

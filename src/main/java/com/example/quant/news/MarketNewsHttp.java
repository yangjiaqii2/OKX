package com.example.quant.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class MarketNewsHttp {
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private final ObjectMapper mapper;

    MarketNewsHttp(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    JsonNode json(String url, Map<String, String> headers) throws IOException {
        return mapper.readTree(request(url, headers, null));
    }

    JsonNode post(String url, String key, Object body) throws IOException {
        return mapper.readTree(request(url, Map.of("Authorization", "Bearer " + key),
                mapper.writeValueAsBytes(body)));
    }

    byte[] request(String url, Map<String, String> headers, byte[] body) throws IOException {
        URI uri = URI.create(url);
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getUserInfo() != null || uri.getHost() == null) {
            throw new IOException("Invalid news endpoint");
        }
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        try {
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "Quant-Market-News/1.0");
            headers.forEach(connection::setRequestProperty);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", "application/json; charset=" + StandardCharsets.UTF_8);
                try (var output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("News HTTP status " + code);
            }
            try (InputStream input = connection.getInputStream()) {
                byte[] data = input.readNBytes(MAX_BODY + 1);
                if (data.length > MAX_BODY) {
                    throw new IOException("Oversize news payload");
                }
                return data;
            }
        } finally {
            connection.disconnect();
        }
    }
}

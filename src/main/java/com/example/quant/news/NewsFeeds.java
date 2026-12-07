package com.example.quant.news;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.helpers.DefaultHandler;

@Component
class NewsFeeds {
    private final MarketNewsHttp http;

    NewsFeeds(MarketNewsHttp http) {
        this.http = http;
    }

    List<NewsHeadline> okx() throws IOException {
        JsonNode response = http.json("https://www.okx.com/api/v5/support/announcements", Map.of());
        if (!"0".equals(response.path("code").asText()) || !response.path("data").isArray()) {
            throw new IOException("Invalid OKX announcements");
        }
        List<NewsHeadline> items = new ArrayList<>();
        for (JsonNode page : response.path("data")) {
            for (JsonNode row : array(page.path("details"))) {
                add(items, "OKX", "", row.path("title").asText(""), row.path("url").asText(""),
                        epoch(row.path("pTime").asLong(), true), List.of());
            }
        }
        return items;
    }

    List<NewsHeadline> cryptoPanic(String key, String plan) throws IOException {
        if (!List.of("developer", "growth", "enterprise").contains(plan)) throw new IOException("Invalid CryptoPanic plan");
        JsonNode page = http.json("https://cryptopanic.com/api/" + plan + "/v2/posts/?public=true&auth_token="
                + URLEncoder.encode(key, StandardCharsets.UTF_8), Map.of());
        List<NewsHeadline> items = new ArrayList<>();
        for (JsonNode row : array(page.path("results"))) {
            List<String> symbols = new ArrayList<>();
            for (JsonNode coin : row.path("instruments")) symbols.add(coin.path("code").asText(""));
            for (JsonNode coin : row.path("currencies")) symbols.add(coin.path("code").asText(""));
            add(items, "CRYPTOPANIC", row.path("id").asText(""), row.path("title").asText(""),
                    row.path("url").asText(row.path("original_url").asText("")),
                    date(row.path("published_at").asText("")), symbols);
        }
        return items;
    }

    List<NewsHeadline> finnhub(String key) throws IOException {
        JsonNode page = http.json("https://finnhub.io/api/v1/news?category=crypto", Map.of("X-Finnhub-Token", key));
        List<NewsHeadline> items = new ArrayList<>();
        for (JsonNode row : array(page)) {
            add(items, "FINNHUB", row.path("id").asText(""), row.path("headline").asText(""),
                    row.path("url").asText(""), epoch(row.path("datetime").asLong(), false),
                    List.of(row.path("related").asText("").split(",")));
        }
        return items;
    }

    private static JsonNode array(JsonNode rows) throws IOException {
        if (!rows.isArray()) throw new IOException("Invalid news collection");
        return rows;
    }

    List<NewsHeadline> rss(String feed) throws Exception {
        return parseFeed(feed, http.request(feed, Map.of(), null));
    }

    static List<NewsHeadline> parseFeed(String feed, byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        var document = builder.parse(new ByteArrayInputStream(xml));
        NodeList entries = document.getElementsByTagNameNS("*", "item");
        if (entries.getLength() == 0) entries = document.getElementsByTagNameNS("*", "entry");
        List<NewsHeadline> items = new ArrayList<>();
        for (int i = 0; i < Math.min(200, entries.getLength()); i++) {
            Element entry = (Element) entries.item(i);
            String title = child(entry, "title");
            String link = child(entry, "link");
            String guid = child(entry, "guid", "id");
            String id = guid.isBlank() ? "" : feed + "|" + guid;
            add(items, "RSS", id, title, link, date(child(entry, "published", "pubDate", "date", "updated")), List.of());
        }
        return items;
    }

    private static String child(Element parent, String... names) {
        for (String name : names) {
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof Element el) || !name.equals(el.getLocalName())) continue;
                if ("link".equals(name) && el.hasAttribute("href")) {
                    if (!el.hasAttribute("rel") || "alternate".equals(el.getAttribute("rel"))) {
                        return el.getAttribute("href");
                    }
                } else if (!el.getTextContent().isBlank()) {
                    return el.getTextContent().strip();
                }
            }
        }
        return "";
    }

    private static Instant epoch(long value, boolean millis) {
        if (value <= 0) return null;
        try {
            return millis ? Instant.ofEpochMilli(value) : Instant.ofEpochSecond(value);
        } catch (DateTimeException ignored) {
            return null;
        }
    }

    private static Instant date(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeException ignored) {
            try {
                return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            } catch (DateTimeException invalid) {
                return null;
            }
        }
    }

    private static void add(List<NewsHeadline> items, String source, String id, String title, String url, Instant time,
                            List<String> symbols) {
        if (!title.isBlank() && time != null) items.add(NewsHeadline.of(source, id, title, url, time, symbols));
    }
}

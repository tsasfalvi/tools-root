package toolsroot.anonymizer.strategy.har;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stateful (one instance per file) so that the same real value always maps to the same placeholder
 * ({@code email-1@example.invalid}, {@code ip-2}, ...), which keeps request flows readable.
 *
 * <p>Rules, in short:
 * <ul>
 *   <li>Secrets (auth headers, cookies, tokens, passwords, API keys, JWTs, CSRF values) become {@code [REDACTED]}.</li>
 *   <li>PII (emails, names, phones, addresses, customer/debtor numbers, IPs) becomes a consistent pseudonym.</li>
 *   <li>Applied to headers, cookies, URLs/query strings, JSON / NDJSON / form / text bodies, page titles.</li>
 *   <li>Static-asset entries (images, fonts, CSS, JS) and {@code _initiator} call stacks are dropped; large bodies truncated.</li>
 *   <li>Hosts, paths, methods, status codes, timings and structure are kept - that is what debugging needs.</li>
 * </ul>
 */
final class HarAnonymizer {

    static final String REDACTED = "[REDACTED]";
    static final int JSON_BODY_LIMIT = 1_000;
    static final int TEXT_BODY_LIMIT = 1_000;

    // strict on trailing tokens: otherwise readTree() silently drops everything after the first line of an NDJSON body
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static final Set<String> DROPPED_RESOURCE_TYPES = Set.of("image", "font", "stylesheet", "script", "media");

    // keys are compared in normalized form: lower case, only [a-z0-9]
    private static final Set<String> SECRET_EXACT = Set.of(
            "key", "sig", "sid", "auth", "jsessionid", "sentrykey", "publickey", "otp", "pin",
            "iban", "bic", "swift");
    private static final List<String> SECRET_CONTAINS = List.of(
            "password", "passwd", "pwd", "token", "secret", "apikey", "credential", "signature",
            "csrf", "xsrf", "sessionid", "authorization", "cardnumber", "cvv", "cvc");
    private static final Set<String> PII_EXACT = Set.of(
            "email", "emailaddress", "mail", "firstname", "lastname", "surname", "givenname", "familyname",
            "fullname", "contactname", "customername", "username", "login", "displayname", "companyname",
            "phone", "phonenumber", "telephone", "tel", "mobile", "mobilenumber", "fax",
            "street", "streetname", "streetnumber", "housenumber", "address", "addressline1", "addressline2",
            "line1", "line2", "zip", "zipcode", "postalcode", "postcode", "city", "town",
            "vatid", "vatnumber", "taxid", "dateofbirth", "birthdate", "dob",
            "customerid", "customernumber", "customerno", "debtor", "debtorid", "debtornumber",
            "accountnumber", "uid");
    private static final Set<String> IP_KEYS = Set.of(
            "ip", "ipaddress", "clientip", "remoteaddr", "remoteip", "userip", "serveripaddress");
    private static final Set<String> IP_HEADERS = Set.of(
            "xforwardedfor", "xrealip", "forwarded", "trueclientip", "cfconnectingip", "clientip", "xclientip");

    private static final Pattern URL_PARAM = Pattern.compile("([?&;])([A-Za-z0-9_.\\[\\]%-]+)=([^&#\\s\"'<>]*)");
    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._+-]+(?:@|%40)[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.([A-Za-z]{2,})");
    private static final Set<String> NOT_A_TLD = Set.of("png", "jpg", "jpeg", "gif", "webp", "svg", "css", "js", "ico");
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]*");
    private static final Pattern AUTH_SCHEME = Pattern.compile("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final Pattern IPV6 = Pattern.compile("\\b(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{0,4}\\b");

    // text-body fallbacks (HTML with inline state, hidden inputs, csrf meta tags)
    private static final Pattern JSON_PAIR = Pattern.compile(
            "(\"([A-Za-z_][\\w.-]*)\"\\s*:\\s*\")((?:[^\"\\\\]|\\\\.)*)(\")");
    private static final Pattern HIDDEN_INPUT = Pattern.compile(
            "(?i)(<input\\b[^>]*\\bname=[\"']([^\"']+)[\"'][^>]*\\bvalue=[\"'])([^\"']*)([\"'])");
    private static final Pattern CSRF_META = Pattern.compile(
            "(?i)(<meta\\b[^>]*\\bname=[\"'][^\"']*(?:csrf|xsrf)[^\"']*[\"'][^>]*\\bcontent=[\"'])([^\"']*)([\"'])");

    private final Map<String, Map<String, String>> pseudonyms = new HashMap<>();

    void anonymize(ObjectNode root) {
        ObjectNode log = (ObjectNode) root.get("log");

        JsonNode pages = log.get("pages");
        if (pages != null && pages.isArray()) {
            for (JsonNode page : pages) {
                if (page.isObject() && page.path("title").isTextual()) {
                    ((ObjectNode) page).put("title", scrubString(page.get("title").asText()));
                }
            }
        }

        int dropped = 0;
        JsonNode entries = log.get("entries");
        if (entries != null && entries.isArray()) {
            ArrayNode kept = MAPPER.createArrayNode();
            for (JsonNode entry : entries) {
                if (!entry.isObject() || isStaticAsset(entry)) {
                    dropped++;
                    continue;
                }
                anonymizeEntry((ObjectNode) entry);
                kept.add(entry);
            }
            log.set("entries", kept);
        }
        log.put("comment", "Anonymized: secrets redacted, PII pseudonymized, " + dropped
                + " static-asset entries dropped, bodies truncated above " + TEXT_BODY_LIMIT + " chars (text) / "
                + JSON_BODY_LIMIT + " chars (JSON).");
    }

    // ---------------------------------------------------------------- entries

    private boolean isStaticAsset(JsonNode entry) {
        if (DROPPED_RESOURCE_TYPES.contains(entry.path("_resourceType").asText("").toLowerCase(Locale.ROOT))) {
            return true;
        }
        String mime = entry.path("response").path("content").path("mimeType").asText("").toLowerCase(Locale.ROOT);
        return mime.startsWith("image/") || mime.startsWith("audio/") || mime.startsWith("video/")
                || mime.contains("font") || mime.contains("css") || mime.contains("javascript")
                || mime.contains("ecmascript") || mime.contains("wasm");
    }

    private void anonymizeEntry(ObjectNode entry) {
        entry.remove("_initiator");
        if (entry.path("serverIPAddress").isTextual()) {
            entry.put("serverIPAddress", pseudonym("ip", entry.get("serverIPAddress").asText()));
        }

        JsonNode request = entry.get("request");
        if (request != null && request.isObject()) {
            ObjectNode req = (ObjectNode) request;
            scrubField(req, "url");
            anonymizeHeaders(req.get("headers"));
            anonymizeNameValues(req.get("queryString"));
            redactCookies(req.get("cookies"));
            JsonNode postData = req.get("postData");
            if (postData != null && postData.isObject()) {
                ObjectNode post = (ObjectNode) postData;
                anonymizeNameValues(post.get("params"));
                anonymizeBody(post, post.path("mimeType").asText(""));
            }
        }

        JsonNode response = entry.get("response");
        if (response != null && response.isObject()) {
            ObjectNode res = (ObjectNode) response;
            scrubField(res, "redirectURL");
            anonymizeHeaders(res.get("headers"));
            redactCookies(res.get("cookies"));
            JsonNode content = res.get("content");
            if (content != null && content.isObject()) {
                anonymizeBody((ObjectNode) content, content.path("mimeType").asText(""));
            }
        }
    }

    private void scrubField(ObjectNode node, String field) {
        if (node.path(field).isTextual()) {
            node.put(field, scrubString(node.get(field).asText()));
        }
    }

    // ---------------------------------------------------------------- headers / cookies / name-value lists

    private void anonymizeHeaders(JsonNode headers) {
        if (headers == null || !headers.isArray()) {
            return;
        }
        for (JsonNode h : headers) {
            if (!h.isObject() || !h.path("name").isTextual() || !h.path("value").isTextual()) {
                continue;
            }
            ObjectNode header = (ObjectNode) h;
            String n = normalize(header.get("name").asText());
            String value = header.get("value").asText();
            String result;
            if (n.equals("cookie")) {
                result = redactCookieHeader(value);
            } else if (n.equals("setcookie")) {
                result = redactSetCookie(value);
            } else if (isSecretKey(n)) {
                result = REDACTED;
            } else if (IP_HEADERS.contains(n)) {
                result = pseudonymizeIps(value);
            } else {
                result = scrubString(value);
            }
            header.put("value", result);
        }
    }

    private String redactCookieHeader(String value) {
        List<String> parts = new ArrayList<>();
        for (String pair : value.split(";")) {
            int eq = pair.indexOf('=');
            parts.add(eq < 0 ? pair.trim() : pair.substring(0, eq).trim() + "=" + REDACTED);
        }
        return String.join("; ", parts);
    }

    private String redactSetCookie(String value) {
        int semicolon = value.indexOf(';');
        String first = semicolon < 0 ? value : value.substring(0, semicolon);
        String attributes = semicolon < 0 ? "" : value.substring(semicolon);
        int eq = first.indexOf('=');
        return (eq < 0 ? first : first.substring(0, eq) + "=" + REDACTED) + attributes;
    }

    private void redactCookies(JsonNode cookies) {
        if (cookies == null || !cookies.isArray()) {
            return;
        }
        for (JsonNode cookie : cookies) {
            if (cookie.isObject() && cookie.has("value")) {
                ((ObjectNode) cookie).put("value", REDACTED);
            }
        }
    }

    /** HAR {@code queryString} / {@code postData.params}: arrays of {name, value}. */
    private void anonymizeNameValues(JsonNode list) {
        if (list == null || !list.isArray()) {
            return;
        }
        for (JsonNode item : list) {
            if (item.isObject() && item.path("name").isTextual() && item.path("value").isTextual()) {
                ObjectNode pair = (ObjectNode) item;
                pair.put("value", maskValue(pair.get("name").asText(), pair.get("value").asText()));
            }
        }
    }

    // ---------------------------------------------------------------- bodies

    private void anonymizeBody(ObjectNode container, String mimeType) {
        if (!container.path("text").isTextual()) {
            return;
        }
        String text = container.get("text").asText();
        if ("base64".equalsIgnoreCase(container.path("encoding").asText(""))) {
            container.remove("encoding");
            container.put("text", "[base64 body omitted, " + text.length() + " chars]");
            return;
        }

        String mime = mimeType.toLowerCase(Locale.ROOT);
        String result;
        int limit = TEXT_BODY_LIMIT;

        String json = anonymizeJsonText(text);
        if (json != null) {
            result = json;
            limit = JSON_BODY_LIMIT;
        } else if (mime.contains("x-www-form-urlencoded")) {
            result = anonymizeForm(text);
        } else {
            result = anonymizeText(text);
        }
        container.put("text", truncate(result, limit));
    }

    /** Handles plain JSON and newline-delimited JSON (e.g. Sentry envelopes). Returns null if not JSON. */
    private String anonymizeJsonText(String text) {
        String trimmed = text.trim();
        if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(walk(MAPPER.readTree(trimmed)));
        } catch (Exception notSingleDocument) {
            // fall through to NDJSON
        }
        try {
            List<String> out = new ArrayList<>();
            for (String line : trimmed.split("\\R")) {
                if (!line.isBlank()) {
                    out.add(MAPPER.writeValueAsString(walk(MAPPER.readTree(line))));
                }
            }
            return String.join("\n", out);
        } catch (Exception notNdjson) {
            return null;
        }
    }

    private String anonymizeForm(String text) {
        List<String> out = new ArrayList<>();
        for (String pair : text.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                out.add(scrubString(pair));
                continue;
            }
            String key = pair.substring(0, eq);
            String value = decode(pair.substring(eq + 1));
            out.add(key + "=" + maskValue(decode(key), value));
        }
        return String.join("&", out);
    }

    private String anonymizeText(String text) {
        String s = replace(JSON_PAIR, text, m -> {
            String masked = maskIfSensitive(m.group(2), m.group(3));
            return m.group(1) + (masked != null ? masked : m.group(3)) + m.group(4);
        });
        s = replace(HIDDEN_INPUT, s, m -> {
            String masked = maskIfSensitive(m.group(2), m.group(3));
            return m.group(1) + (masked != null ? masked : m.group(3)) + m.group(4);
        });
        s = replace(CSRF_META, s, m -> m.group(1) + REDACTED + m.group(3));
        return scrubString(s);
    }

    /** Recursively masks values by key name; also handles {"name": "...", "value": "..."} pairs. */
    private JsonNode walk(JsonNode node) {
        if (node.isObject()) {
            ObjectNode obj = (ObjectNode) node;
            String pairName = obj.path("name").isTextual() && obj.path("value").isTextual()
                    ? obj.get("name").asText() : null;
            List<String> names = new ArrayList<>();
            Iterator<String> it = obj.fieldNames();
            while (it.hasNext()) {
                names.add(it.next());
            }
            for (String key : names) {
                JsonNode child = obj.get(key);
                if (child.isTextual()) {
                    String effectiveKey = pairName != null && key.equals("value") ? pairName : key;
                    obj.put(key, maskValue(effectiveKey, child.asText()));
                } else if (child.isNumber()) {
                    String masked = maskIfSensitive(key, child.asText());
                    if (masked != null) {
                        obj.put(key, masked);
                    }
                } else if (child.isContainerNode()) {
                    obj.set(key, walk(child));
                }
            }
        } else if (node.isArray()) {
            ArrayNode arr = (ArrayNode) node;
            for (int i = 0; i < arr.size(); i++) {
                JsonNode child = arr.get(i);
                if (child.isTextual()) {
                    arr.set(i, arr.textNode(scrubString(child.asText())));
                } else if (child.isContainerNode()) {
                    arr.set(i, walk(child));
                }
            }
        }
        return node;
    }

    // ---------------------------------------------------------------- masking primitives

    /** Masked value if the key is sensitive, otherwise the value with generic scrubbing applied. */
    private String maskValue(String key, String value) {
        String masked = maskIfSensitive(key, value);
        return masked != null ? masked : scrubString(value);
    }

    /** Returns the replacement if {@code key} is a sensitive key, or null if it is not. */
    private String maskIfSensitive(String key, String value) {
        String n = normalize(key);
        if (isSecretKey(n)) {
            return REDACTED;
        }
        if (IP_KEYS.contains(n)) {
            return value.isBlank() ? value : pseudonym("ip", value);
        }
        String label = piiLabel(n);
        if (label != null) {
            return value.isBlank() ? value : pseudonym(label, value);
        }
        return null;
    }

    private static boolean isSecretKey(String n) {
        if (SECRET_EXACT.contains(n)) {
            return true;
        }
        for (String part : SECRET_CONTAINS) {
            if (n.contains(part)) {
                return true;
            }
        }
        return false;
    }

    private static String piiLabel(String n) {
        if (PII_EXACT.contains(n)) {
            return n;
        }
        if (n.contains("email")) {
            return "email";
        }
        if (n.contains("phone")) {
            return "phone";
        }
        return null;
    }

    /** URL query params, emails, JWTs and Authorization schemes inside arbitrary text. */
    String scrubString(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        s = replace(URL_PARAM, s, m -> {
            String masked = maskIfSensitive(decode(m.group(2)), decode(m.group(3)));
            return m.group(1) + m.group(2) + "=" + (masked != null ? masked : m.group(3));
        });
        s = replace(EMAIL, s, m -> {
            String all = m.group();
            if (NOT_A_TLD.contains(m.group(1).toLowerCase(Locale.ROOT)) || all.endsWith("@example.invalid")) {
                return all;
            }
            return pseudonym("email", all);
        });
        s = JWT.matcher(s).replaceAll(Matcher.quoteReplacement(REDACTED));
        s = AUTH_SCHEME.matcher(s).replaceAll("$1 " + Matcher.quoteReplacement(REDACTED));
        return s;
    }

    private String pseudonymizeIps(String value) {
        String s = replace(IPV4, value, m -> pseudonym("ip", m.group()));
        return replace(IPV6, s, m -> pseudonym("ip", m.group()));
    }

    private String pseudonym(String label, String value) {
        Map<String, String> byValue = pseudonyms.computeIfAbsent(label, k -> new HashMap<>());
        String existing = byValue.get(value);
        if (existing != null) {
            return existing;
        }
        int index = byValue.size() + 1;
        String created = label.equals("email") ? "email-" + index + "@example.invalid" : label + "-" + index;
        byValue.put(value, created);
        return created;
    }

    private static String replace(Pattern pattern, String input, java.util.function.Function<MatchResult, String> fn) {
        return pattern.matcher(input).replaceAll(m -> Matcher.quoteReplacement(fn.apply(m)));
    }

    private static String normalize(String key) {
        return key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }

    private static String truncate(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        return text.substring(0, limit) + "\n...[truncated " + (text.length() - limit) + " chars]";
    }
}

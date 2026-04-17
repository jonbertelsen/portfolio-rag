package app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class SitemapToDifyApp {

    private static final ObjectMapper MAPPER = new ObjectMapper();



    public static List<String> fetchUrlsFromSitemap(HttpClient httpClient, String sitemapUrl)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(sitemapUrl))
                .GET()
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/xml,text/xml")
                .build();

        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Failed to fetch sitemap. HTTP " + response.statusCode());
        }

        return parseSitemapXml(response.body());
    }

    private static List<String> parseSitemapXml(byte[] xmlBytes) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);

            Document document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xmlBytes));

            NodeList locNodes = document.getElementsByTagNameNS("*", "loc");

            List<String> urls = new ArrayList<>();
            for (int i = 0; i < locNodes.getLength(); i++) {
                String value = locNodes.item(i).getTextContent();
                if (value != null && !value.isBlank()) {
                    urls.add(value.trim());
                }
            }

            return urls;
        } catch (Exception e) {
            throw new IllegalStateException("Could not parse sitemap XML.", e);
        }
    }

    static String fetchMarkdownFromJina(HttpClient httpClient, String pageUrl)
            throws IOException, InterruptedException {
        String jinaUrl = "https://r.jina.ai/http://" + stripProtocol(pageUrl);

        HttpRequest request = HttpRequest.newBuilder(URI.create(jinaUrl))
                .GET()
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "text/markdown,text/plain;q=0.9,*/*;q=0.8")
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Jina Reader failed for " + pageUrl + ". HTTP " + response.statusCode());
        }

        return response.body();
    }

    static DifyCreateResponse uploadTextToDify(
            HttpClient httpClient,
            String difyBaseUrl,
            String datasetId,
            String apiKey,
            String documentName,
            String text
    ) throws IOException, InterruptedException {
        String url = normalizeBaseUrl(difyBaseUrl)
                + "/datasets/" + urlEncode(datasetId) + "/document/create-by-text";

        String body = MAPPER.createObjectNode()
                .put("name", documentName)
                .put("text", text)
                .put("indexing_technique", "high_quality")
                .put("doc_form", "text_model")
                .set("process_rule",
                        MAPPER.createObjectNode()
                                .put("mode", "automatic")
                )
                .toString();

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Dify upload failed. HTTP " + response.statusCode() + " Body: " + response.body());
        }

        JsonNode root = MAPPER.readTree(response.body());
        JsonNode documentNode = root.path("document");

        String documentId = documentNode.path("id").asText(null);
        String batch = root.path("batch").asText(null);

        if (documentId == null || documentId.isBlank()) {
            throw new IOException("Dify response did not contain document.id. Body: " + response.body());
        }

        return new DifyCreateResponse(documentId, batch);
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl.endsWith("/")) {
            return baseUrl.substring(0, baseUrl.length() - 1);
        }
        return baseUrl;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String stripProtocol(String url) {
        return url.replaceFirst("^https?://", "");
    }

    static String toSafeFilename(String url) {
        String withoutProtocol = stripProtocol(url);
        String safe = withoutProtocol.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safe.length() > 180) {
            safe = safe.substring(0, 180);
        }
        return safe;
    }

    record DifyCreateResponse(String documentId, String batch) {}

    record Config(
            String sitemapUrl,
            String difyBaseUrl,
            String datasetId,
            String difyApiKey,
            Path outputDir,
            long delayMs
    ) {
        static Config fromEnv() {
            String sitemapUrl = requireEnv("SITEMAP_URL");
            String difyBaseUrl = requireEnv("DIFY_BASE_URL");
            String datasetId = requireEnv("DIFY_DATASET_ID");
            String difyApiKey = requireEnv("DIFY_API_KEY");

            String outputDir = System.getenv().getOrDefault("OUTPUT_DIR", "markdown_pages");
            long delayMs = Long.parseLong(System.getenv().getOrDefault("DELAY_MS", "1000"));

            return new Config(
                    sitemapUrl,
                    difyBaseUrl,
                    datasetId,
                    difyApiKey,
                    Path.of(outputDir),
                    delayMs
            );
        }

        private static String requireEnv(String key) {
            String value = System.getenv(key);
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Missing required environment variable: " + key);
            }
            return value;
        }
    }
}
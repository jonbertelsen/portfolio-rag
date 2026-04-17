package app;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

//TIP To <b>Run</b> code, press <shortcut actionId="Run"/> or
// click the <icon src="AllIcons.Actions.Execute"/> icon in the gutter.
public class Main {
    public static void main(String[] args) throws Exception {
        SitemapToDifyApp.Config config = SitemapToDifyApp.Config.fromEnv();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        List<String> urls = SitemapToDifyApp.fetchUrlsFromSitemap(httpClient, config.sitemapUrl());

        System.out.println("Found " + urls.size() + " URLs in sitemap.");

        int successCount = 0;
        int failureCount = 0;

        Files.createDirectories(config.outputDir());

        for (int i = 0; i < urls.size(); i++) {
            String pageUrl = urls.get(i);
            System.out.println();
            System.out.println("[" + (i + 1) + "/" + urls.size() + "] Processing: " + pageUrl);

            try {
                String markdown = SitemapToDifyApp.fetchMarkdownFromJina(httpClient, pageUrl);

                if (markdown == null || markdown.isBlank()) {
                    throw new IllegalStateException("Received empty markdown from Jina Reader.");
                }

                String fileName = SitemapToDifyApp.toSafeFilename(pageUrl) + ".md";
                Path filePath = config.outputDir()
                        .resolve(fileName);

                String markdownWithFrontmatter = """
                        ---
                        source: %s
                        ---
                        
                        %s
                        """.formatted(pageUrl, markdown);

                Files.writeString(filePath, markdownWithFrontmatter, StandardCharsets.UTF_8);
                System.out.println("Saved markdown to: " + filePath);

                SitemapToDifyApp.DifyCreateResponse response = SitemapToDifyApp.uploadTextToDify(
                        httpClient,
                        config.difyBaseUrl(),
                        config.datasetId(),
                        config.difyApiKey(),
                        fileName,
                        markdownWithFrontmatter
                );

                System.out.println("Uploaded to Dify. Document ID: " + response.documentId());
                System.out.println("Indexing batch: " + response.batch());

                successCount++;

                Thread.sleep(config.delayMs());
            }
            catch (Exception e) {
                failureCount++;
                System.err.println("Failed for URL: " + pageUrl);
                System.err.println("Reason: " + e.getMessage());
            }
        }

        System.out.println();
        System.out.println("Done.");
        System.out.println("Successful: " + successCount);
        System.out.println("Failed: " + failureCount);
    }
}


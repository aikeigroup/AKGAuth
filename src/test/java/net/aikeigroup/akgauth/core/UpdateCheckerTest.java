package net.aikeigroup.akgauth.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UpdateCheckerTest {

    @Test
    void compareVersionsOrdersSemverCorrectly() {
        assertTrue(UpdateChecker.compareVersions("1.3.1", "1.4.0") < 0);
        assertTrue(UpdateChecker.compareVersions("1.3.1", "v1.4.0") < 0);
        assertTrue(UpdateChecker.compareVersions("1.4.0", "1.4.0") == 0);
        assertTrue(UpdateChecker.compareVersions("1.4.0", "1.3.9") > 0);
        assertTrue(UpdateChecker.compareVersions("1.4.0", "1.4.0.1") < 0);
    }

    @Test
    void parseReleaseExtractsVersionAndJarAsset() {
        String json = """
                {
                  "tag_name": "v1.4.0",
                  "draft": false,
                  "html_url": "https://github.com/aikeigroup/AKGAuth/releases/tag/v1.4.0",
                  "assets": [
                    {
                      "name": "original-AKGAuth-1.4.0.jar",
                      "browser_download_url": "https://example.com/original.jar"
                    },
                    {
                      "name": "AKGAuth-1.4.0.jar",
                      "browser_download_url": "https://example.com/AKGAuth-1.4.0.jar"
                    }
                  ]
                }
                """;
        UpdateChecker.UpdateInfo info = UpdateChecker.parseRelease(json);
        assertNotNull(info);
        assertEquals("1.4.0", info.latestVersion());
        assertEquals("AKGAuth-1.4.0.jar", info.assetName());
        assertEquals("https://example.com/AKGAuth-1.4.0.jar", info.assetDownloadUrl());
    }

    @Test
    void parseReleaseSkipsDraft() {
        String json = """
                {
                  "tag_name": "v1.5.0",
                  "draft": true,
                  "html_url": "https://example.com"
                }
                """;
        assertNull(UpdateChecker.parseRelease(json));
    }
}

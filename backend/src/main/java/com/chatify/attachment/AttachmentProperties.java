package com.chatify.attachment;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "app.attachment")
public record AttachmentProperties(
        Path storagePath,
        long maxImageBytes,
        long maxFileBytes
) {
    public AttachmentProperties {
        if (storagePath == null) storagePath = Path.of("/data/files");
        if (maxImageBytes <= 0) maxImageBytes = 3L * 1024 * 1024;    // 3 MB
        if (maxFileBytes <= 0) maxFileBytes = 20L * 1024 * 1024;     // 20 MB
    }
}

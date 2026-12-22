package ru.eltex.producthub.artifact.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Отдача вложений: просмотр в браузере только для безопасных типов с верным содержимым, остальное скачивается. */
public final class FileResponses {

    private FileResponses() {
    }

    public static ResponseEntity<FileSystemResource> attachment(Path path, String name, long size, boolean inline) throws IOException {
        boolean show = false;
        if (inline && FileTypes.isInlineSafe(name)) {
            try (var in = Files.newInputStream(path)) {
                show = FileTypes.looksValid(FileTypes.extension(name), in.readNBytes(1024));
            }
        }
        MediaType type = show ? (FileTypes.isPlainText(name)
                ? new MediaType("text", "plain", StandardCharsets.UTF_8)
                : MediaType.parseMediaType(FileTypes.mime(name))) : MediaType.APPLICATION_OCTET_STREAM;
        return ResponseEntity.ok().contentType(type).contentLength(size)
                .header(HttpHeaders.CONTENT_DISPOSITION, (show ? ContentDisposition.inline() : ContentDisposition.attachment())
                        .filename(name, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox")
                .body(new FileSystemResource(path));
    }
}

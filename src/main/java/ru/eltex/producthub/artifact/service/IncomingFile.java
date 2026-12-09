package ru.eltex.producthub.artifact.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.springframework.web.multipart.MultipartFile;

import ru.eltex.producthub.artifact.domain.FileRole;

/** Файл, который нужно сохранить в версию артефакта: имя, роль и источник данных. */
public record IncomingFile(String fileName, FileRole role, IoSupplier source) {

    @FunctionalInterface
    public interface IoSupplier {
        InputStream open() throws IOException;
    }

    public static IncomingFile of(Path path, FileRole role) {
        return new IncomingFile(path.getFileName().toString(), role, () -> Files.newInputStream(path));
    }

    public static IncomingFile of(MultipartFile file, FileRole role) {
        return new IncomingFile(safeName(file.getOriginalFilename(), "file"), role, file::getInputStream);
    }

    /** Самое длинное имя файла в байтах UTF-8: большинство файловых систем держат 255, оставляем запас. */
    static final int MAX_NAME_BYTES = 200;

    /**
     * Имя файла из браузера, пригодное для диска: без пути, без управляющих символов и не длиннее {@link #MAX_NAME_BYTES}
     * байт (расширение сохраняется). Иначе длинное русское имя (от ~128 букв) или нулевой символ роняли загрузку с 500.
     */
    public static String safeName(String original, String fallback) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "_").strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            return fallback;
        }
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_NAME_BYTES) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && name.length() - dot <= 20 ? name.substring(dot) : "";
        String base = name.substring(0, name.length() - ext.length());
        while (!base.isEmpty() && (base + ext).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_NAME_BYTES) {
            base = base.substring(0, base.offsetByCodePoints(base.length(), -1));
        }
        return base + ext;
    }
}

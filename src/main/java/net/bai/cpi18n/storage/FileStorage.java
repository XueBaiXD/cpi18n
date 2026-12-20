package net.bai.cpi18n.storage;

import cn.comicalpixel.cpi18n.storage.Storage;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.regex.Pattern;

/** One bounded, atomically replaced record per player. LocaleStorageIo orders all access by UUID. */
public final class FileStorage implements Storage {
    private static final int MAX_BYTES = 64;
    private static final Pattern CODE = Pattern.compile("[a-zA-Z0-9_-]{1," + MAX_BYTES + "}");
    private final Path directory;
    private volatile boolean ready;

    public FileStorage(File dataFolder) {
        directory = dataFolder.toPath().resolve("player-locales");
    }

    @Override
    public void init() throws IOException {
        Files.createDirectories(directory);
        checkDirectory();
        ready = true;
    }

    private void checkDirectory() throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("语言存储目录不可用或为符号链接: " + directory);
        }
    }

    private Path record(UUID id) throws IOException {
        if (!ready) throw new IOException("语言存储未初始化或已关闭");
        checkDirectory();
        Path path = directory.resolve(id.toString() + ".txt");
        try {
            if (!Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile()) {
                throw new IOException("语言记录不是普通文件: " + path);
            }
        } catch (NoSuchFileException absent) {
            // Valid both for a first selection and for an idempotent reset.
        }
        return path;
    }

    @Override
    public String loadLocale(UUID id) throws IOException {
        Path path = record(id);
        ByteBuffer bytes = ByteBuffer.allocate(MAX_BYTES + 1);
        try (FileChannel in = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            while (bytes.hasRemaining() && in.read(bytes) > 0) { /* bounded, even for corrupt files */ }
        } catch (NoSuchFileException absent) {
            checkDirectory();
            return null;
        }
        String code = new String(bytes.array(), 0, bytes.position(), StandardCharsets.UTF_8);
        if (!CODE.matcher(code).matches()) throw new IOException("无效的语言记录: " + path);
        return code;
    }

    @Override
    public void saveLocale(UUID id, String locale) throws IOException {
        if (locale == null || !CODE.matcher(locale).matches()) throw new IllegalArgumentException("无效的语言代码");
        Path target = record(id);
        Path temp = Files.createTempFile(directory, id.toString(), ".tmp");
        try {
            try (FileChannel out = FileChannel.open(temp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(locale);
                while (bytes.hasRemaining()) out.write(bytes);
                out.force(true);
            }
            // Never truncate the last good record, even on a filesystem without atomic replacement.
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public void deleteLocale(UUID id) throws IOException {
        Files.deleteIfExists(record(id));
    }

    @Override
    public void close() {
        ready = false;
    }
}

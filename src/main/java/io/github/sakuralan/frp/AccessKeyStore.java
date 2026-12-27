package io.github.sakuralan.frp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class AccessKeyStore {
    private static final int MAX_LENGTH = 256;
    private final Path path;

    AccessKeyStore(Path directory) {
        path = directory.resolve("access-key.txt");
    }

    String read() throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_LENGTH + 1);
            String key = new String(bytes, StandardCharsets.UTF_8);
            if (!valid(key)) throw new FrpFailure("invalid_key");
            return key;
        } catch (NoSuchFileException missing) {
            return null;
        } catch (IOException exception) {
            if (exception instanceof FrpFailure failure) throw failure;
            throw new FrpFailure("key_read_failed");
        }
    }

    void save(String key) throws IOException {
        try {
            Files.createDirectories(path.getParent());
            Path temporary = Files.createTempFile(path.getParent(), "access-key-", ".tmp");
            try {
                Files.writeString(temporary, key, StandardCharsets.UTF_8);
                try {
                    Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new FrpFailure("key_save_failed");
        }
    }

    void clear() throws IOException {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            throw new FrpFailure("key_clear_failed");
        }
    }

    static boolean valid(String key) {
        return !key.isEmpty() && key.length() <= MAX_LENGTH
                && key.chars().allMatch(character -> character > 32 && character < 127);
    }
}

package io.github.sakuralan.frp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class Frpc {
    private static final String ACCESS_KEY_VARIABLE = "SAKURA_LAN_ACCESS_KEY";
    private final Path executable;

    Frpc(Path executable) {
        this.executable = executable.toAbsolutePath();
    }

    Process start(String config, String key) throws IOException {
        String suffix = config.contains("[common]") ? ".ini" : ".toml";
        Path temporary = Files.createTempFile("sakura-lan-", suffix);
        temporary.toFile().deleteOnExit();
        try {
            boolean needsKey = config.contains(key);
            String contents = needsKey ? config.replace(key, "{{ .Envs." + ACCESS_KEY_VARIABLE + " }}") : config;
            Files.writeString(temporary, contents, StandardCharsets.UTF_8);
            ProcessBuilder builder = new ProcessBuilder(executable.toString(), "-n", "-c", temporary.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            if (needsKey) builder.environment().put(ACCESS_KEY_VARIABLE, key);
            Process process = builder.start();
            process.onExit().thenRun(() -> {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
            });
            process.getOutputStream().close();
            return process;
        } catch (IOException exception) {
            Files.deleteIfExists(temporary);
            throw new FrpFailure("client_exit");
        }
    }
}

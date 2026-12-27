package io.github.sakuralan.frp;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

final class FrpcInstaller {
    private static final Pattern RELEASE_PATH = Pattern.compile(
            "/natfrp/client/frpc/(0\\.\\d+\\.\\d+-sakura-\\d+(?:\\.\\d+)*)/([A-Za-z0-9_.-]+)");
    private static final long MAX_SIZE = 64L * 1024 * 1024;
    private final SakuraApi api;
    private final Path directory;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    FrpcInstaller(SakuraApi api, Path directory) {
        this.api = api;
        this.directory = directory;
    }

    Installed prepare(Runnable onDownload) throws IOException, InterruptedException {
        String architecture = platform(System.getProperty("os.name"), System.getProperty("os.arch"));
        Artifact artifact = api.frpcArtifact(architecture);
        Path path = directory.resolve(artifact.architecture()).resolve(artifact.version()).resolve(artifact.executable());
        if (!matches(path, artifact)) {
            onDownload.run();
            download(artifact, path);
        }
        return new Installed(path, artifact.version());
    }

    void download(Artifact artifact, Path target) throws IOException, InterruptedException {
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), "frpc-", ".part");
        try {
            fetch(artifact, temporary);
            if (!matches(temporary, artifact)) throw new FrpFailure("client_integrity");
            if (Files.getFileAttributeView(temporary, PosixFileAttributeView.class) != null) {
                Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rwx------"));
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            if (exception instanceof FrpFailure failure) throw failure;
            throw new FrpFailure("client_download");
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void fetch(Artifact artifact, Path temporary) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(artifact.url()).timeout(Duration.ofMinutes(2)).GET().build();
        var transfer = client.sendAsync(request, info -> {
            if (info.statusCode() != 200) return HttpResponse.BodySubscribers.<Path>replacing(null);
            return HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofFile(temporary,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING), artifact.size());
        });
        try {
            if (transfer.get(2, TimeUnit.MINUTES).statusCode() != 200) throw new FrpFailure("client_download");
        } catch (ExecutionException | TimeoutException exception) {
            throw new FrpFailure("client_download");
        } finally {
            if (!transfer.isDone()) transfer.cancel(true);
        }
    }

    static boolean matches(Path path, Artifact artifact) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != artifact.size()) return false;
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException exception) {
            throw new FrpFailure("client_integrity");
        }
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[32 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest()).equals(artifact.hash());
    }

    static String platform(String systemName, String cpuName) throws FrpFailure {
        String system = systemName.toLowerCase(Locale.ROOT);
        String platform;
        if (system.startsWith("windows")) platform = "windows";
        else if (system.startsWith("linux")) platform = "linux";
        else if (system.startsWith("mac") || system.startsWith("darwin")) platform = "darwin";
        else throw new FrpFailure("client_platform");
        String cpu = switch (cpuName.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "amd64";
            case "aarch64", "arm64" -> "arm64";
            case "x86", "i386", "i686" -> "386";
            default -> throw new FrpFailure("client_platform");
        };
        return platform + "_" + cpu;
    }

    record Artifact(URI url, String architecture, String version, String hash, long size) {
        static Artifact official(String address, String architecture, String digest, long size) throws FrpFailure {
            URI url;
            try {
                url = URI.create(address);
            } catch (IllegalArgumentException exception) {
                throw new FrpFailure("client_catalog");
            }
            if (!"https".equalsIgnoreCase(url.getScheme()) || !"nya.globalslb.net".equalsIgnoreCase(url.getHost())
                    || url.getRawUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)
                    || url.getRawQuery() != null || url.getRawFragment() != null) {
                throw new FrpFailure("client_catalog");
            }
            String filename = "frpc_" + architecture + (architecture.startsWith("windows_") ? ".exe" : "");
            var match = RELEASE_PATH.matcher(url.getRawPath());
            if (!match.matches() || !match.group(2).equals(filename) || size < 1 || size > MAX_SIZE
                    || !digest.matches("[0-9A-Fa-f]{32}")) {
                throw new FrpFailure("client_catalog");
            }
            return new Artifact(url, architecture, match.group(1), digest.toLowerCase(Locale.ROOT), size);
        }

        String executable() {
            return architecture.startsWith("windows_") ? "frpc.exe" : "frpc";
        }
    }

    record Installed(Path executable, String version) {}
}

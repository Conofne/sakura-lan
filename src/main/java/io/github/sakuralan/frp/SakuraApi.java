package io.github.sakuralan.frp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class SakuraApi {
    private static final URI ENDPOINT = URI.create("https://api.natfrp.com/v4/");
    private static final int ACCEPTS_CREATION = 1 << 2;
    private static final int REQUIRES_ACCESS_AUTH = 1 << 8;
    private static final int OFFLINE = 1 << 9;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
    private final URI endpoint;

    public SakuraApi() {
        this(ENDPOINT);
    }

    SakuraApi(URI endpoint) {
        this.endpoint = endpoint;
    }

    public Account login(String key) throws IOException, InterruptedException {
        JsonObject result = json(key, "user/info", null).getAsJsonObject();
        return new Account(result.get("name").getAsString(), result.getAsJsonObject("group").get("level").getAsInt());
    }

    public List<Node> nodes(String key) throws IOException, InterruptedException {
        List<Node> results = new ArrayList<>();
        json(key, "nodes", null).getAsJsonObject().entrySet().forEach(entry -> {
            JsonObject data = entry.getValue().getAsJsonObject();
            results.add(new Node(Integer.parseInt(entry.getKey()), data.get("name").getAsString(),
                    data.get("host").getAsString(), data.get("vip").getAsInt(), data.get("flag").getAsInt()));
        });
        return results.stream().sorted(Comparator.comparing(Node::name).thenComparingInt(Node::id)).toList();
    }

    public List<Tunnel> tunnels(String key) throws IOException, InterruptedException {
        List<Tunnel> results = new ArrayList<>();
        for (JsonElement entry : json(key, "tunnels", null).getAsJsonArray()) {
            JsonObject data = entry.getAsJsonObject();
            if (data.get("type").getAsString().equals("tcp")) {
                results.add(new Tunnel(data.get("id").getAsInt(), data.get("name").getAsString(),
                        data.get("node").getAsInt(), data.get("local_ip").getAsString(),
                        data.get("local_port").getAsInt(), data.get("remote").getAsString(),
                        data.get("status").getAsInt(), data.get("online").getAsBoolean()));
            }
        }
        return results.stream().sorted(Comparator.comparing(Tunnel::name).thenComparingInt(Tunnel::id)).toList();
    }

    public int create(String key, String name, Node node, int port) throws IOException, InterruptedException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name);
        body.addProperty("type", "tcp");
        body.addProperty("node", node.id());
        body.addProperty("local_ip", "127.0.0.1");
        body.addProperty("local_port", port);
        return json(key, "tunnels", body).getAsJsonObject().get("id").getAsInt();
    }

    String config(String key, int tunnelId, String version) throws IOException, InterruptedException {
        String form = "query=" + tunnelId + "&frpc=" + URLEncoder.encode(version, StandardCharsets.UTF_8);
        String config = request(key, "tunnel/config", form, "application/x-www-form-urlencoded");
        String start = config.stripLeading();
        if (start.isEmpty() || start.startsWith("{") || start.startsWith("<")) {
            throw new FrpFailure("config");
        }
        return config;
    }

    FrpcInstaller.Artifact frpcArtifact(String architecture) throws IOException, InterruptedException {
        JsonObject artifacts;
        try {
            artifacts = json(null, "system/clients?download=true", null).getAsJsonObject()
                    .getAsJsonObject("frpc").getAsJsonObject("archs");
        } catch (RuntimeException exception) {
            throw new FrpFailure("client_catalog");
        }
        if (artifacts == null) throw new FrpFailure("client_catalog");
        if (!artifacts.has(architecture)) throw new FrpFailure("client_platform");
        try {
            JsonObject entry = artifacts.getAsJsonObject(architecture);
            return FrpcInstaller.Artifact.official(entry.get("url").getAsString(), architecture,
                    entry.get("hash").getAsString(), entry.get("size").getAsLong());
        } catch (RuntimeException exception) {
            throw new FrpFailure("client_catalog");
        }
    }

    private JsonElement json(String key, String route, JsonObject body) throws IOException, InterruptedException {
        return JsonParser.parseString(request(key, route, body == null ? null : body.toString(), "application/json"));
    }

    private String request(String key, String route, String body, String contentType) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint.resolve(route)).timeout(Duration.ofSeconds(8))
                .header("User-Agent", "Sakura-LAN");
        if (key != null) request.header("Authorization", "Bearer " + key);
        if (body != null) {
            request.header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body));
        }
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        int code = response.statusCode();
        if (code == 401 || code == 403) throw new FrpFailure("authorization");
        if (code == 429) throw new FrpFailure("rate_limit");
        if (code < 200 || code >= 300) throw new FrpFailure("api");
        return response.body();
    }

    public record Account(String name, int level) {}

    public record Node(int id, String name, String host, int vip, int flags) {
        public boolean allowsCreation(Account account) {
            return vip <= account.level() && (flags & ACCEPTS_CREATION) != 0
                    && (flags & (OFFLINE | REQUIRES_ACCESS_AUTH)) == 0;
        }

        public boolean supportsDirectJoin() {
            return (flags & (OFFLINE | REQUIRES_ACCESS_AUTH)) == 0;
        }
    }

    public record Tunnel(int id, String name, int node, String localIp, int localPort, String remote,
                         int status, boolean online) {
        public boolean targets(int port) {
            return localPort == port && (localIp.equals("127.0.0.1") || localIp.equalsIgnoreCase("localhost"));
        }

        public String address(Node server) throws FrpFailure {
            try {
                int remotePort = Integer.parseInt(remote);
                String host = server.host();
                if (remotePort < 1 || remotePort > 65535 || !host.matches("[A-Za-z0-9.-]+")) {
                    throw new FrpFailure("address");
                }
                return host + ":" + remotePort;
            } catch (NumberFormatException exception) {
                throw new FrpFailure("address");
            }
        }
    }
}

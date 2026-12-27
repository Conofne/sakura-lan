package io.github.sakuralan.frp;

import io.github.sakuralan.frp.SakuraApi.Account;
import io.github.sakuralan.frp.SakuraApi.Node;
import io.github.sakuralan.frp.SakuraApi.Tunnel;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class LanSession implements AutoCloseable {
    private static final ExecutorService WORKERS = Executors.newVirtualThreadPerTaskExecutor();

    private final Executor dispatch;
    private final SakuraApi api;
    private final AccessKeyStore keys;
    private final FrpcInstaller installer;
    private int port;
    private long worldGeneration;
    private long operationId;
    private boolean worldOperation;
    private volatile boolean closed;
    private Future<?> pending;
    private Process process;
    private String accessKey;
    private Account account;
    private Catalog catalog = new Catalog(List.of(), List.of());
    private String status = "idle";
    private String address;
    private int preferredTunnel;
    private int revision;

    public LanSession(Path directory, Executor dispatch) {
        this(directory, dispatch, new SakuraApi());
    }

    LanSession(Path directory, Executor dispatch, SakuraApi api) {
        this.api = api;
        this.keys = new AccessKeyStore(directory);
        this.installer = new FrpcInstaller(api, directory.resolve("bin"));
        this.dispatch = dispatch;
    }

    public int port() { return port; }
    public boolean lanOpen() { return port > 0; }
    public boolean closed() { return closed; }
    public boolean busy() { return pending != null; }
    public Account account() { return account; }
    public Catalog catalog() { return catalog; }
    public String address() { return address; }
    public String status() { return status; }
    public int revision() { return revision; }
    public int preferredTunnel() { return preferredTunnel; }

    public synchronized void setPort(int nextPort) {
        if (port == nextPort) return;
        port = nextPort;
        worldGeneration++;
        boolean hadTunnelWork = process != null || address != null || worldOperation;
        if (worldOperation) cancelPending();
        stopProcess();
        address = null;
        if (hadTunnelWork) update("stopped");
        else revision++;
    }

    public void restoreLogin() {
        if (closed || busy() || account != null) return;
        submit("restoring_login", () -> {
            String key = keys.read();
            return key == null ? null : new Login(key, api.login(key));
        }, this::acceptLogin);
    }

    public void login(String input) {
        if (closed || busy() || account != null) return;
        String key = input.strip();
        if (!AccessKeyStore.valid(key)) {
            update("invalid_key");
            return;
        }
        submit("signing_in", () -> {
            Account result = api.login(key);
            keys.save(key);
            return new Login(key, result);
        }, this::acceptLogin);
    }

    private void acceptLogin(Login login) {
        if (login == null) {
            update("idle");
            return;
        }
        accessKey = login.key();
        account = login.account();
        refresh();
    }

    public void refresh() {
        if (!canEdit()) return;
        String key = accessKey;
        submit("loading", () -> fetchCatalog(key), result -> {
            catalog = result;
            update("idle");
        });
    }

    public void create(String input, Node node) {
        if (!canEdit() || !lanOpen()) return;
        if (node == null || !node.allowsCreation(account) || input.isBlank()) {
            update("invalid_tunnel");
            return;
        }
        String key = accessKey;
        int targetPort = port;
        submit("creating", true, () -> api.create(key, input.strip(), node, targetPort), tunnelId -> {
            preferredTunnel = tunnelId;
            submit("created_loading", () -> fetchCatalog(key), result -> {
                catalog = result;
                update("created");
            }, ignored -> update("created_refresh"));
        }, this::update);
    }

    public void start(Tunnel selected) {
        if (!canEdit() || !lanOpen() || selected == null) return;
        String key = accessKey;
        int targetPort = port;
        long generation = worldGeneration;
        submit("starting", true, () -> startAndConfirm(key, selected.id(), targetPort, generation), result -> {
            address = result;
            update("online");
        }, this::update);
    }

    public void stop() {
        if (closed || busy() || address == null) return;
        stopProcess();
        address = null;
        update("stopped");
    }

    public void tick() {
        if (address != null && !processAlive()) {
            address = null;
            update("client_exit");
        }
    }

    public void logout() {
        if (closed || busy() || account == null) return;
        submit("signing_out", () -> {
            keys.clear();
            return null;
        }, ignored -> {
            stopProcess();
            accessKey = null;
            account = null;
            address = null;
            preferredTunnel = 0;
            catalog = new Catalog(List.of(), List.of());
            update("idle");
        });
    }

    @Override
    public void close() {
        closed = true;
        cancelPending();
        stopProcess();
        accessKey = null;
        account = null;
        address = null;
    }

    private boolean canEdit() {
        return !closed && !busy() && accessKey != null && address == null;
    }

    private Catalog fetchCatalog(String key) throws IOException, InterruptedException {
        return new Catalog(api.nodes(key), api.tunnels(key));
    }

    private String startAndConfirm(String key, int id, int targetPort, long generation) throws IOException, InterruptedException {
        Tunnel tunnel = findTunnel(key, id);
        if (!tunnel.targets(targetPort)) throw new FrpFailure("target_mismatch");
        if (tunnel.online()) throw new FrpFailure("already_online");
        if (tunnel.status() != 0) throw new FrpFailure("disabled_tunnel");
        Node node = api.nodes(key).stream().filter(candidate -> candidate.id() == tunnel.node()).findFirst()
                .orElseThrow(() -> new FrpFailure("node_unavailable"));
        if (!node.supportsDirectJoin()) throw new FrpFailure("node_unavailable");
        String destination = tunnel.address(node);
        startupStatus("checking_client", generation);
        var installed = installer.prepare(() -> startupStatus("downloading_client", generation));
        startupStatus("starting", generation);
        String config = api.config(key, id, installed.version());
        Process running;
        synchronized (this) {
            if (closed || generation != worldGeneration) throw new InterruptedException();
            running = new Frpc(installed.executable()).start(config, key);
            process = running;
        }
        boolean succeeded = false;
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
            while (System.nanoTime() < deadline) {
                Thread.sleep(3000);
                if (!running.isAlive()) throw new FrpFailure("client_exit");
                Tunnel current = findTunnel(key, id);
                if (current.online() && running.isAlive()) {
                    succeeded = true;
                    return destination;
                }
            }
            throw new FrpFailure("timeout");
        } finally {
            if (!succeeded) {
                synchronized (this) {
                    if (process == running) stopProcess();
                }
            }
        }
    }

    private Tunnel findTunnel(String key, int id) throws IOException, InterruptedException {
        return api.tunnels(key).stream().filter(tunnel -> tunnel.id() == id).findFirst()
                .orElseThrow(() -> new FrpFailure("missing_tunnel"));
    }

    private void startupStatus(String progress, long generation) {
        dispatch.execute(() -> {
            if (!closed && worldOperation && worldGeneration == generation) update(progress);
        });
    }

    private synchronized boolean processAlive() {
        return process != null && process.isAlive();
    }

    private synchronized void stopProcess() {
        if (process != null) process.destroyForcibly();
        process = null;
    }

    private void update(String next) {
        status = next;
        revision++;
    }

    private <T> void submit(String progress, Operation<T> operation, Consumer<T> success) {
        submit(progress, operation, success, this::update);
    }

    private <T> void submit(String progress, Operation<T> operation, Consumer<T> success, Consumer<String> failure) {
        submit(progress, false, operation, success, failure);
    }

    private <T> void submit(String progress, boolean needsWorld, Operation<T> operation, Consumer<T> success, Consumer<String> failure) {
        long id = ++operationId;
        worldOperation = needsWorld;
        update(progress);
        pending = WORKERS.submit(() -> {
            try {
                T result = operation.run();
                dispatch.execute(() -> {
                    finish(id, () -> success.accept(result));
                });
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException exception) {
                String reason = exception instanceof FrpFailure ? exception.getMessage() : "request_failed";
                dispatch.execute(() -> {
                    finish(id, () -> failure.accept(reason));
                });
            }
        });
    }

    private void finish(long id, Runnable completion) {
        if (closed || operationId != id) return;
        pending = null;
        worldOperation = false;
        completion.run();
    }

    private void cancelPending() {
        operationId++;
        if (pending != null) pending.cancel(true);
        pending = null;
        worldOperation = false;
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run() throws IOException, InterruptedException;
    }

    public record Catalog(List<Node> nodes, List<Tunnel> tunnels) {}

    private record Login(String key, Account account) {}
}

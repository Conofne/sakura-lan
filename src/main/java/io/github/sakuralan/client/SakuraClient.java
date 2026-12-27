package io.github.sakuralan.client;

import io.github.sakuralan.frp.LanSession;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

public final class SakuraClient {
    private static IntegratedServer owner;
    private static LanSession session;

    private SakuraClient() {}

    public static boolean available(Minecraft client) {
        return client.getSingleplayerServer() != null;
    }

    public static LanSession session(Minecraft client) {
        tick(client);
        return session;
    }

    public static void tick(Minecraft client) {
        if (session == null) {
            session = new LanSession(FabricLoader.getInstance().getConfigDir().resolve("sakura-lan"), client::execute);
            session.restoreLogin();
        }
        IntegratedServer world = client.getSingleplayerServer();
        if (owner != world) {
            session.setPort(0);
            owner = world;
        }
        session.setPort(world != null && world.isPublished() && world.getPort() > 0 ? world.getPort() : 0);
        session.tick();
    }

    public static void leaveWorld() {
        if (session != null) session.setPort(0);
        owner = null;
    }

    public static void stop() {
        if (session != null) session.close();
        session = null;
        owner = null;
    }
}

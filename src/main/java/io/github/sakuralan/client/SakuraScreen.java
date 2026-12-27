package io.github.sakuralan.client;

import io.github.sakuralan.frp.LanSession;
import io.github.sakuralan.frp.SakuraApi.Node;
import io.github.sakuralan.frp.SakuraApi.Tunnel;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

public final class SakuraScreen extends Screen {
    private final Screen parent;
    private final LanSession session;
    private final boolean creating;
    private int left;
    private int top;
    private int panelWidth;
    private int seenRevision;
    private int seenPreferred;
    private int tunnelIndex;
    private int nodeIndex;
    private EditBox keyBox;
    private EditBox nameBox;
    private String draftName = "minecraft-lan";

    public SakuraScreen(Screen parent, LanSession session) {
        this(parent, session, false);
    }

    private SakuraScreen(Screen parent, LanSession session, boolean creating) {
        super(text(creating ? "create_title" : "title"));
        this.parent = parent;
        this.session = session;
        this.creating = creating;
    }

    @Override
    protected void init() {
        if (keyBox != null) keyBox.setValue("");
        keyBox = null;
        nameBox = null;
        panelWidth = Math.min(280, width - 24);
        left = (width - panelWidth) / 2;
        top = Math.max(18, height / 2 - 88);
        seenRevision = session.revision();
        boolean idle = !session.busy() && !session.closed();
        if (creating) {
            createWidgets(idle);
        } else if (session.account() == null) {
            loginWidgets(idle);
        } else if (session.address() != null) {
            button("copy", 66, 0, panelWidth, () -> {
                minecraft.keyboardHandler.setClipboard(session.address());
            }, idle);
            button("stop", 92, 0, panelWidth, session::stop, idle);
        } else {
            tunnelWidgets(idle);
        }
        button("back", 150, 0, panelWidth, this::onClose, true);
    }

    private void loginWidgets(boolean idle) {
        keyBox = new EditBox(font, left, top + 55, panelWidth, 20, text("key")) {
            @Override
            protected MutableComponent createNarrationMessage() {
                return text("key");
            }

            @Override
            public boolean keyPressed(KeyEvent event) {
                return event.isCopy() || event.isCut() || super.keyPressed(event);
            }
        };
        keyBox.setMaxLength(256);
        keyBox.setHint(text("key"));
        keyBox.addFormatter((value, offset) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        keyBox.setEditable(idle);
        addRenderableWidget(keyBox);
        if (idle) setInitialFocus(keyBox);
        button("login", 81, 0, panelWidth, this::login, idle);
    }

    private void login() {
        String value = keyBox.getValue();
        keyBox.setValue("");
        session.login(value);
    }

    private void tunnelWidgets(boolean idle) {
        List<Tunnel> tunnels = session.catalog().tunnels();
        if (seenPreferred != session.preferredTunnel()) {
            for (int index = 0; index < tunnels.size(); index++) {
                if (tunnels.get(index).id() == session.preferredTunnel()) {
                    tunnelIndex = index;
                    seenPreferred = session.preferredTunnel();
                    break;
                }
            }
        }
        int half = (panelWidth - 4) / 2;
        selector(57, tunnels.size(), () -> tunnelIndex--, () -> tunnelIndex++, idle);
        boolean lanOpen = session.lanOpen();
        button("start", 83, 0, half, () -> session.start(currentTunnel()), idle && lanOpen && currentTunnel() != null)
                .setTooltip(Tooltip.create(text(lanOpen ? "download_notice" : "lan_required")));
        button("create", 83, half + 4, panelWidth - half - 4,
                () -> minecraft.gui.setScreen(new SakuraScreen(this, session, true)), idle && lanOpen)
                .setTooltip(lanOpen ? null : Tooltip.create(text("lan_required")));
        button("refresh", 109, 0, half, session::refresh, idle);
        button("logout", 109, half + 4, panelWidth - half - 4, session::logout, idle);
    }

    private void createWidgets(boolean idle) {
        nameBox = new EditBox(font, left, top + 51, panelWidth, 20, text("name"));
        nameBox.setHint(text("name"));
        nameBox.setMaxLength(32);
        nameBox.setValue(draftName);
        nameBox.setResponder(value -> draftName = value);
        nameBox.setEditable(idle);
        addRenderableWidget(nameBox);
        List<Node> nodes = availableNodes();
        selector(78, nodes.size(), () -> nodeIndex--, () -> nodeIndex++, idle);
        button("create", 104, 0, panelWidth, () -> {
            List<Node> choices = availableNodes();
            if (!choices.isEmpty()) session.create(draftName, choices.get(Math.floorMod(nodeIndex, choices.size())));
        }, idle && session.lanOpen() && !nodes.isEmpty());
    }

    private void selector(int row, int count, Runnable previous, Runnable next, boolean idle) {
        button("previous", row, 0, 22, previous, idle && count > 1);
        button("next", row, panelWidth - 22, 22, next, idle && count > 1);
    }

    private Button button(String label, int row, int offset, int buttonWidth, Runnable action, boolean enabled) {
        Button button = Button.builder(text(label), widget -> action.run())
                .bounds(left + offset, top + row, buttonWidth, 20).build();
        button.active = enabled;
        return addRenderableWidget(button);
    }

    private List<Node> availableNodes() {
        if (session.account() == null) return List.of();
        return session.catalog().nodes().stream().filter(node -> node.allowsCreation(session.account())).toList();
    }

    private Tunnel currentTunnel() {
        List<Tunnel> tunnels = session.catalog().tunnels();
        return tunnels.isEmpty() ? null : tunnels.get(Math.floorMod(tunnelIndex, tunnels.size()));
    }

    @Override
    public void tick() {
        if (session.closed()) {
            minecraft.gui.setScreen(null);
        } else if (seenRevision != session.revision()) {
            if (creating && (session.status().equals("created") || session.status().equals("created_refresh"))) {
                onClose();
            } else {
                rebuildWidgets();
            }
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tickDelta) {
        super.extractRenderState(graphics, mouseX, mouseY, tickDelta);
        line(graphics, getTitle(), 0, panelWidth, 0xFFFFFFFF);
        line(graphics, session.lanOpen() ? text("port", session.port()) : text("lan_closed"), 16, panelWidth, 0xFFBBBBBB);
        if (creating) {
            List<Node> nodes = availableNodes();
            line(graphics, text("friends_only"), 33, panelWidth, 0xFFFFCC77);
            line(graphics, nodes.isEmpty() ? text("no_nodes")
                    : Component.literal(nodes.get(Math.floorMod(nodeIndex, nodes.size())).name()), 84, panelWidth - 50, 0xFFFFFFFF);
        } else if (session.address() != null) {
            line(graphics, Component.literal(session.address()), 44, panelWidth, 0xFF88FFAA);
        } else if (session.account() != null) {
            line(graphics, text("account", session.account().name()), 34, panelWidth, 0xFFFFFFFF);
            Tunnel tunnel = currentTunnel();
            line(graphics, tunnel == null ? text("no_tunnels") : text("tunnel", tunnel.name(), tunnel.localPort()),
                    63, panelWidth - 50, 0xFFFFFFFF);
        } else {
            line(graphics, text("key_help"), 34, panelWidth, 0xFFBBBBBB);
        }
        if (!session.status().equals("idle")) {
            line(graphics, text("status." + session.status()), 133, panelWidth, 0xFFFFCC77);
        }
    }

    private void line(GuiGraphicsExtractor graphics, Component message, int row, int maxWidth, int color) {
        graphics.centeredText(font, font.plainSubstrByWidth(message.getString(), maxWidth), width / 2, top + row, color);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (keyBox != null && keyBox.isFocused() && event.isConfirmation() && !session.busy()) {
            login();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void removed() {
        if (keyBox != null) keyBox.setValue("");
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static MutableComponent text(String key, Object... arguments) {
        return Component.translatable("sakura_lan." + key, arguments);
    }
}

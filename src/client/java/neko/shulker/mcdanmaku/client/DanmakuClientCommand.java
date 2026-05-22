package neko.shulker.mcdanmaku.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import neko.shulker.mcdanmaku.bilibili.BiliAuthManager;
import neko.shulker.mcdanmaku.bilibili.BiliDanmakuClient;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

public class DanmakuClientCommand {

    private final BiliDanmakuClient client;
    private final BiliAuthManager authManager;

    public DanmakuClientCommand(BiliDanmakuClient client, BiliAuthManager authManager) {
        this.client = client;
        this.authManager = authManager;
    }

    public void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(
                ClientCommands.literal("danmaku")
                        .then(ClientCommands.literal("set")
                                .then(ClientCommands.argument("roomId", LongArgumentType.longArg(1))
                                        .executes(this::executeSet)))
                        .then(ClientCommands.literal("start")
                                .executes(this::executeStart))
                        .then(ClientCommands.literal("stop")
                                .executes(this::executeStop))
                        .then(ClientCommands.literal("status")
                                .executes(this::executeStatus))
                        .then(ClientCommands.literal("login")
                                .executes(this::executeLogin))
                        .then(ClientCommands.literal("logout")
                                .executes(this::executeLogout))
                        .then(ClientCommands.literal("loginstatus")
                                .executes(this::executeLoginStatus))
        );
    }

    private int executeSet(CommandContext<FabricClientCommandSource> context) {
        long roomId = LongArgumentType.getLong(context, "roomId");
        if (client == null) {
            sendError(context.getSource(), Component.literal("Danmaku client not initialized."));
            return 0;
        }
        client.setRoomId(roomId);
        if (client.isRunning()) {
            sendFeedback(context.getSource(), Component.literal("Room ID set to " + roomId + ". It will take effect after you run /danmaku stop and /danmaku start."));
        } else {
            sendFeedback(context.getSource(), Component.literal("Room ID set to " + roomId + "."));
        }
        return 1;
    }

    private int executeStart(CommandContext<FabricClientCommandSource> context) {
        if (client == null) {
            sendError(context.getSource(), Component.literal("Danmaku client not initialized."));
            return 0;
        }
        if (client.isRunning()) {
            sendError(context.getSource(), Component.literal("Danmaku client is already running."));
            return 0;
        }
        if (client.getRoomId() <= 0) {
            sendError(context.getSource(), Component.literal("No room ID set. Use /danmaku set <roomId> first."));
            return 0;
        }
        client.start();
        sendFeedback(context.getSource(), Component.literal("Danmaku client started for room " + client.getRoomId() + "."));
        return 1;
    }

    private int executeStop(CommandContext<FabricClientCommandSource> context) {
        if (client == null) {
            sendError(context.getSource(), Component.literal("Danmaku client not initialized."));
            return 0;
        }
        if (!client.isRunning()) {
            sendError(context.getSource(), Component.literal("Danmaku client is not running."));
            return 0;
        }
        client.stop();
        sendFeedback(context.getSource(), Component.literal("Danmaku client stopped."));
        return 1;
    }

    private int executeStatus(CommandContext<FabricClientCommandSource> context) {
        if (client == null) {
            sendError(context.getSource(), Component.literal("Danmaku client not initialized."));
            return 0;
        }
        long roomId = client.getRoomId();
        boolean running = client.isRunning();
        String status = running ? "Running" : "Stopped";
        String roomInfo = roomId > 0 ? String.valueOf(roomId) : "Not set";
        sendFeedback(context.getSource(), Component.literal("Status: " + status + " | Room: " + roomInfo));
        return 1;
    }

    private int executeLogin(CommandContext<FabricClientCommandSource> context) {
        if (authManager == null) {
            sendError(context.getSource(), Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        sendFeedback(context.getSource(), Component.literal("Starting Bilibili QR login..."));
        authManager.login(message -> sendFeedback(context.getSource(), message));
        return 1;
    }

    private int executeLogout(CommandContext<FabricClientCommandSource> context) {
        if (authManager == null) {
            sendError(context.getSource(), Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        authManager.logout();
        sendFeedback(context.getSource(), Component.literal("Bilibili logged out."));
        return 1;
    }

    private int executeLoginStatus(CommandContext<FabricClientCommandSource> context) {
        if (authManager == null) {
            sendError(context.getSource(), Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        String status = authManager.isLoggedIn() ? "Logged in" : "Not logged in";
        sendFeedback(context.getSource(), Component.literal("Bilibili login status: " + status));
        return 1;
    }

    private void sendFeedback(FabricClientCommandSource source, Component message) {
        source.getClient().execute(() -> source.sendFeedback(message));
    }

    private void sendError(FabricClientCommandSource source, Component message) {
        source.getClient().execute(() -> source.sendError(message));
    }
}

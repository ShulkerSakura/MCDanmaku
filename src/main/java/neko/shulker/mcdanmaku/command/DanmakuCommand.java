package neko.shulker.mcdanmaku.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.context.CommandContext;
import neko.shulker.mcdanmaku.Mcdanmaku;
import neko.shulker.mcdanmaku.bilibili.BiliAuthManager;
import neko.shulker.mcdanmaku.bilibili.BiliDanmakuClient;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

public class DanmakuCommand {

    private static BiliDanmakuClient client;
    private static BiliAuthManager authManager;

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal("danmaku")
                        .then(Commands.literal("set")
                                .then(Commands.argument("roomId", LongArgumentType.longArg(1))
                                        .executes(DanmakuCommand::executeSet)))
                        .then(Commands.literal("start")
                                .executes(DanmakuCommand::executeStart))
                        .then(Commands.literal("stop")
                                .executes(DanmakuCommand::executeStop))
                        .then(Commands.literal("status")
                                .executes(DanmakuCommand::executeStatus))
                        .then(Commands.literal("login")
                                .executes(DanmakuCommand::executeLogin))
                        .then(Commands.literal("logout")
                                .executes(DanmakuCommand::executeLogout))
                        .then(Commands.literal("loginstatus")
                                .executes(DanmakuCommand::executeLoginStatus))
        );
    }

    public static void initClient(BiliDanmakuClient danmakuClient, BiliAuthManager biliAuthManager) {
        client = danmakuClient;
        authManager = biliAuthManager;
    }

    private static int executeSet(CommandContext<CommandSourceStack> context) {
        long roomId = LongArgumentType.getLong(context, "roomId");
        if (client == null) {
            context.getSource().sendFailure(Component.literal("Danmaku client not initialized."));
            return 0;
        }
        client.setRoomId(roomId);
        if (client.isRunning()) {
            context.getSource().sendSuccess(() -> Component.literal("Room ID set to " + roomId + ". It will take effect after you run /danmaku stop and /danmaku start."), false);
        } else {
            context.getSource().sendSuccess(() -> Component.literal("Room ID set to " + roomId + "."), false);
        }
        return 1;
    }

    private static int executeStart(CommandContext<CommandSourceStack> context) {
        if (client == null) {
            context.getSource().sendFailure(Component.literal("Danmaku client not initialized."));
            return 0;
        }
        if (client.isRunning()) {
            context.getSource().sendFailure(Component.literal("Danmaku client is already running."));
            return 0;
        }
        if (client.getRoomId() <= 0) {
            context.getSource().sendFailure(Component.literal("No room ID set. Use /danmaku set <roomId> first."));
            return 0;
        }
        client.start();
        context.getSource().sendSuccess(() -> Component.literal("Danmaku client started for room " + client.getRoomId() + "."), false);
        return 1;
    }

    private static int executeStop(CommandContext<CommandSourceStack> context) {
        if (client == null) {
            context.getSource().sendFailure(Component.literal("Danmaku client not initialized."));
            return 0;
        }
        if (!client.isRunning()) {
            context.getSource().sendFailure(Component.literal("Danmaku client is not running."));
            return 0;
        }
        client.stop();
        context.getSource().sendSuccess(() -> Component.literal("Danmaku client stopped."), false);
        return 1;
    }

    private static int executeStatus(CommandContext<CommandSourceStack> context) {
        if (client == null) {
            context.getSource().sendFailure(Component.literal("Danmaku client not initialized."));
            return 0;
        }
        long roomId = client.getRoomId();
        boolean running = client.isRunning();
        String status = running ? "Running" : "Stopped";
        String roomInfo = roomId > 0 ? String.valueOf(roomId) : "Not set";
        context.getSource().sendSuccess(() -> Component.literal("Status: " + status + " | Room: " + roomInfo), false);
        return 1;
    }

    private static int executeLogin(CommandContext<CommandSourceStack> context) {
        if (authManager == null) {
            context.getSource().sendFailure(Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal("Starting Bilibili QR login..."), false);
        authManager.login(message -> context.getSource().sendSuccess(() -> message, false));
        return 1;
    }

    private static int executeLogout(CommandContext<CommandSourceStack> context) {
        if (authManager == null) {
            context.getSource().sendFailure(Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        authManager.logout();
        context.getSource().sendSuccess(() -> Component.literal("Bilibili logged out."), false);
        return 1;
    }

    private static int executeLoginStatus(CommandContext<CommandSourceStack> context) {
        if (authManager == null) {
            context.getSource().sendFailure(Component.literal("Bilibili auth manager not initialized."));
            return 0;
        }
        String status = authManager.isLoggedIn() ? "Logged in" : "Not logged in";
        context.getSource().sendSuccess(() -> Component.literal("Bilibili login status: " + status), false);
        return 1;
    }
}

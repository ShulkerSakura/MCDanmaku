package neko.shulker.mcdanmaku.client;

import neko.shulker.mcdanmaku.Mcdanmaku;
import neko.shulker.mcdanmaku.bilibili.BiliAuthManager;
import neko.shulker.mcdanmaku.bilibili.BiliDanmakuClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

public class McdanmakuClient implements ClientModInitializer {

    private static final int UID_COLOR = 0x00AAFF;

    @Override
    public void onInitializeClient() {
        BiliDanmakuClient client = Mcdanmaku.getDanmakuClient();
        BiliAuthManager authManager = Mcdanmaku.getAuthManager();
        DanmakuClientCommand command = new DanmakuClientCommand(client, authManager);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> command.register(dispatcher));
        if (client != null) {
            client.setOnDanmakuCallback(msg -> {
                Minecraft minecraft = Minecraft.getInstance();
                minecraft.execute(() -> {
                    if (minecraft.gui != null && minecraft.gui.hud != null) {
                        MutableComponent message = Component.literal("[");
                        message.append(Component.literal(msg.username()).setStyle(Style.EMPTY.withColor(UID_COLOR)));
                        message.append(Component.literal("]: "));
                        message.append(Component.literal(msg.text()));
                        minecraft.gui.hud.getChat().addClientSystemMessage(message);
                    }
                });
            });
        }
    }
}

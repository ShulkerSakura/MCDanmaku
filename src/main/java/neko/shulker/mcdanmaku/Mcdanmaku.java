package neko.shulker.mcdanmaku;

import neko.shulker.mcdanmaku.bilibili.BiliAuthManager;
import neko.shulker.mcdanmaku.bilibili.BiliDanmakuClient;
import neko.shulker.mcdanmaku.command.DanmakuCommand;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Mcdanmaku implements ModInitializer {
	public static final String MOD_ID = "mcdanmaku";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static BiliDanmakuClient danmakuClient;
	private static BiliAuthManager authManager;

	@Override
	public void onInitialize() {
		authManager = new BiliAuthManager();
		danmakuClient = new BiliDanmakuClient(authManager);
		DanmakuCommand.initClient(danmakuClient, authManager);
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			DanmakuCommand.register(dispatcher);
		});
		LOGGER.info("MCDanmaku initialized.");
	}

	public static BiliDanmakuClient getDanmakuClient() {
		return danmakuClient;
	}

	public static BiliAuthManager getAuthManager() {
		return authManager;
	}
}

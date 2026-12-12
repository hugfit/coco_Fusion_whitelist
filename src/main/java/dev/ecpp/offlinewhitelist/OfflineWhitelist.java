package dev.ecpp.offlinewhitelist;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.dedicated.DedicatedServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Offline Whitelist
 *
 * <p>服务器保持 online-mode=true（正版验证照常工作）。本 mod 单独维护一份白名单，
 * 在登录握手阶段（handleHello）检查玩家名：若在本 mod 白名单中，则让该连接走
 * 原版的"离线验证"分支（等同于 online-mode=false 时的握手），从而跳过 Mojang
 * 会话验证，使用离线 UUID 进服；其余玩家不受影响，仍走完整的在线验证。</p>
 *
 * <p>防范冒用：白名单条目默认启用密码保护（PBKDF2 存储）。受保护玩家进服后处于
 * 未验证状态（无法移动/聊天/交互），必须 /login &lt;密码&gt;，超时或多次失败会被踢出；
 * 验证成功后同 IP 短时会话免重复验证。</p>
 */
public class OfflineWhitelist implements ModInitializer {
	public static final String MOD_ID = "offlinewhitelist";
	public static final Logger LOGGER = LoggerFactory.getLogger("OfflineWhitelist");

	private static volatile WhitelistStore store;
	private static final AuthManager AUTH = new AuthManager();
	private static final SkinService SKINS = new SkinService();

	@Override
	public void onInitialize() {
		store = new WhitelistStore(FabricLoader.getInstance().getConfigDir().resolve("offlinewhitelist.json"));
		store.load();

		CommandRegistrationCallback.EVENT.register(OfflineWhitelistCommand::register);
		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			store.load();
			// 26.4 起 white-list 默认为 true：不在原版 whitelist.json 里的玩家（含正版）会被
			// 原版以 not_whitelisted 拒绝。本 mod 白名单玩家已绕过该检查，这里提醒管理员其余玩家。
			if (server instanceof DedicatedServer dedicated && dedicated.getProperties().whiteList.get()) {
				LOGGER.warn("Vanilla white-list=true (26.4 defaults it to true): players missing from vanilla");
				LOGGER.warn("whitelist.json are rejected with 'not_whitelisted' - add premium players via /whitelist");
				LOGGER.warn("add or set white-list=false. Players in THIS mod's whitelist bypass the vanilla check.");
			}
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> AUTH.onJoin(handler));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> AUTH.onLeave(handler.player));
		ServerTickEvents.END_SERVER_TICK.register(AUTH::tick);

		LOGGER.info("Offline Whitelist initialized, {} offline player(s) whitelisted", store.size());
	}

	public static WhitelistStore store() {
		WhitelistStore s = store;
		if (s == null) {
			synchronized (OfflineWhitelist.class) {
				s = store;
				if (s == null) {
					s = new WhitelistStore(FabricLoader.getInstance().getConfigDir().resolve("offlinewhitelist.json"));
					s.load();
					store = s;
				}
			}
		}
		return s;
	}

	public static AuthManager auth() {
		return AUTH;
	}

	/** 皮肤服务（按名字从 Mojang 拉取正版皮肤注入离线档案）。 */
	public static SkinService skins() {
		return SKINS;
	}
}

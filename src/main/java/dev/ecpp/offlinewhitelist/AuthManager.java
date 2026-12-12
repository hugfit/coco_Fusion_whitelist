package dev.ecpp.offlinewhitelist;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 离线白名单玩家的登录后密码验证管理：
 * <ul>
 *   <li>有密码保护的条目，玩家进服后进入"未验证"状态：禁止移动/聊天/命令/交互，
 *       必须执行 {@code /login <密码>}；超时或失败次数过多会被踢出。</li>
 *   <li>验证成功后记一条"同 IP 短时会话"，短时间内同 IP 重连免输密码。</li>
 * </ul>
 */
public final class AuthManager {
	/** 未验证状态最长停留时间（毫秒，60 秒）。 */
	private static final long TIMEOUT_MILLIS = 60_000;
	/** 连续失败多少次后踢出。 */
	private static final int MAX_FAILS = 5;
	/** 验证成功后的同 IP 会话时长（毫秒，10 分钟）。 */
	private static final long SESSION_MILLIS = 10 * 60 * 1000;

	/** 记录验证截止的绝对时间（毫秒时间戳），避免每 tick 改写条目。 */
	private record Pending(long deadline, int fails) {
	}

	private record Session(String ip, long expiresAt) {
	}

	private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
	private final Map<String, Session> sessions = new ConcurrentHashMap<>();

	/** 玩家进服（Play 阶段就绪）时调用：判断是否需要密码验证。 */
	public void onJoin(ServerGamePacketListenerImpl handler) {
		ServerPlayer player = handler.player;
		String name = player.getGameProfile().name();
		WhitelistStore.Entry entry = OfflineWhitelist.store().getEntry(name);
		if (entry == null || entry.passwordHash() == null) {
			return; // 不在白名单（原版流程照常）或未启用密码保护
		}
		String ip = ipOf(handler.getRemoteAddress());
		Session session = sessions.get(key(name));
		if (session != null && session.ip().equals(ip) && session.expiresAt() > System.currentTimeMillis()) {
			OfflineWhitelist.LOGGER.info("Offline player '{}' rejoined from same IP, session still valid, skipping password", name);
			return;
		}
		pending.put(player.getUUID(), new Pending(System.currentTimeMillis() + TIMEOUT_MILLIS, 0));
		player.sendSystemMessage(Component.literal(
			"此账号已开启离线白名单密码保护，请在 60 秒内执行 /login <密码> 完成验证，期间无法移动或聊天"));
		OfflineWhitelist.LOGGER.info("Offline player '{}' joined, waiting for password verification from {}", name, ip);
	}

	public void onLeave(ServerPlayer player) {
		pending.remove(player.getUUID());
	}

	/** 未验证状态？用于拦截各类数据包。 */
	public boolean isPending(ServerPlayer player) {
		return player != null && pending.containsKey(player.getUUID());
	}

	public void tick(MinecraftServer server) {
		if (pending.isEmpty()) {
			return;
		}
		// 只读迭代 + 按 key 移除：ConcurrentHashMap 的 entrySet 快照不支持 setValue
		long now = System.currentTimeMillis();
		for (Map.Entry<UUID, Pending> e : pending.entrySet()) {
			if (e.getValue().deadline() > now) {
				continue;
			}
			ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
			if (player != null) {
				player.connection.disconnect(Component.literal("离线登录验证超时，请重新连接并使用 /login <密码>"));
				OfflineWhitelist.LOGGER.info("Kicked pending offline player '{}' (verification timeout)", player.getGameProfile().name());
			}
			pending.remove(e.getKey());
		}
	}

	/** /login 命令入口。返回值作为命令结果。 */
	public int login(ServerPlayer player, String password) {
		String name = player.getGameProfile().name();
		if (!pending.containsKey(player.getUUID())) {
			player.sendSystemMessage(Component.literal("当前无需密码验证"));
			return 0;
		}
		Pending p = pending.get(player.getUUID());
		if (!OfflineWhitelist.store().verifyPassword(name, password)) {
			return failAttempt(player, name, p);
		}

		completeVerification(player, name);
		player.sendSystemMessage(Component.literal("验证成功，欢迎回来！"));
		OfflineWhitelist.LOGGER.info("Offline player '{}' verified successfully from {}", name, ipOf(player.connection.getRemoteAddress()));
		return 1;
	}

	/**
	 * /passwd 命令入口：玩家本人修改自己的密码。
	 * <ul>
	 *   <li>处于未验证状态时，旧密码验证通过即视为完成登录并改成新密码；</li>
	 *   <li>已验证状态下，凭旧密码改成新密码；</li>
	 *   <li>条目未启用密码保护时拒绝（防止攻击者抢先用改密锁死真玩家），需管理员处理。</li>
	 * </ul>
	 */
	public int changePassword(ServerPlayer player, String oldPassword, String newPassword) {
		String name = player.getGameProfile().name();
		WhitelistStore store = OfflineWhitelist.store();
		WhitelistStore.Entry entry = store.getEntry(name);
		if (entry == null) {
			player.sendSystemMessage(Component.literal("此账号不在离线白名单中"));
			return 0;
		}
		if (entry.passwordHash() == null) {
			player.sendSystemMessage(Component.literal("此账号未启用密码保护，请联系管理员设置密码"));
			return 0;
		}
		if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 32) {
			player.sendSystemMessage(Component.literal("新密码长度需为 6~32 个字符（不能包含空格）"));
			return 0;
		}
		if (newPassword.equals(oldPassword)) {
			player.sendSystemMessage(Component.literal("新密码不能与旧密码相同"));
			return 0;
		}
		if (!store.verifyPassword(name, oldPassword)) {
			Pending p = pending.get(player.getUUID());
			if (p != null) {
				// 未验证状态下旧密码错误按登录失败计数
				return failAttempt(player, name, p);
			}
			player.sendSystemMessage(Component.literal("旧密码错误"));
			return 0;
		}

		store.setPassword(name, newPassword);
		// 改密后吊销全部既有会话（包括自己刚获得的），下次连接需用新密码
		invalidateSessions(name);
		if (pending.remove(player.getUUID()) != null) {
			completeVerification(player, name);
		}
		player.sendSystemMessage(Component.literal("密码修改成功，下次连接请使用新密码 /login <新密码>"));
		OfflineWhitelist.LOGGER.info("Offline player '{}' changed their own password from {}", name, ipOf(player.connection.getRemoteAddress()));
		return 1;
	}

	/** 未验证状态下密码错误的统一处理：计数并在超过上限时踢出。 */
	private int failAttempt(ServerPlayer player, String name, Pending p) {
		int fails = p.fails() + 1;
		if (fails >= MAX_FAILS) {
			pending.remove(player.getUUID());
			player.connection.disconnect(Component.literal("密码错误次数过多，请稍后重新连接"));
			OfflineWhitelist.LOGGER.warn("Offline player '{}' failed password verification {} times, kicked", name, fails);
			return 0;
		}
		pending.put(player.getUUID(), new Pending(p.deadline(), fails));
		player.sendSystemMessage(Component.literal("密码错误，剩余尝试次数: " + (MAX_FAILS - fails)));
		OfflineWhitelist.LOGGER.warn("Offline player '{}' entered a wrong password ({}/{})", name, fails, MAX_FAILS);
		return 0;
	}

	/** 验证通过后的收尾：移出待验证集合、发放同 IP 会话、重新同步位置。 */
	private void completeVerification(ServerPlayer player, String name) {
		pending.remove(player.getUUID());
		String ip = ipOf(player.connection.getRemoteAddress());
		sessions.put(key(name), new Session(ip, System.currentTimeMillis() + SESSION_MILLIS));
		// 验证期间移动包被拦截，服务端位置仍在出生点，这里重新同步一次
		player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
	}

	/** 白名单密码被管理员重置时，应使其已发放的会话立即失效。 */
	public void invalidateSessions(String name) {
		sessions.remove(key(name));
	}

	private static String key(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	private static String ipOf(SocketAddress address) {
		if (address instanceof InetSocketAddress inet) {
			return inet.getAddress() != null ? inet.getAddress().getHostAddress() : inet.getHostString();
		}
		return address.toString();
	}
}

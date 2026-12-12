package dev.ecpp.offlinewhitelist.mixin;

import dev.ecpp.offlinewhitelist.OfflineWhitelist;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 两个职责：
 *
 * <ol>
 *   <li><b>vanilla 白名单绕过</b>：26.4 起 {@code white-list} 默认为 {@code true}，原版
 *       {@code canPlayerLogin} 的 {@code isWhiteListed} 检查会同时踢出本 mod 白名单的
 *       离线玩家和正版玩家。对存在本 mod 白名单条目的玩家放行（封禁/IP 封禁/满员
 *       检查不受影响），其余维持原版行为。</li>
 *
 *   <li><b>安全聊天标志修正</b>：登录包（ClientboundLoginPacket）里的
 *       enforceSecureProfile 标志决定客户端是否进入安全聊天模式：正版客户端在
 *       enforce=true 时会建立签名会话并对每条聊天附带消息链确认
 *       （LastSeenMessages.Update），而这些确认引用的是它看到的<b>正版签名链</b>——
 *       与本 mod 离线验证玩家的未签名广播不匹配，服务端 LastSeenMessagesValidator
 *       校验失败并以"聊天验证错误"踢人。对白名单玩家把该标志改为 false
 *       （等同原版离线服，客户端不建立会话、发送未签名聊天和平凡的消息链更新）。
 *       正版玩家不受影响。</li>
 * </ol>
 */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
	@Unique
	private static ServerPlayer offlinewhitelist$placingPlayer;

	/**
	 * 对本 mod 白名单玩家跳过原版白名单检查（{@code canPlayerLogin} 同时被
	 * 登录阶段与配置阶段调用，此处一并覆盖）。
	 */
	@Redirect(
		method = "canPlayerLogin",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/players/PlayerList;isWhiteListed(Lnet/minecraft/server/players/NameAndId;)Z"
		)
	)
	private boolean offlinewhitelist$bypassVanillaWhitelist(PlayerList self, net.minecraft.server.players.NameAndId nameAndId) {
		if (OfflineWhitelist.store().contains(nameAndId.name())) {
			return true;
		}
		return self.isWhiteListed(nameAndId);
	}

	@Inject(method = "placeNewPlayer", at = @At("HEAD"))
	private void offlinewhitelist$capturePlacingPlayer(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
		offlinewhitelist$placingPlayer = player;
	}

	@Inject(method = "placeNewPlayer", at = @At("TAIL"))
	private void offlinewhitelist$clearPlacingPlayer(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
		offlinewhitelist$placingPlayer = null;
	}

	@Redirect(
		method = "placeNewPlayer",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/MinecraftServer;enforceSecureProfile()Z"
		)
	)
	private boolean offlinewhitelist$noSecureChatForWhitelisted(MinecraftServer server) {
		ServerPlayer placing = offlinewhitelist$placingPlayer;
		if (placing != null && OfflineWhitelist.store().contains(placing.getGameProfile().name())) {
			return false;
		}
		return server.enforceSecureProfile();
	}
}

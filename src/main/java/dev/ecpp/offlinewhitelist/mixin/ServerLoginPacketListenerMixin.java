package dev.ecpp.offlinewhitelist.mixin;

import com.mojang.authlib.GameProfile;
import dev.ecpp.offlinewhitelist.OfflineWhitelist;
import dev.ecpp.offlinewhitelist.WhitelistStore;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.util.StringUtil;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 登录握手挂钩：服务器为在线模式时，若玩家名在 mod 白名单中，
 * 直接走原版的离线验证分支（startOfflineClientVerification），跳过密钥交换与
 * Mojang 会话验证；其余玩家完全不受影响。
 *
 * <p>注意必须挂在 handleHello 而不是 handleKey：26.x 中客户端收到
 * ClientboundKeyPacket(shouldAuthenticate=true) 后会在客户端本地向 Mojang
 * 会话服务器验证，离线客户端验证失败会自行断开，根本走不到服务端的
 * hasJoinedServer 回调。</p>
 */
@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerMixin {
	@Shadow
	@Final
	private MinecraftServer server;
	@Shadow
	@Nullable
	private String requestedUsername;
	@Shadow
	protected abstract void startOfflineClientVerification(GameProfile profile);

	@Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$allowWhitelistedOfflinePlayer(ServerboundHelloPacket packet, CallbackInfo ci) {
		// 离线模式下原版本就放行所有人，无需介入
		if (!this.server.usesAuthentication()) {
			return;
		}
		// requestedUsername 仅在首个 Hello 包前为 null，用它替代对私有 State 枚举的引用，
		// 过滤重复的 Hello 包，其余情况交给原版的状态校验逻辑处理
		if (this.requestedUsername != null) {
			return;
		}
		String name = packet.name();
		// 非法名字交给原版校验逻辑报错
		if (!StringUtil.isValidPlayerName(name)) {
			return;
		}
		WhitelistStore store = OfflineWhitelist.store();
		if (!store.contains(name)) {
			return; // 未加白：正常走在线验证流程
		}

		OfflineWhitelist.LOGGER.info("Player '{}' is whitelisted for offline login (offline UUID: {}), skipping Mojang authentication",
			name, WhitelistStore.offlineUuid(name));
		this.requestedUsername = name;
		// 皮肤还原：按名字取该玩家的正版签名皮肤注入离线档案（UUID 不变）。
		// 查询同步进行且自带缓存，与原版在线验证的阻塞行为一致；失败时原样返回。
		this.startOfflineClientVerification(OfflineWhitelist.skins().enrich(UUIDUtil.createOfflineProfile(name)));
		ci.cancel();
	}
}

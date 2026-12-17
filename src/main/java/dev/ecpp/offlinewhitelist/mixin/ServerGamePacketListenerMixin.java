package dev.ecpp.offlinewhitelist.mixin;

import dev.ecpp.offlinewhitelist.AuthManager;
import dev.ecpp.offlinewhitelist.OfflineWhitelist;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.chat.SignedMessageBody;
import net.minecraft.network.chat.SignedMessageChain;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 密码验证期间的限制：处于未验证状态的白名单离线玩家，
 * 不能移动、聊天、执行命令（/login 除外）、与实体/方块交互或操作物品栏。
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerMixin {
	@Shadow
	@Final
	public ServerPlayer player;

	@Shadow
	private SignedMessageChain.Decoder signedMessageDecoder;

	/**
	 * enforce-secure-profile 在 online-mode=true 的服务器上恒为 true（26.4 默认开启）。
	 * 经本 mod 离线验证进服的玩家没有 Mojang 签名会话，原版默认的
	 * {@code Decoder.unsigned} 会在他们第一次聊天/签名命令时直接踢下线
	 * （MISSING_PROFILE_KEY）。这里在构造器尾部为白名单玩家替换为接受未签名消息的
	 * 解码器；正版玩家不受影响（他们有真实签名会话，后续会覆盖回会话解码器）。
	 */
	@Inject(method = "<init>", at = @At("TAIL"))
	private void offlinewhitelist$allowUnsignedChat(CallbackInfo ci) {
		if (OfflineWhitelist.store().contains(this.player.getGameProfile().name())) {
			UUID uuid = this.player.getUUID();
			this.signedMessageDecoder = (signature, body) -> PlayerChatMessage.unsigned(uuid, body.content());
		}
	}

	@Unique
	private boolean offlinewhitelist$isPending() {
		return OfflineWhitelist.auth().isPending(this.player);
	}

	/**
	 * {@link #offlinewhitelist$noSecureChatForWhitelisted} 已让白名单玩家的客户端
	 * 不再签名命令，这里同步放开服务端对"需要签名的命令"的强制检查，
	 * 使其行为与原版离线服一致。
	 */
	@Redirect(
		method = "performUnsignedChatCommand",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/MinecraftServer;enforceSecureProfile()Z"
		)
	)
	private boolean offlinewhitelist$allowUnsignedCommands(MinecraftServer server) {
		return !OfflineWhitelist.store().contains(this.player.getGameProfile().name()) && server.enforceSecureProfile();
	}

	@Unique
	private static boolean offlinewhitelist$isAllowedWhilePending(String command) {
		// 未验证状态仅放行 /login（验证）与 /passwd（验证 + 改密）
		return command.equals("login") || command.startsWith("login ")
			|| command.equals("passwd") || command.startsWith("passwd ");
	}

	/**
	 * 正版客户端会发送聊天会话更新（携带 Mojang 签名的档案公钥）。该签名覆盖玩家的
	 * <b>正版 UUID</b>，而经本 mod 离线验证进服的玩家在服务端持有<b>离线 UUID</b>，
	 * 校验必然失败并导致服务器踢出"档案公钥签名无效"。对本 mod 白名单玩家直接跳过
	 * 会话建立：聊天随后走未签名通道（构造器注入的解码器已接受未签名消息）。
	 */
	@Inject(method = "handleChatSessionUpdate", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$skipChatSessionUpdate(ServerboundChatSessionUpdatePacket packet, CallbackInfo ci) {
		if (OfflineWhitelist.store().contains(this.player.getGameProfile().name())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleChat", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockChat(ServerboundChatPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	@Inject(method = "handleChatCommand", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockChatCommand(ServerboundChatCommandPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending() && !offlinewhitelist$isAllowedWhilePending(packet.command())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleSignedChatCommand", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockSignedChatCommand(ServerboundChatCommandSignedPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending() && !offlinewhitelist$isAllowedWhilePending(packet.command())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleCustomCommandSuggestions", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockCommandSuggestions(ServerboundCommandSuggestionPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	/**
	 * 登录前<b>允许移动</b>：26.4 服务端每 tick 会把玩家吸附到
	 * {@code firstGoodX/Y/Z} 锚点（反作弊回滚锚点，由 handleMovePlayer 持续刷新）。
	 * 若拦截移动包，锚点冻结在重连时的位置——空中下线的玩家会被钉死在半空，
	 * 客户端本地却在正常下落（视觉下坠），最终还被滞空检查踢出。
	 * 放行移动后锚点跟随玩家，重力/落地与正常客户端完全一致
	 * （下落时 {@code yDist < -0.03125}，滞空检查不会误触发）。
	 * 移动本身不产生任何游戏进展，未验证玩家仍无法与世界交互（下方各注入点），
	 * 也可被其他玩家正常交互（攻击等）。
	 */

	@Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockInteract(ServerboundInteractPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	@Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockPlayerAction(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	@Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockContainerClick(ServerboundContainerClickPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	@Inject(method = "handleUseItemOn", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockUseItemOn(ServerboundUseItemOnPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

	@Inject(method = "handleUseItem", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockUseItem(ServerboundUseItemPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}
}

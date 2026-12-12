package dev.ecpp.offlinewhitelist.mixin;

import dev.ecpp.offlinewhitelist.AuthManager;
import dev.ecpp.offlinewhitelist.OfflineWhitelist;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 密码验证期间的限制：处于未验证状态的白名单离线玩家，
 * 不能移动、聊天、执行命令（/login 除外）、与实体/方块交互或操作物品栏。
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerMixin {
	@Shadow
	@Final
	public ServerPlayer player;

	@Unique
	private boolean offlinewhitelist$isPending() {
		return OfflineWhitelist.auth().isPending(this.player);
	}

	@Unique
	private static boolean offlinewhitelist$isAllowedWhilePending(String command) {
		// 未验证状态仅放行 /login（验证）与 /passwd（验证 + 改密）
		return command.equals("login") || command.startsWith("login ")
			|| command.equals("passwd") || command.startsWith("passwd ");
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

	@Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
	private void offlinewhitelist$blockMovement(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
		if (this.offlinewhitelist$isPending()) {
			ci.cancel();
		}
	}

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

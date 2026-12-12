package dev.ecpp.offlinewhitelist;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionLevel;

/**
 * /offlinewhitelist add|remove|list|reload|password|clearpass —— 管理 mod 自己的白名单，
 * 与原版 /whitelist 及 whitelist.json 完全独立。
 * /login —— 白名单离线玩家进服后的密码验证（对所有玩家开放）。
 */
public final class OfflineWhitelistCommand {
	private OfflineWhitelistCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext registryAccess, Commands.CommandSelection environment) {
		dispatcher.register(Commands.literal("offlinewhitelist")
			.requires(Commands.hasPermission(new PermissionCheck.Require(new Permission.HasCommandLevel(PermissionLevel.ADMINS))))
			.then(Commands.literal("add")
				.then(Commands.argument("player", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> add(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player"), null))
					.then(Commands.argument("password", net.minecraft.commands.arguments.StringArgument.word())
						.executes(ctx -> add(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player"),
							net.minecraft.commands.arguments.StringArgument.getString(ctx, "password"))))))
			.then(Commands.literal("remove")
				.then(Commands.argument("player", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> remove(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player")))))
			.then(Commands.literal("password")
				.then(Commands.argument("player", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> setPassword(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player"), null))
					.then(Commands.argument("password", net.minecraft.commands.arguments.StringArgument.word())
						.executes(ctx -> setPassword(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player"),
							net.minecraft.commands.arguments.StringArgument.getString(ctx, "password"))))))
			.then(Commands.literal("clearpass")
				.then(Commands.argument("player", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> clearPassword(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player")))))
			.then(Commands.literal("list")
				.executes(OfflineWhitelistCommand::list))
			.then(Commands.literal("reload")
				.executes(OfflineWhitelistCommand::reload))
			.then(Commands.literal("check")
				.then(Commands.argument("player", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> check(ctx, net.minecraft.commands.arguments.StringArgument.getString(ctx, "player")))))
		);

		// 所有玩家可用：白名单离线玩家进服后的密码验证入口
		dispatcher.register(Commands.literal("login")
			.executes(ctx -> {
				ctx.getSource().sendFailure(Component.literal("用法: /login <密码>"));
				return 0;
			})
			.then(Commands.argument("password", net.minecraft.commands.arguments.StringArgument.word())
				.executes(ctx -> {
					ServerPlayer player = ctx.getSource().getPlayerOrException();
					return OfflineWhitelist.auth().login(player,
						net.minecraft.commands.arguments.StringArgument.getString(ctx, "password"));
				}))
		);

		// 所有玩家可用：白名单离线玩家本人修改密码
		dispatcher.register(Commands.literal("passwd")
			.executes(ctx -> {
				ctx.getSource().sendFailure(Component.literal("用法: /passwd <旧密码> <新密码>"));
				return 0;
			})
			.then(Commands.argument("oldPassword", net.minecraft.commands.arguments.StringArgument.word())
				.then(Commands.argument("newPassword", net.minecraft.commands.arguments.StringArgument.word())
					.executes(ctx -> {
						ServerPlayer player = ctx.getSource().getPlayerOrException();
						return OfflineWhitelist.auth().changePassword(player,
							net.minecraft.commands.arguments.StringArgument.getString(ctx, "oldPassword"),
							net.minecraft.commands.arguments.StringArgument.getString(ctx, "newPassword"));
					}))
			)
		);
	}

	private static int add(CommandContext<CommandSourceStack> ctx, String name, String password) {
		WhitelistStore store = OfflineWhitelist.store();
		if (!net.minecraft.util.StringUtil.isValidPlayerName(name)) {
			ctx.getSource().sendFailure(Component.literal("Invalid player name: " + name));
			return 0;
		}
		if (!store.add(name)) {
			ctx.getSource().sendFailure(Component.literal("'" + name + "' is already in the offline whitelist"));
			return 0;
		}
		String effective = password != null ? password : WhitelistStore.randomPassword();
		if (!store.setPassword(name, effective)) {
			ctx.getSource().sendFailure(Component.literal("Failed to set password for '" + name + "'"));
			return 0;
		}
		String shown = password != null
			? "set to your provided value"
			: "GENERATED (shown only once): " + effective;
		ctx.getSource().sendSuccess(() -> Component.literal("Added '" + name + "' to offline whitelist (offline UUID: "
			+ WhitelistStore.offlineUuid(name) + "). Password " + shown), false);
		if (password != null) {
			ctx.getSource().sendSuccess(() -> Component.literal("警告: 密码以明文形式出现在命令历史中，建议改用不带密码参数的 add 让系统随机生成"), false);
		}
		ctx.getSource().sendSuccess(() -> Component.literal("玩家进服后需执行 /login <密码> 完成验证（60 秒内，最多 5 次尝试），可用 /passwd <旧密码> <新密码> 自行改密"), false);
		return 1;
	}

	private static int remove(CommandContext<CommandSourceStack> ctx, String name) {
		if (OfflineWhitelist.store().remove(name)) {
			OfflineWhitelist.auth().invalidateSessions(name);
			ctx.getSource().sendSuccess(() -> Component.literal("Removed '" + name + "' from offline whitelist"), true);
			return 1;
		}
		ctx.getSource().sendFailure(Component.literal("'" + name + "' is not in the offline whitelist"));
		return 0;
	}

	private static int setPassword(CommandContext<CommandSourceStack> ctx, String name, String password) {
		WhitelistStore store = OfflineWhitelist.store();
		if (!store.contains(name)) {
			ctx.getSource().sendFailure(Component.literal("'" + name + "' is not in the offline whitelist"));
			return 0;
		}
		String effective = password != null ? password : WhitelistStore.randomPassword();
		if (!store.setPassword(name, effective)) {
			ctx.getSource().sendFailure(Component.literal("Failed to set password for '" + name + "'"));
			return 0;
		}
		OfflineWhitelist.auth().invalidateSessions(name);
		String shown = password != null ? "set" : "GENERATED (shown only once): " + effective;
		ctx.getSource().sendSuccess(() -> Component.literal("Password for '" + name + "' " + shown), false);
		return 1;
	}

	private static int clearPassword(CommandContext<CommandSourceStack> ctx, String name) {
		WhitelistStore store = OfflineWhitelist.store();
		if (!store.contains(name)) {
			ctx.getSource().sendFailure(Component.literal("'" + name + "' is not in the offline whitelist"));
			return 0;
		}
		if (store.clearPassword(name)) {
			OfflineWhitelist.auth().invalidateSessions(name);
			ctx.getSource().sendSuccess(() -> Component.literal(
				"Password protection removed for '" + name + "'. WARNING: anyone using this name can now join offline!"), true);
			return 1;
		}
		ctx.getSource().sendFailure(Component.literal("'" + name + "' has no password protection"));
		return 0;
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		var entries = OfflineWhitelist.store().list();
		if (entries.isEmpty()) {
			ctx.getSource().sendSuccess(() -> Component.literal("Offline whitelist is empty"), false);
			return 0;
		}
		ctx.getSource().sendSuccess(() -> Component.literal("Offline whitelist (" + entries.size() + "):"), false);
		for (WhitelistStore.Entry e : entries) {
			String protection = e.passwordHash() != null ? "password-protected" : "NO PASSWORD (name only, impersonation possible)";
			ctx.getSource().sendSuccess(() -> Component.literal("- " + e.name() + " (" + e.uuid() + ") [" + protection + "]"), false);
		}
		return entries.size();
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		OfflineWhitelist.store().load();
		ctx.getSource().sendSuccess(() -> Component.literal("Offline whitelist reloaded, "
			+ OfflineWhitelist.store().size() + " entr(ies)"), true);
		return 1;
	}

	private static int check(CommandContext<CommandSourceStack> ctx, String name) {
		WhitelistStore.Entry e = OfflineWhitelist.store().getEntry(name);
		if (e == null) {
			ctx.getSource().sendSuccess(() -> Component.literal("'" + name + "' is NOT whitelisted"), false);
			return 0;
		}
		String protection = e.passwordHash() != null ? "password-protected" : "no password";
		ctx.getSource().sendSuccess(() -> Component.literal("'" + name + "' is whitelisted for offline login (" + protection + ")"), false);
		return 1;
	}
}

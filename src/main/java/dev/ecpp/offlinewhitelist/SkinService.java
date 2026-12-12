package dev.ecpp.offlinewhitelist;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * 离线玩家的皮肤还原：白名单玩家经离线验证进服后，服务端持有的档案不带
 * textures 属性，其他客户端只能看到默认皮肤（玩家本人不受影响——正版客户端
 * 使用本地会话缓存的皮肤渲染自己）。
 *
 * <p>本类按玩家名向 Mojang 官方服务查询正版签名皮肤数据，注入到
 * <b>离线 UUID 档案</b>上：离线 UUID 保持不变（世界数据、白名单条目、密码归属
 * 都不受影响），仅补充皮肤属性；该档案随后流入 login_finished 包、配置 cookie
 * 与 ServerPlayer，原版会把它随玩家信息包广播给所有客户端。</p>
 *
 * <p>为什么不走原版 {@code ProfileResolver#fetchByName}：26.4 的 authlib 13 通过
 * discovery 服务动态发现 API 端点，在部分网络环境（无法访问发现端点）下静默失败。
 * 这里直连官方固定端点（api.mojang.com 名字→UUID、sessionserver.mojang.com
 * UUID→签名档案），行为与原版在线验证依赖的服务一致。</p>
 *
 * <p>查询在登录网络线程上同步进行（与原版在线验证 hasJoinedServer 的阻塞行为
 * 一致），带内存缓存（成功 1 小时 / 失败 10 分钟）与全程超时兜底；任何失败都
 * 保持原档案（默认皮肤），绝不阻断登录。</p>
 */
public final class SkinService {
	private static final long POSITIVE_TTL_MS = Duration.ofHours(1).toMillis();
	private static final long NEGATIVE_TTL_MS = Duration.ofMinutes(10).toMillis();

	private final HttpClient http = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(3))
		.build();
	private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

	public GameProfile enrich(GameProfile offlineProfile) {
		String name = offlineProfile.name();
		Property textures = this.texturesFor(name);
		if (textures == null) {
			return offlineProfile;
		}
		// PropertyMap 构造器会把传入 Multimap 复制为不可变 ImmutableMultimap，
		// 因此先用 builder 组装内容再包装
		com.google.common.collect.ImmutableMultimap.Builder<String, Property> propsBuilder = com.google.common.collect.ImmutableMultimap.builder();
		propsBuilder.put("textures", textures);
		PropertyMap props = new PropertyMap(propsBuilder.build());
		OfflineWhitelist.LOGGER.info("Applied premium skin fetched from Mojang to offline player '{}'", name);
		return new GameProfile(offlineProfile.id(), name, props);
	}

	/** 返回该名字正版账号的签名 textures 属性；无对应账号或查询失败时为 null。 */
	private @Nullable Property texturesFor(String name) {
		long now = System.currentTimeMillis();
		CacheEntry cached = this.cache.get(name);
		if (cached != null && (cached.textures != null ? now < cached.fetchedAt + POSITIVE_TTL_MS : now < cached.fetchedAt + NEGATIVE_TTL_MS)) {
			return cached.textures;
		}
		Property textures = this.fetch(name);
		this.cache.put(name, new CacheEntry(now, textures));
		if (textures == null) {
			OfflineWhitelist.LOGGER.info("No premium skin found on Mojang services for offline player '{}' (default skin will be used)", name);
		}
		return textures;
	}

	private @Nullable Property fetch(String name) {
		try {
			String id = this.requestJson("https://api.mojang.com/users/profiles/minecraft/"
				+ URLEncoder.encode(name, StandardCharsets.UTF_8));
			if (id == null) {
				return null; // 404/204：名字无对应正版账号
			}
			JsonObject idObj = JsonParser.parseString(id).getAsJsonObject();
			if (!idObj.has("id")) {
				return null;
			}
			String uuid = withDashes(idObj.get("id").getAsString());
			String profile = this.requestJson("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false");
			if (profile == null) {
				return null;
			}
			JsonObject profileObj = JsonParser.parseString(profile).getAsJsonObject();
			if (!profileObj.has("properties")) {
				return null;
			}
			for (var prop : profileObj.getAsJsonArray("properties")) {
				JsonObject p = prop.getAsJsonObject();
				if ("textures".equals(p.get("name").getAsString())) {
					String value = p.get("value").getAsString();
					String signature = p.has("signature") ? p.get("signature").getAsString() : null;
					return signature != null ? new Property("textures", value, signature) : new Property("textures", value);
				}
			}
			return null;
		} catch (Exception e) {
			OfflineWhitelist.LOGGER.warn("Failed to fetch premium skin for offline player '{}' (default skin will be used)", name, e);
			return null;
		}
	}

	/** GET 并返回响应体；404/204 视为"不存在"返回 null，其他非 2xx 抛异常。 */
	private @Nullable String requestJson(String url) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
			.timeout(Duration.ofSeconds(5))
			.header("Accept", "application/json")
			.GET()
			.build();
		HttpResponse<String> response = this.http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		return switch (response.statusCode()) {
			case 200 -> response.body();
			case 204, 404 -> null;
			default -> throw new IllegalStateException("Mojang API " + url + " returned HTTP " + response.statusCode());
		};
	}

	private static String withDashes(String undashed) {
		if (undashed.length() != 32) {
			throw new IllegalArgumentException("Unexpected UUID length: " + undashed);
		}
		return undashed.substring(0, 8) + "-" + undashed.substring(8, 12) + "-" + undashed.substring(12, 16)
			+ "-" + undashed.substring(16, 20) + "-" + undashed.substring(20);
	}

	private record CacheEntry(long fetchedAt, @Nullable Property textures) {
	}
}

package dev.ecpp.offlinewhitelist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本 mod 自己维护的白名单，独立于原版 whitelist.json，格式为：
 * <pre>
 * {
 *   "entries": [
 *     { "name": "Steve", "uuid": "xxx", "passwordHash": "base64(salt+pbkdf2)", "addedAt": "..." }
 *   ]
 * }
 * </pre>
 * 匹配按玩家名大小写不敏感进行；uuid 字段记录该玩家名对应的离线 UUID。
 *
 * <p>密码采用 PBKDF2WithHmacSHA256（120000 次迭代、16 字节随机盐）加密存储，
 * 文件中不含明文密码；passwordHash 为 null 表示该条目未启用密码保护（仅信任玩家名，有冒用风险）。</p>
 */
public final class WhitelistStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Type FILE_TYPE = TypeToken.getParameterized(Map.class, String.class, Object.class).getType();
	private static final int PBKDF2_ITERATIONS = 120_000;
	private static final int PASSWORD_LENGTH = 12;
	// 去掉易混淆字符（0/O/o、1/l/I 等）的密码字符集
	private static final String PASSWORD_ALPHABET = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
	private static final SecureRandom RANDOM = new SecureRandom();

	private final Path file;
	private final Map<String, Entry> entries = new ConcurrentHashMap<>();

	public WhitelistStore(Path file) {
		this.file = file;
	}

	public synchronized void load() {
		entries.clear();
		if (!Files.exists(file)) {
			OfflineWhitelist.LOGGER.info("No whitelist file found at {}, starting empty (use /offlinewhitelist add <player>)", file);
			return;
		}
		try {
			String json = Files.readString(file, StandardCharsets.UTF_8);
			Map<?, ?> root = GSON.fromJson(json, FILE_TYPE);
			if (root != null && root.get("entries") instanceof List<?> list) {
				for (Object o : list) {
					Entry e = GSON.fromJson(GSON.toJsonTree(o), Entry.class);
					if (e != null && e.name() != null && !e.name().isBlank()) {
						entries.put(key(e.name()), e);
					}
				}
			}
			OfflineWhitelist.LOGGER.info("Loaded {} offline whitelist entr(ies) from {}", entries.size(), file);
		} catch (IOException | JsonParseException e) {
			OfflineWhitelist.LOGGER.error("Failed to read offline whitelist file {}, keeping empty list", file, e);
		}
	}

	public synchronized void save() {
		try {
			if (file.getParent() != null) {
				Files.createDirectories(file.getParent());
			}
			List<Entry> sorted = new ArrayList<>(entries.values());
			sorted.sort(Comparator.comparing(e -> e.name().toLowerCase(Locale.ROOT)));
			Map<String, Object> root = new LinkedHashMap<>();
			root.put("entries", sorted);
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			OfflineWhitelist.LOGGER.error("Failed to save offline whitelist file {}", file, e);
		}
	}

	public boolean contains(String name) {
		return entries.containsKey(key(name));
	}

	public Entry getEntry(String name) {
		return entries.get(key(name));
	}

	/** 添加玩家名（初始不带密码），返回是否为新添加（已存在则返回 false）。 */
	public synchronized boolean add(String name) {
		String k = key(name);
		if (entries.containsKey(k)) {
			return false;
		}
		entries.put(k, new Entry(name, offlineUuid(name).toString(), null, Instant.now().toString()));
		save();
		return true;
	}

	/** 按玩家名移除（大小写不敏感），返回是否移除了条目。 */
	public synchronized boolean remove(String name) {
		Entry removed = entries.remove(key(name));
		if (removed != null) {
			save();
			return true;
		}
		return false;
	}

	/** 设置/重置玩家密码（明文不落盘）。 */
	public synchronized boolean setPassword(String name, String plaintext) {
		Entry old = entries.get(key(name));
		if (old == null) {
			return false;
		}
		entries.put(key(name), new Entry(old.name(), old.uuid(), hashPassword(plaintext), old.addedAt()));
		save();
		return true;
	}

	/** 移除密码保护（该条目退化为仅按玩家名信任，存在冒用风险）。 */
	public synchronized boolean clearPassword(String name) {
		Entry old = entries.get(key(name));
		if (old == null || old.passwordHash() == null) {
			return false;
		}
		entries.put(key(name), new Entry(old.name(), old.uuid(), null, old.addedAt()));
		save();
		return true;
	}

	public boolean hasPassword(String name) {
		Entry e = entries.get(key(name));
		return e != null && e.passwordHash() != null;
	}

	/** 校验密码，任何输入错误都返回 false；验证耗时恒定。 */
	public boolean verifyPassword(String name, String plaintext) {
		Entry e = entries.get(key(name));
		if (e == null || e.passwordHash() == null || plaintext == null || plaintext.isEmpty()) {
			return false;
		}
		return checkPassword(plaintext, e.passwordHash());
	}

	public List<Entry> list() {
		return List.copyOf(entries.values());
	}

	public int size() {
		return entries.size();
	}

	private static String key(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** 生成人类友好、不易混淆的随机密码。 */
	public static String randomPassword() {
		StringBuilder sb = new StringBuilder(PASSWORD_LENGTH);
		for (int i = 0; i < PASSWORD_LENGTH; i++) {
			sb.append(PASSWORD_ALPHABET.charAt(RANDOM.nextInt(PASSWORD_ALPHABET.length())));
		}
		return sb.toString();
	}

	/** 与原版 UUIDUtil#createOfflinePlayerUUID 一致。 */
	public static UUID offlineUuid(String name) {
		return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
	}

	static String hashPassword(String plaintext) {
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		byte[] hash = pbkdf2(plaintext, salt);
		byte[] out = new byte[salt.length + hash.length];
		System.arraycopy(salt, 0, out, 0, salt.length);
		System.arraycopy(hash, 0, out, salt.length, hash.length);
		return Base64.getEncoder().encodeToString(out);
	}

	static boolean checkPassword(String plaintext, String stored) {
		try {
			byte[] all = Base64.getDecoder().decode(stored);
			if (all.length != 16 + 32) {
				return false;
			}
			byte[] salt = new byte[16];
			System.arraycopy(all, 0, salt, 0, 16);
			byte[] expected = new byte[32];
			System.arraycopy(all, 16, expected, 0, 32);
			byte[] actual = pbkdf2(plaintext, salt);
			return MessageDigest.isEqual(expected, actual);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static byte[] pbkdf2(String plaintext, byte[] salt) {
		try {
			KeySpec spec = new PBEKeySpec(plaintext.toCharArray(), salt, PBKDF2_ITERATIONS, 256);
			return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
		} catch (Exception e) {
			throw new IllegalStateException("PBKDF2 unavailable", e);
		}
	}

	/** passwordHash 为 null 表示未启用密码保护。 */
	public record Entry(String name, String uuid, String passwordHash, String addedAt) {
	}
}

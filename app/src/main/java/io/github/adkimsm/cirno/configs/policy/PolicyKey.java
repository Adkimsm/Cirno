package io.github.adkimsm.cirno.configs.policy;

import java.util.concurrent.ConcurrentHashMap;

public class PolicyKey {
    private static final int MAX_CACHED_KEYS_PER_USER = 2048;
    private static final ConcurrentHashMap<String, String> USER0_KEYS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ConcurrentHashMap<String, String>> MULTI_USER_KEYS = new ConcurrentHashMap<>();

    public static String of(String packageName, int userId) {
        if (packageName == null) {
            return "null#" + userId;
        }
        ConcurrentHashMap<String, String> cache = userId == 0
                ? USER0_KEYS
                : MULTI_USER_KEYS.computeIfAbsent(userId, ignored -> new ConcurrentHashMap<>());
        String cached = cache.get(packageName);
        if (cached != null) {
            return cached;
        }
        String key = packageName + "#" + userId;
        if (cache.size() < MAX_CACHED_KEYS_PER_USER) {
            String existing = cache.putIfAbsent(packageName, key);
            if (existing != null) {
                return existing;
            }
        }
        return key;
    }

    public static void clearForHotReload() {
        USER0_KEYS.clear();
        MULTI_USER_KEYS.clear();
    }
}

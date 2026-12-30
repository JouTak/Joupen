package org.joupen.service;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;

import static org.joupen.enums.UUIDTypes.INITIAL_UUID;

@FunctionalInterface
public interface PlayerPlayedLookup {
    boolean hasPlayedBefore(String name, UUID uuid);

    static PlayerPlayedLookup never() {
        return (name, uuid) -> false;
    }

    static PlayerPlayedLookup bukkit() {
        return (name, uuid) -> {
            if (Bukkit.getServer() == null) return false;
            try {
                if (uuid != null && !INITIAL_UUID.getUuid().equals(uuid)) {
                    return Bukkit.getOfflinePlayer(uuid).hasPlayedBefore();
                }
                if (name == null || name.isBlank()) return false;
                OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
                return cached != null && cached.hasPlayedBefore();
            } catch (RuntimeException | LinkageError ignored) {
                return false;
            }
        };
    }
}

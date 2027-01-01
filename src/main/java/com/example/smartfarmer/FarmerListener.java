package com.example.smartfarmer;

import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;

/** Installs the custom goal on new villagers and on villagers who become farmers later. */
final class FarmerListener implements Listener {
    private final SmartFarmerPlugin plugin;
    FarmerListener(SmartFarmerPlugin plugin) { this.plugin = plugin; }

    @EventHandler
    public void onSpawn(EntitySpawnEvent event) {
        if (event.getEntity() instanceof Villager villager) {
            // Delay one tick so profession and POI memories can finish initializing.
            plugin.getServer().getScheduler().runTask(plugin, () -> plugin.register(villager));
        }
    }

    @EventHandler
    public void onCareerChange(VillagerCareerChangeEvent event) {
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.register(event.getEntity()));
    }
}

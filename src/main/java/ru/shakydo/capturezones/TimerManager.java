package ru.shakydo.capturezones;

import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;
import java.util.HashMap;
import java.util.Map;

public class TimerManager {
    private final CaptureZones plugin;
    private final Map<String, BukkitTask> zoneTimers = new HashMap<>();

    public TimerManager(CaptureZones plugin) {
        this.plugin = plugin;
    }

    public void startZoneTimer(Zone zone) {
        if (zone.getDespawnDelay() <= 0) {
            return;
        }
        stopZoneTimer(zone);
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!zone.isActive()) return;
            long remaining = zone.getStartTime() + zone.getDespawnDelay() * 50L - System.currentTimeMillis();
            if (remaining <= 0) {
                zone.despawnAndScheduleRespawn();
            }
        }, 0, 20);
        zoneTimers.put(zone.getId(), task);
    }

    public void stopZoneTimer(Zone zone) {
        BukkitTask task = zoneTimers.remove(zone.getId());
        if (task != null) {
            task.cancel();
        }
    }

    public void stopAllTimers() {
        for (BukkitTask task : zoneTimers.values()) {
            if (task != null) task.cancel();
        }
        zoneTimers.clear();
    }
}
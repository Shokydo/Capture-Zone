package ru.shakydo.capturezones;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

public class ZoneManager implements Listener {
    private final Map<Player, Map<Zone, BukkitTask>> playerCaptureTasks = new HashMap<>();

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        handlePlayerMovement(event.getPlayer(), event.getFrom(), event.getTo());
    }

    @EventHandler
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        handlePlayerMovement(event.getPlayer(), event.getFrom(), event.getTo());
    }

    private void handlePlayerMovement(Player player, Location from, Location to) {
        for (Zone zone : CaptureZones.getInstance().getZones().values()) {
            if (!zone.isActive()) continue;
            boolean wasInZone = zone.isLocationInZone(from);
            boolean nowInZone = zone.isLocationInZone(to);
            if (nowInZone && !wasInZone) {
                TeamManager.getInstance().clearPlayerCache(player);
                if (CaptureZones.getInstance().getConfig().getBoolean("messages.enter-zone", true)) {
                    String msg = CaptureZones.getInstance().getMessage("enter-zone", "%zone_name%", zone.getName());
                    player.sendMessage(ChatColor.translateAlternateColorCodes('&', msg)); // ✅ ФИКС
                }
                startCaptureTask(zone, player);
                CaptureZones.getInstance().getPlaceholderManager().startPlaceholdersForPlayer(zone, player);
                if (zone.useTeams()) {
                    zone.recalculateCaptureTeam();
                }
            } else if (!nowInZone && wasInZone) {
                if (CaptureZones.getInstance().getConfig().getBoolean("messages.exit-zone", true)) {
                    String msg = CaptureZones.getInstance().getMessage("exit-zone", "%zone_name%", zone.getName());
                    player.sendMessage(ChatColor.translateAlternateColorCodes('&', msg)); // ✅ ФИКС
                }
                stopCaptureTask(zone, player);
                CaptureZones.getInstance().getPlaceholderManager().removePlayerFromBossBars(player, zone);
                if (zone.useTeams()) {
                    zone.recalculateCaptureTeam();
                }
            }
        }
    }

    private void startCaptureTask(Zone zone, Player player) {
        int interval = Math.max(5, zone.getCaptureAddInterval());
        Map<Zone, BukkitTask> tasks = playerCaptureTasks.computeIfAbsent(player, k -> new HashMap<>());
        if (tasks.containsKey(zone)) return;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(CaptureZones.getInstance(), () -> {
            if (!zone.isActive() || !zone.isPlayerInZone(player)) {
                stopCaptureTask(zone, player);
                return;
            }
            zone.addPlayerCapture(player, 1);
        }, 0, interval);
        tasks.put(zone, task);
    }

    private void stopCaptureTask(Zone zone, Player player) {
        Map<Zone, BukkitTask> tasks = playerCaptureTasks.get(player);
        if (tasks != null) {
            BukkitTask task = tasks.remove(zone);
            if (task != null) task.cancel();
            if (tasks.isEmpty()) {
                playerCaptureTasks.remove(player);
            }
        }
    }

    public void stopCaptureTaskForZone(Zone zone) {
        List<Player> toRemove = new ArrayList<>();
        for (Map.Entry<Player, Map<Zone, BukkitTask>> entry : playerCaptureTasks.entrySet()) {
            Player player = entry.getKey();
            Map<Zone, BukkitTask> tasks = entry.getValue();
            if (tasks.containsKey(zone)) {
                BukkitTask task = tasks.remove(zone);
                if (task != null) task.cancel();
                if (tasks.isEmpty()) {
                    toRemove.add(player);
                }
            }
        }
        for (Player p : toRemove) {
            playerCaptureTasks.remove(p);
        }
    }

    public void stopAllCaptureTasks() {
        for (Map<Zone, BukkitTask> tasks : playerCaptureTasks.values()) {
            for (BukkitTask task : tasks.values()) {
                task.cancel();
            }
        }
        playerCaptureTasks.clear();
    }
}
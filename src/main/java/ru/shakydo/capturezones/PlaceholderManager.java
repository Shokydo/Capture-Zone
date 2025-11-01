package ru.shakydo.capturezones;

import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;

public class PlaceholderManager {
    private final CaptureZones plugin;
    private final Map<String, BukkitTask> chatTasks = new HashMap<>();
    private final Map<String, Map<Player, BossBar>> bossBars = new HashMap<>();

    public PlaceholderManager(CaptureZones plugin) {
        this.plugin = plugin;
    }

    private String formatTime(long millis) {
        if (millis <= 0) return "00:00:00";
        long seconds = millis / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;
        seconds %= 60;
        minutes %= 60;
        hours %= 24;
        return String.format("%02d:%02d:%02d", hours, minutes, seconds);
    }

    public void startPlaceholdersForPlayer(Zone zone, Player player) {
        for (Map.Entry<Integer, PlaceholderData> entry : zone.getPlaceholders().entrySet()) {
            PlaceholderData data = entry.getValue();
            if ("bossbar".equals(data.type)) {
                startBossBarForPlayer(zone, data, entry.getKey(), player);
            } else if ("chat".equals(data.type)) {
                startChatForPlayer(zone, data, entry.getKey(), player);
            }
        }
    }

    private void startBossBarForPlayer(Zone zone, PlaceholderData data, int keyId, Player player) {
        String key = zone.getId() + "_" + keyId + "_bossbar";
        Map<Player, BossBar> playerBars = bossBars.computeIfAbsent(key, k -> new HashMap<>());

        if (playerBars.containsKey(player)) {
            updateBossBarTitle(zone, data, playerBars.get(player));
            return;
        }

        BossBar bar = Bukkit.createBossBar("", BarColor.BLUE, BarStyle.SOLID);
        playerBars.put(player, bar);
        bar.addPlayer(player);

        if (!chatTasks.containsKey(key)) {
            BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                if (!zone.isActive()) return;
                for (Player p : playerBars.keySet()) {
                    if (zone.isPlayerInZone(p)) {
                        updateBossBarTitle(zone, data, playerBars.get(p));
                    }
                }
                playerBars.entrySet().removeIf(entry -> !zone.isPlayerInZone(entry.getKey()));
            }, 0, data.delay);
            chatTasks.put(key, task);
        } else {
            updateBossBarTitle(zone, data, bar);
        }
    }

    private void startChatForPlayer(Zone zone, PlaceholderData data, int keyId, Player player) {
        String key = zone.getId() + "_" + keyId + "_chat";
        if (!chatTasks.containsKey(key)) {
            BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                if (!zone.isActive()) return;
                for (Player p : zone.getPlayersInZone()) {
                    sendChatMessage(zone, data, p);
                }
            }, 0, data.delay);
            chatTasks.put(key, task);
        } else {
            sendChatMessage(zone, data, player);
        }
    }

    private void updateBossBarTitle(Zone zone, PlaceholderData data, BossBar bar) {
        long endTime = zone.getStartTime() + zone.getDespawnDelay() * 50L;
        String timer = formatTime(endTime - System.currentTimeMillis());
        String title = data.timer
                .replace("%zone_id%", zone.getId())
                .replace("%zone_name%", zone.getName())
                .replace("%zonecapture_progress%", String.valueOf(zone.getCurrentCapture()))
                .replace("%zonecapture_max%", String.valueOf(zone.getMaxCapture()))
                .replace("%zonecapture_percent%", String.format("%.1f",
                        (double) zone.getCurrentCapture() / zone.getMaxCapture() * 100))
                .replace("%zonecapture_" + zone.getId() + "_despawn_days_hours_minutes_seconds%", timer)
                .replace("%zonecapture_despawn_timer%", timer);

        // Добавляем поддержку цветов
        title = org.bukkit.ChatColor.translateAlternateColorCodes('&', title);
        bar.setTitle(title);
    }

    private void sendChatMessage(Zone zone, PlaceholderData data, Player player) {
        long endTime = zone.getStartTime() + zone.getDespawnDelay() * 50L;
        String timer = formatTime(endTime - System.currentTimeMillis());
        String msg = data.message
                .replace("%zone_id%", zone.getId())
                .replace("%zone_name%", zone.getName())
                .replace("%zonecapture_progress%", String.valueOf(zone.getCurrentCapture()))
                .replace("%zonecapture_max%", String.valueOf(zone.getMaxCapture()))
                .replace("%zonecapture_percent%", String.format("%.1f",
                        (double) zone.getCurrentCapture() / zone.getMaxCapture() * 100))
                .replace("%zonecapture_" + zone.getId() + "_despawn_days_hours_minutes_seconds%", timer)
                .replace("%zonecapture_despawn_timer%", timer);

        // Добавляем поддержку цветов
        msg = org.bukkit.ChatColor.translateAlternateColorCodes('&', msg);
        player.sendMessage(msg);
    }

    public void stopPlaceholders(Zone zone) {
        for (int keyId : zone.getPlaceholders().keySet()) {
            String bossKey = zone.getId() + "_" + keyId + "_bossbar";
            String chatKey = zone.getId() + "_" + keyId + "_chat";

            BukkitTask chatTask = chatTasks.remove(chatKey);
            if (chatTask != null) chatTask.cancel();

            BukkitTask bossTask = chatTasks.remove(bossKey);
            if (bossTask != null) bossTask.cancel();

            Map<Player, BossBar> bars = bossBars.remove(bossKey);
            if (bars != null) {
                for (BossBar bar : bars.values()) {
                    bar.removeAll();
                }
            }
        }
    }

    public void removePlayerFromBossBars(Player player, Zone zone) {
        for (int keyId : zone.getPlaceholders().keySet()) {
            String key = zone.getId() + "_" + keyId + "_bossbar";
            Map<Player, BossBar> bars = bossBars.get(key);
            if (bars != null) {
                BossBar bar = bars.remove(player);
                if (bar != null) {
                    bar.removePlayer(player);
                }
            }
        }
    }

    public void stopAllPlaceholders() {
        // Отмена всех чат-задач
        for (BukkitTask task : chatTasks.values()) {
            if (task != null && !task.isCancelled()) {
                task.cancel();
            }
        }
        chatTasks.clear();

        // Удаление всех боссбаров у игроков и очистка
        for (Map<Player, BossBar> bars : bossBars.values()) {
            for (BossBar bar : bars.values()) {
                bar.removeAll();
            }
        }
        bossBars.clear();
    }

    public void restorePlaceholdersForOnlinePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (Zone zone : CaptureZones.getInstance().getZones().values()) {
                if (zone.isActive() && zone.isPlayerInZone(player)) {
                    startPlaceholdersForPlayer(zone, player);
                }
            }
        }
    }

    public static class PlaceholderData {
        public String type;
        public int delay;
        public String timer;
        public String message;
        public String sendType;

        public PlaceholderData(ConfigurationSection config) {
            this.type = config.getString("type", "chat");
            this.delay = config.getInt("delay", 20);
            this.timer = config.getString("timer", "");
            this.message = config.getString("message", "");
            this.sendType = config.getString("send-type", "server");
        }
    }
}
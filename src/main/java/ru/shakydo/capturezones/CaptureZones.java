package ru.shakydo.capturezones;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

public class CaptureZones extends JavaPlugin {
    private static CaptureZones instance;
    private Map<String, Zone> zones = new HashMap<>();
    private PlaceholderManager placeholderManager;
    private EffectManager effectManager;
    private TimerManager timerManager;
    private ZoneManager zoneManager;
    private YamlConfiguration messagesConfig;

    public static CaptureZones getInstance() {
        return instance;
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        File teamsFile = new File(getDataFolder(), "teams.yml");
        if (!teamsFile.exists()) {
            saveResource("teams.yml", false);
        }

        File messagesFile = new File(getDataFolder(), "messages.yml");
        if (!messagesFile.exists()) {
            saveResource("messages.yml", false);
        }
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);

        TeamManager.initialize(this);

        getConfig().addDefault("messages.enter-zone", true);
        getConfig().addDefault("messages.exit-zone", true);
        saveConfig();

        placeholderManager = new PlaceholderManager(this);
        effectManager = new EffectManager(this);
        timerManager = new TimerManager(this);
        zoneManager = new ZoneManager();
        getServer().getPluginManager().registerEvents(zoneManager, this);
        loadZones();
    }

    public void reloadMessages() {
        File messagesFile = new File(getDataFolder(), "messages.yml");
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
    }

    public String getMessage(String path, String... replacements) {
        String msg = messagesConfig.getString(path, "");
        if (msg.isEmpty()) return "";
        msg = ChatColor.translateAlternateColorCodes('&', msg);
        for (int i = 0; i < replacements.length; i += 2) {
            if (i + 1 < replacements.length) {
                msg = msg.replace(replacements[i], replacements[i + 1]);
            }
        }
        return msg;
    }

    private void loadZones() {
        for (Zone zone : zones.values()) {
            zone.stopCapture();
        }
        zones.clear();
        placeholderManager.stopAllPlaceholders();
        effectManager.stopAllEffects();
        timerManager.stopAllTimers();
        ConfigurationSection zonesSection = getConfig().getConfigurationSection("zones");
        if (zonesSection == null) {
            getLogger().warning("No zones section found in config");
            return;
        }
        for (String zoneId : zonesSection.getKeys(false)) {
            if ("default".equals(zoneId)) continue;
            ConfigurationSection zoneConfig = zonesSection.getConfigurationSection(zoneId);
            if (zoneConfig == null) {
                getLogger().warning("Invalid zone config for: " + zoneId);
                continue;
            }
            try {
                Zone zone = new Zone(zoneId, zoneConfig);
                zones.put(zoneId, zone);
                zone.initialize();
                getLogger().info("Loaded zone: " + zoneId);
            } catch (Exception e) {
                getLogger().severe("Failed to load zone " + zoneId + ": " + e.getMessage());
                e.printStackTrace();
            }
        }
        placeholderManager.restorePlaceholdersForOnlinePlayers();
    }

    @Override
    public void onDisable() {
        for (Zone zone : zones.values()) {
            zone.stopCapture();
        }
        zones.clear();
        if (zoneManager != null) zoneManager.stopAllCaptureTasks();
        if (effectManager != null) effectManager.stopAllEffects();
        if (placeholderManager != null) placeholderManager.stopAllPlaceholders();
        if (timerManager != null) timerManager.stopAllTimers();
    }

    // === Команды ===
    private boolean requiresPlayer(String[] args) {
        if (args.length == 0) return true;
        String cmd = args[0].toLowerCase();
        return "spawn".equals(cmd);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("cz")) return false;
        if (!(sender instanceof Player) && requiresPlayer(args)) {
            sender.sendMessage(getMessage("command-player-only"));
            return true;
        }
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }
        String subcommand = args[0].toLowerCase();
        switch (subcommand) {
            case "reload":
                if (!sender.hasPermission("capturezones.reload")) {
                    sender.sendMessage(getMessage("command-no-permission"));
                    return true;
                }
                reloadConfig();
                reloadMessages();
                loadZones();
                sender.sendMessage(getMessage("command-reload-success"));
                break;
            case "respawn":
                handleRespawn(sender, args);
                break;
            case "spawn":
                handleSpawn(sender, args);
                break;
            case "remove":
                handleRemove(sender, args);
                break;
            case "off":
                handleOff(sender, args);
                break;
            case "on":
                handleOn(sender, args);
                break;
            default:
                sendHelp(sender);
                break;
        }
        return true;
    }

    private void sendHelp(CommandSender sender) {
        for (String line : messagesConfig.getStringList("help")) {
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&', line));
        }
    }

    // === Обработчики подкоманд ===
    private void handleRespawn(CommandSender sender, String[] args) {
        if (!sender.hasPermission("capturezones.respawn")) {
            sender.sendMessage(getMessage("command-no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(getMessage("command-respawn-usage"));
            return;
        }
        String target = args[1];
        if ("all".equalsIgnoreCase(target)) {
            int count = 0;
            for (Zone zone : zones.values()) {
                if (zone.isEnabled()) {
                    zone.respawn();
                    count++;
                }
            }
            sender.sendMessage(getMessage("command-respawn-success-all", "%count%", String.valueOf(count)));
        } else {
            Zone zone = zones.get(target);
            if (zone == null) {
                sender.sendMessage(getMessage("command-respawn-zone-not-found", "%id%", target));
                return;
            }
            if (!zone.isEnabled()) {
                sender.sendMessage(getMessage("command-respawn-zone-disabled", "%id%", target));
                return;
            }
            zone.respawn();
            sender.sendMessage(getMessage("command-respawn-success-one", "%id%", target));
        }
    }

    private void handleSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(getMessage("command-player-only"));
            return;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("capturezones.spawn")) {
            player.sendMessage(getMessage("command-no-permission"));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(getMessage("command-spawn-usage"));
            return;
        }
        String id = args[1];
        Zone zoneTemplate = zones.get(id);
        if (zoneTemplate == null) {
            player.sendMessage(getMessage("command-spawn-zone-not-found", "%id%", id));
            return;
        }
        if (!zoneTemplate.isEnabled()) {
            player.sendMessage(getMessage("command-spawn-zone-disabled", "%id%", id));
            return;
        }
        Zone newZone = zoneTemplate.copy();
        newZone.setCenter(player.getLocation());
        newZone.startCapture();
        player.sendMessage(getMessage("command-spawn-success", "%id%", id));
    }

    private void handleRemove(CommandSender sender, String[] args) {
        if (!sender.hasPermission("capturezones.remove")) {
            sender.sendMessage(getMessage("command-no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(getMessage("command-remove-usage"));
            return;
        }
        String target = args[1];
        if ("all".equalsIgnoreCase(target)) {
            int count = 0;
            for (Zone zone : zones.values()) {
                if (zone.isActive() && zone.isEnabled()) {
                    removeWithRespawnTimer(zone);
                    count++;
                }
            }
            sender.sendMessage(getMessage("command-remove-success-all", "%count%", String.valueOf(count)));
        } else {
            Zone zone = zones.get(target);
            if (zone == null) {
                sender.sendMessage(getMessage("command-remove-zone-not-found", "%id%", target));
                return;
            }
            if (!zone.isActive()) {
                sender.sendMessage(getMessage("command-remove-already-removed"));
                return;
            }
            if (!zone.isEnabled()) {
                sender.sendMessage(getMessage("command-remove-disabled"));
                return;
            }
            removeWithRespawnTimer(zone);
            sender.sendMessage(getMessage("command-remove-success-one", "%id%", target));
        }
    }

    private void handleOff(CommandSender sender, String[] args) {
        if (!sender.hasPermission("capturezones.off")) {
            sender.sendMessage(getMessage("command-no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(getMessage("command-off-usage"));
            return;
        }
        String target = args[1];
        if ("all".equalsIgnoreCase(target)) {
            int count = 0;
            for (Zone zone : zones.values()) {
                if (zone.isEnabled()) {
                    zone.despawn();
                    zone.setEnabled(false);
                    count++;
                }
            }
            sender.sendMessage(getMessage("command-off-success-all", "%count%", String.valueOf(count)));
        } else {
            Zone zone = zones.get(target);
            if (zone == null) {
                sender.sendMessage(getMessage("command-off-zone-not-found", "%id%", target));
                return;
            }
            if (!zone.isEnabled()) {
                sender.sendMessage(getMessage("command-off-already-disabled"));
                return;
            }
            zone.despawn();
            zone.setEnabled(false);
            sender.sendMessage(getMessage("command-off-success-one", "%id%", target));
        }
    }

    private void handleOn(CommandSender sender, String[] args) {
        if (!sender.hasPermission("capturezones.on")) {
            sender.sendMessage(getMessage("command-no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(getMessage("command-on-usage"));
            return;
        }
        String target = args[1];
        if ("all".equalsIgnoreCase(target)) {
            int count = 0;
            for (Zone zone : zones.values()) {
                if (!zone.isEnabled()) {
                    zone.setEnabled(true);
                    zone.respawn();
                    count++;
                }
            }
            sender.sendMessage(getMessage("command-on-success-all", "%count%", String.valueOf(count)));
        } else {
            Zone zone = zones.get(target);
            if (zone == null) {
                sender.sendMessage(getMessage("command-on-zone-not-found", "%id%", target));
                return;
            }
            if (zone.isEnabled()) {
                sender.sendMessage(getMessage("command-on-already-enabled"));
                return;
            }
            zone.setEnabled(true);
            zone.respawn();
            sender.sendMessage(getMessage("command-on-success-one", "%id%", target));
        }
    }

    private void removeWithRespawnTimer(Zone zone) {
        zone.despawn();
        int delay = zone.getRespawnDelay();
        if (delay > 0) {
            getServer().getScheduler().runTaskLater(this, () -> {
                if (zone.isEnabled()) {
                    zone.respawn();
                }
            }, delay);
        }
    }

    // Геттеры
    public Map<String, Zone> getZones() {
        return zones;
    }

    public static String color(String message) {
        return ChatColor.translateAlternateColorCodes('&', message);
    }

    public EffectManager getEffectManager() {
        return effectManager;
    }

    public TimerManager getTimerManager() {
        return timerManager;
    }

    public ZoneManager getZoneManager() {
        return zoneManager;
    }

    public PlaceholderManager getPlaceholderManager() {
        return placeholderManager;
    }
}
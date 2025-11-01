package ru.shakydo.capturezones;

import net.md_5.bungee.api.ChatColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.*;

public class Zone {

    // --- Основные параметры зоны ---
    private String id;
    private String name;
    private String positionType;
    private Location center;
    private int verticalRadius;
    private int horizontalRadius;
    private boolean useTeams;
    private Set<String> allowedTeams = new HashSet<>();
    private int despawnDelay; // в тиках
    private int respawnDelay; // в тиках
    private List<String> despawnCommands;
    private List<String> spawnCommands;
    private List<String> respawnCommands;
    private List<EffectManager.EffectData> effectDataList = new ArrayList<>();
    private String captureMode;
    private double captureMultiplier;
    private int maxCapture;
    private String messageOnCatch;
    private Map<Integer, PlaceholderManager.PlaceholderData> placeholders;
    private List<String> rewards;
    private int captureAddInterval;
    private int currentCapture = 0;
    private Map<UUID, Integer> playerCaptureProgress = new HashMap<>();
    private String currentCapturingTeam = null;
    private boolean isActive = false;
    private long startTime;
    private boolean isRespawning = false;
    private List<String> chunkList;
    private boolean rewardChancesEnabled = false;
    private String rewardType = "all";
    private int initialSpawnDelay;
    private int perimeterMinY = 0;
    private int perimeterMaxY = 256;

    // --- Состояние ---
    private boolean enabled = true; // для /cz off/on

    // --- Внутренние классы ---
    private static class RewardEntry {
        final String command;
        final double chance;
        RewardEntry(String command, double chance) {
            this.command = command;
            this.chance = chance;
        }
    }

    // --- Конструктор ---
    public Zone(String id, ConfigurationSection config) {
        this.id = id;
        this.name = config.getString("name", "Unnamed Zone");
        this.positionType = config.getString("position-type", "circle");
        this.verticalRadius = config.getInt("vertical-radius", 10);
        this.horizontalRadius = config.getInt("horizontal-radius", 20);
        this.useTeams = config.getBoolean("use-teams", false);

        if (useTeams) {
            List<String> teamsList = config.getStringList("teams");
            if (!teamsList.isEmpty()) {
                this.allowedTeams.addAll(teamsList);
            } else {
                this.allowedTeams.addAll(TeamManager.getInstance().getAllTeamIds());
            }
        }

        this.chunkList = config.getStringList("chunk-list");

        String[] pos = config.getString("position", "0,64,0").split(",");
        World world = Bukkit.getWorlds().get(0);
        this.center = new Location(world,
                Double.parseDouble(pos[0]),
                Double.parseDouble(pos[1]),
                Double.parseDouble(pos[2]));

        ConfigurationSection despawn = config.getConfigurationSection("despawn");
        this.despawnDelay = despawn != null ? despawn.getInt("delay", 600) : 600;
        this.despawnCommands = despawn != null ? despawn.getStringList("commands-on-despawn-zone") : new ArrayList<>();

        ConfigurationSection respawn = config.getConfigurationSection("respawn");
        this.respawnDelay = respawn != null ? respawn.getInt("delay", 200) : 200;
        if (this.respawnDelay <= 0 || this.respawnDelay > 630720000) {
            this.respawnDelay = 200;
            CaptureZones.getInstance().getLogger().warning("Respawn delay for zone " + id + " must be 1–630720000 (1year). Using default 200 ticks.");
        }
        this.spawnCommands = respawn != null ? respawn.getStringList("commands-on-spawn-zone") : new ArrayList<>();
        this.respawnCommands = respawn != null ? respawn.getStringList("commands-on-respawn-zone") : new ArrayList<>();

        this.effectDataList = new ArrayList<>();
        ConfigurationSection effectSection = config.getConfigurationSection("effect");
        if (effectSection != null) {
            for (String key : effectSection.getKeys(false)) {
                ConfigurationSection effectConfig = effectSection.getConfigurationSection(key);
                if (effectConfig != null) {
                    this.effectDataList.add(new EffectManager.EffectData(effectConfig, this.horizontalRadius));
                }
            }
        } else {
            ConfigurationSection singleEffect = config.getConfigurationSection("effect");
            if (singleEffect != null) {
                this.effectDataList.add(new EffectManager.EffectData(singleEffect, this.horizontalRadius));
            }
        }

        ConfigurationSection capture = config.getConfigurationSection("capture");
        this.captureMode = capture != null ? capture.getString("mode", "ADD") : "ADD";
        this.captureMultiplier = capture != null ? capture.getDouble("multiplier", 1.0) : 1.0;
        this.maxCapture = capture != null ? capture.getInt("max-capture", 100) : 100;
        this.messageOnCatch = capture != null ? capture.getString("message-on-catch", "Zone captured!") : "Zone captured!";
        this.captureAddInterval = capture != null ? capture.getInt("add-interval", 20) : 20;

        this.initialSpawnDelay = config.getInt("spawn-delay", 0);
        this.perimeterMinY = config.getInt("perimeter-min-y", 0);
        this.perimeterMaxY = config.getInt("perimeter-max-y", 256);

        this.placeholders = new HashMap<>();
        ConfigurationSection placeholdersSection = config.getConfigurationSection("placeholders");
        if (placeholdersSection != null) {
            for (String key : placeholdersSection.getKeys(false)) {
                try {
                    this.placeholders.put(Integer.parseInt(key),
                            new PlaceholderManager.PlaceholderData(placeholdersSection.getConfigurationSection(key)));
                } catch (NumberFormatException e) {
                    CaptureZones.getInstance().getLogger().warning("Invalid placeholder key in zone " + id + ": " + key);
                }
            }
        }

        this.rewards = config.getStringList("rewards");
        this.rewardChancesEnabled = config.getBoolean("reward-chances", false);
        this.rewardType = config.getString("reward-type", "all").toLowerCase();
    }

    // --- Инициализация (вызывается после загрузки) ---
    public void initialize() {
        if (initialSpawnDelay <= 0) {
            startCapture();
        } else {
            Bukkit.getScheduler().runTaskLater(CaptureZones.getInstance(), this::startCapture, initialSpawnDelay);
        }
    }

    // --- Управление жизненным циклом ---
    public void startCapture() {
        if (isRespawning || !enabled) return;
        this.isActive = true;
        this.startTime = System.currentTimeMillis();
        this.currentCapture = 0;
        this.playerCaptureProgress.clear();
        this.currentCapturingTeam = null;

        // Сброс анимаций
        for (EffectManager.EffectData data : effectDataList) {
            data.currentRotationAngle = 0.0;
            data.currentPulseRadius = 0.0;
            data.currentPulseOffset = 0.0;
            data.currentBreatheDensity = 1.0;
            data.currentBreatheState = 0.0;
            data.currentColorIndex = 0;
            data.currentLoopAngle = 0.0;
            data.currentCustomAngle = 0.0;
            data.currentCustomCycle = 0;
            data.customCompleted = false;
            if (data.useTeamColors) {
                data.colors = data.originalColors.clone();
            }
        }

        CaptureZones.getInstance().getEffectManager().updateEffectColorsForZone(this);
        CaptureZones.getInstance().getEffectManager().startEffect(this);
        CaptureZones.getInstance().getTimerManager().startZoneTimer(this);
        executeCommands(this.spawnCommands);
    }

    public void stopCapture() {
        if (!isActive) return;
        this.isActive = false;
        this.isRespawning = true;

        for (Player player : getPlayersInZone()) {
            CaptureZones.getInstance().getPlaceholderManager().removePlayerFromBossBars(player, this);
        }

        CaptureZones.getInstance().getEffectManager().stopEffect(this);
        CaptureZones.getInstance().getTimerManager().stopZoneTimer(this);
        CaptureZones.getInstance().getZoneManager().stopCaptureTaskForZone(this);
        executeCommands(this.despawnCommands);
    }

    public void despawnAndScheduleRespawn() {
        if (isRespawning || !isActive) return;
        stopCapture();
        Bukkit.getScheduler().runTaskLater(CaptureZones.getInstance(), () -> {
            isRespawning = false;
            startCapture();
        }, respawnDelay);
    }

    // --- Команды управления ---
    public void respawn() {
        if (!enabled) return;
        setActive(true);
        resetToConfig(); // восстанавливаем позицию из конфига
        startCapture();
    }

    public void despawn() {
        stopCapture();
    }

    public void setActive(boolean active) {
        this.isActive = active;
    }

    // --- Копирование зоны (для /cz spawn) ---
    public Zone copy() {
        // Создаём новый объект с теми же параметрами
        Zone copy = new Zone(this.id, Bukkit.getPluginManager().getPlugin("CaptureZones").getConfig()
                .getConfigurationSection("zones." + this.id));
        copy.center = this.center.clone();
        copy.enabled = this.enabled;
        return copy;
    }

    // --- Сброс к конфигурации (для respawn) ---
    public void resetToConfig() {
        ConfigurationSection config = CaptureZones.getInstance().getConfig().getConfigurationSection("zones." + id);
        if (config != null) {
            String[] pos = config.getString("position", "0,64,0").split(",");
            World world = Bukkit.getWorlds().get(0);
            this.center = new Location(world,
                    Double.parseDouble(pos[0]),
                    Double.parseDouble(pos[1]),
                    Double.parseDouble(pos[2]));
        }
    }

    // --- Логика захвата ---
    public void addPlayerCapture(Player player, int amount) {
        if (!isActive) return;
        String playerTeam = TeamManager.getInstance().getPlayerTeam(player);
        if (useTeams) {
            if (playerTeam == null || !allowedTeams.contains(playerTeam)) {
                return;
            }
        }
        UUID playerId = player.getUniqueId();
        int currentAmount = playerCaptureProgress.getOrDefault(playerId, 0);
        playerCaptureProgress.put(playerId, currentAmount + amount);
        updateCapture(playerTeam);
    }

    private void updateCapture(String playerTeam) {
        if (!useTeams) {
            int totalProgress = playerCaptureProgress.values().stream().mapToInt(Integer::intValue).sum();
            this.currentCapture = Math.min(totalProgress, maxCapture);
            if (currentCapture >= maxCapture) {
                onCaptureComplete(null);
            }
            return;
        }

        Set<String> teamsInZone = new HashSet<>();
        for (Player player : getPlayersInZone()) {
            String team = TeamManager.getInstance().getPlayerTeam(player);
            if (team != null && allowedTeams.contains(team)) {
                teamsInZone.add(team);
            }
        }

        if (teamsInZone.size() != 1) {
            this.currentCapturingTeam = null;
            this.currentCapture = 0;
            CaptureZones.getInstance().getEffectManager().updateEffectColorsForZone(this);
            return;
        }

        String capturingTeam = teamsInZone.iterator().next();
        this.currentCapturingTeam = capturingTeam;
        CaptureZones.getInstance().getEffectManager().updateEffectColorsForZone(this);

        int teamTotalProgress = 0;
        for (Map.Entry<UUID, Integer> entry : playerCaptureProgress.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p != null && capturingTeam.equals(TeamManager.getInstance().getPlayerTeam(p))) {
                teamTotalProgress += entry.getValue();
            }
        }

        if ("multiplier".equalsIgnoreCase(captureMode)) {
            long playerCount = getPlayersInZone().stream()
                    .map(p -> TeamManager.getInstance().getPlayerTeam(p))
                    .filter(capturingTeam::equals)
                    .count();
            teamTotalProgress = (int) (teamTotalProgress * Math.pow(captureMultiplier, playerCount - 1));
        }

        this.currentCapture = Math.min(teamTotalProgress, maxCapture);
        if (currentCapture >= maxCapture) {
            onCaptureComplete(capturingTeam);
        }
    }

    private void onCaptureComplete(String capturingTeam) {
        if (this.currentCapture < this.maxCapture) return;
        stopCapture();

        String teamName = capturingTeam != null ?
                (TeamManager.getInstance().getTeam(capturingTeam) != null ?
                        TeamManager.getInstance().getTeam(capturingTeam).name : capturingTeam)
                : "Игрок";

        String formattedMessage = messageOnCatch
                .replace("%zone_id%", this.id)
                .replace("%zone_name%", ChatColor.translateAlternateColorCodes('&', this.name))
                .replace("%capturezones_zone_name%", ChatColor.translateAlternateColorCodes('&', this.name))
                .replace("%capturezones_team_name%", teamName);
        formattedMessage = ChatColor.translateAlternateColorCodes('&', formattedMessage);

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("capturezones.notify")) {
                p.sendMessage(formattedMessage);
            }
        }

        List<Player> eligiblePlayers = getPlayersInZone().stream()
                .filter(p -> capturingTeam == null || capturingTeam.equals(TeamManager.getInstance().getPlayerTeam(p)))
                .toList();

        if (isRewardChancesEnabled()) {
            for (Player player : eligiblePlayers) {
                giveRewardsWithChances(player, teamName);
            }
        } else {
            for (Player player : eligiblePlayers) {
                for (String command : rewards) {
                    String formattedCommand = command
                            .replace("%player%", player.getName())
                            .replace("%zone%", name)
                            .replace("%zone_id%", id)
                            .replace("%zone_name%", name)
                            .replace("%capturezones_team_name%", teamName);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formattedCommand);
                }
            }
        }

        Bukkit.getScheduler().runTaskLater(CaptureZones.getInstance(), () -> {
            isRespawning = false;
            startCapture();
        }, getRespawnDelay());
    }

    private void giveRewardsWithChances(Player player, String teamName) {
        List<RewardEntry> validRewards = new ArrayList<>();
        Random random = new Random();

        for (String rawReward : rewards) {
            double chance = 100.0;
            String command = rawReward.trim();
            int open = command.lastIndexOf("(chance:");
            if (open != -1) {
                int close = command.indexOf(')', open);
                if (close != -1) {
                    try {
                        String chanceStr = command.substring(open + 8, close).trim();
                        chance = Double.parseDouble(chanceStr);
                        command = command.substring(0, open).trim();
                    } catch (NumberFormatException ignored) {}
                }
            }

            if ("one".equalsIgnoreCase(rewardType)) {
                if (chance > 0) validRewards.add(new RewardEntry(command, chance));
            } else {
                if (random.nextDouble() * 100 < chance) {
                    String formatted = formatRewardCommand(command, player, teamName);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formatted);
                }
            }
        }

        if ("one".equalsIgnoreCase(rewardType) && !validRewards.isEmpty()) {
            double totalWeight = validRewards.stream().mapToDouble(r -> r.chance).sum();
            double pick = random.nextDouble() * totalWeight;
            double current = 0.0;
            for (RewardEntry entry : validRewards) {
                current += entry.chance;
                if (pick <= current) {
                    String formatted = formatRewardCommand(entry.command, player, teamName);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formatted);
                    break;
                }
            }
        }
    }

    private String formatRewardCommand(String command, Player player, String teamName) {
        return command
                .replace("%player%", player.getName())
                .replace("%zone%", name)
                .replace("%zone_id%", id)
                .replace("%zone_name%", name)
                .replace("%capturezones_team_name%", teamName);
    }

    private void executeCommands(List<String> commands) {
        for (String command : commands) {
            String formattedCommand = command
                    .replace("%zone%", name)
                    .replace("%zone_id%", id)
                    .replace("%zone_name%", name)
                    .replace("%zone_position_cords%",
                            String.format("%.1f, %.1f, %.1f",
                                    center.getX(), center.getY(), center.getZ()));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formattedCommand);
        }
    }

    // --- Проверки местоположения ---
    public boolean isLocationInZone(Location loc) {
        switch (positionType) {
            case "circle":
                return loc.distance(center) <= horizontalRadius;
            case "cube":
                return Math.abs(loc.getX() - center.getX()) <= horizontalRadius &&
                        Math.abs(loc.getY() - center.getY()) <= verticalRadius &&
                        Math.abs(loc.getZ() - center.getZ()) <= horizontalRadius;
            case "single-chunk":
                return loc.getChunk().getX() == center.getChunk().getX() &&
                        loc.getChunk().getZ() == center.getChunk().getZ();
            case "multi-chunk":
                int cx = loc.getChunk().getX();
                int cz = loc.getChunk().getZ();
                for (String chunkStr : chunkList) {
                    String[] parts = chunkStr.split(",");
                    if (parts.length != 2) continue;
                    try {
                        int x = Integer.parseInt(parts[0].trim());
                        int z = Integer.parseInt(parts[1].trim());
                        if (cx == x && cz == z) return true;
                    } catch (NumberFormatException ignored) {}
                }
                return false;
            default:
                return false;
        }
    }

    public boolean isPlayerInZone(Player player) {
        return isLocationInZone(player.getLocation());
    }

    public List<Player> getPlayersInZone() {
        List<Player> players = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!isPlayerInZone(player)) continue;
            if (useTeams) {
                String team = TeamManager.getInstance().getPlayerTeam(player);
                if (team == null || !allowedTeams.contains(team)) {
                    continue;
                }
            }
            players.add(player);
        }
        return players;
    }

    // --- Геттеры и сеттеры ---
    public String getId() { return id; }
    public String getName() { return name; }
    public Location getCenter() { return center; }
    public String getPositionType() { return positionType; }
    public int getVerticalRadius() { return verticalRadius; }
    public int getHorizontalRadius() { return horizontalRadius; }
    public boolean isActive() { return isActive; }
    public long getStartTime() { return startTime; }
    public int getCurrentCapture() { return currentCapture; }
    public int getMaxCapture() { return maxCapture; }
    public String getCurrentCapturingTeam() { return currentCapturingTeam; }
    public Map<Integer, PlaceholderManager.PlaceholderData> getPlaceholders() { return placeholders; }
    public boolean useTeams() { return useTeams; }
    public Set<String> getAllowedTeams() { return allowedTeams; }
    public List<EffectManager.EffectData> getEffectDataList() { return effectDataList; }
    public long getDespawnDelay() { return despawnDelay; }
    public int getRespawnDelay() { return respawnDelay; }
    public int getCaptureAddInterval() { return captureAddInterval; }
    public List<String> getRespawnCommands() { return respawnCommands; }
    public List<String> getChunkList() { return chunkList; }
    public boolean isRewardChancesEnabled() { return rewardChancesEnabled; }
    public String getRewardType() { return rewardType; }
    public int getPerimeterMinY() { return perimeterMinY; }
    public int getPerimeterMaxY() { return perimeterMaxY; }
    public int getInitialSpawnDelay() { return initialSpawnDelay; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public void setCenter(Location center) { this.center = center; }
    public void setId(String id) { this.id = id; }

    // --- Пересчёт команды при входе/выходе ---
    public void recalculateCaptureTeam() {
        if (!useTeams || !isActive) return;
        Set<String> teamsInZone = new HashSet<>();
        for (Player player : getPlayersInZone()) {
            String team = TeamManager.getInstance().getPlayerTeam(player);
            if (team != null && allowedTeams.contains(team)) {
                teamsInZone.add(team);
            }
        }
        if (teamsInZone.size() != 1) {
            this.currentCapturingTeam = null;
            this.currentCapture = 0;
            CaptureZones.getInstance().getEffectManager().updateEffectColorsForZone(this);
        } else {
            String team = teamsInZone.iterator().next();
            if (!team.equals(this.currentCapturingTeam)) {
                this.currentCapturingTeam = team;
                CaptureZones.getInstance().getEffectManager().updateEffectColorsForZone(this);
            }
        }
    }
}
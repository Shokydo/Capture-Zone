package ru.shakydo.capturezones;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;

public class TeamManager {
    private static TeamManager instance;
    private final CaptureZones plugin;
    private final Map<String, Team> teams = new HashMap<>();
    private final Map<UUID, String> playerTeamCache = new HashMap<>();

    private TeamManager(CaptureZones plugin) {
        this.plugin = plugin;
        loadTeams();
    }

    public static TeamManager getInstance() {
        return instance;
    }

    public static void initialize(CaptureZones plugin) {
        if (instance == null) {
            instance = new TeamManager(plugin);
        }
    }

    public void loadTeams() {
        teams.clear();
        playerTeamCache.clear();

        File teamsFile = new File(plugin.getDataFolder(), "teams.yml");
        if (!teamsFile.exists()) {
            plugin.saveResource("teams.yml", false);
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(teamsFile);
        ConfigurationSection teamsSection = config.getConfigurationSection("teams");
        if (teamsSection == null) {
            plugin.getLogger().warning("No 'teams' section in teams.yml!");
            return;
        }

        for (String teamId : teamsSection.getKeys(false)) {
            ConfigurationSection teamSec = teamsSection.getConfigurationSection(teamId);
            if (teamSec == null) continue;

            String name = teamSec.getString("name", teamId);
            String permission = teamSec.getString("permission", "");
            String color = teamSec.getString("color", "&f");
            String particleColor = teamSec.getString("particle-colors", "#FFFFFF");

            teams.put(teamId, new Team(teamId, name, permission, color, particleColor));
        }

        plugin.getLogger().info("Loaded " + teams.size() + " teams from teams.yml");
    }

    public String getPlayerTeam(Player player) {
        UUID uuid = player.getUniqueId();
        if (playerTeamCache.containsKey(uuid)) {
            return playerTeamCache.get(uuid);
        }

        for (Team team : teams.values()) {
            if (player.hasPermission(team.permission)) {
                playerTeamCache.put(uuid, team.id);
                return team.id;
            }
        }

        playerTeamCache.put(uuid, null);
        return null;
    }

    public Team getTeam(String teamId) {
        return teams.get(teamId);
    }

    public Set<String> getAllTeamIds() {
        return teams.keySet();
    }

    public void clearPlayerCache(Player player) {
        playerTeamCache.remove(player.getUniqueId());
    }

    public static class Team {
        public final String id;
        public final String name;
        public final String permission;
        public final String color; // для чата
        public final String particleColor; // для эффектов

        public Team(String id, String name, String permission, String color, String particleColor) {
            this.id = id;
            this.name = name;
            this.permission = permission;
            this.color = color;
            this.particleColor = particleColor;
        }
    }
}
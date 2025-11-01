package ru.shakydo.capturezones;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Particle.DustOptions;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.HashSet;
import java.util.Set;

public class EffectManager {
    private final CaptureZones plugin;
    private final Map<String, BukkitTask> activeEffects = new HashMap<>();
    private final Map<String, Set<ArmorStand>> zoneSingleEntities = new HashMap<>();

    public EffectManager(CaptureZones plugin) {
        this.plugin = plugin;
    }

    public void startEffect(Zone zone) {
        // Полная остановка ВСЕХ эффектов для зоны (включая delayed)
        stopEffect(zone);

        List<EffectData> effects = zone.getEffectDataList();
        for (int i = 0; i < effects.size(); i++) {
            EffectData data = effects.get(i);
            String taskId = zone.getId() + "_effect_" + i;

            // Сброс анимаций (на всякий случай — уже делается в Zone, но дублирование безопасно)
            data.currentRotationAngle = 0.0;
            data.currentPulseOffset = 0.0;
            data.currentBreatheState = 0.0;
            data.currentColorIndex = 0;
            data.currentLoopAngle = 0.0;
            data.currentCustomAngle = 0.0;
            data.currentCustomCycle = 0;
            data.customCompleted = false;

            // Запрет повтора для single-entity
            if ("block".equalsIgnoreCase(data.type) && data.singleEntity) {
                data.repeatInterval = 0;
            }

            Runnable effectRunnable = () -> {
                if (!zone.isActive()) return;
                updateAnimations(data);
                Location baseCenter = zone.getCenter().clone().add(data.offsetX, data.offsetY, data.offsetZ);
                String type = data.type.toLowerCase();
                switch (type) {
                    case "line": createLineEffect(baseCenter, data, zone); break;
                    case "vertical-line": createVerticalLinesEffect(baseCenter, data, zone); break;
                    case "block": createBlockEffect(baseCenter, data, zone); break;
                    case "perimeter": createPerimeterEffect(baseCenter, data, zone); break;
                    case "hollow":
                        if ("circle".equals(zone.getPositionType())) {
                            createHollowCircleEffect(baseCenter, data, zone);
                        } else if ("cube".equals(zone.getPositionType())) {
                            createHollowCubeEffect(baseCenter, data, zone);
                        }
                        break;
                    case "cube": createWireframeCubeEffect(baseCenter, data, zone); break;
                    case "circle": createRotatedCircleEffect(baseCenter, data, zone); break;
                    case "sphere": createSphereEffect(baseCenter, data, zone); break;
                    default:
                        plugin.getLogger().warning("Unknown effect type: " + type);
                        break;
                }
            };

            if ("delayed".equalsIgnoreCase(data.spawnType)) {
                // Запускаем delayed задачу и сохраняем её, если есть повтор
                BukkitTask delayedTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    effectRunnable.run();
                    if (data.repeatInterval > 0) {
                        BukkitTask repeatTask = Bukkit.getScheduler().runTaskTimer(plugin, effectRunnable,
                                data.repeatInterval, data.repeatInterval);
                        activeEffects.put(taskId, repeatTask);
                    }
                }, data.spawnDelay);
                // ❗ Важно: delayed-задачу НЕЛЬЗЯ отменить через activeEffects, но stopEffect() не отменяет её!
                // Поэтому нужно хранить ВСЕ задачи, включая delayed.
                activeEffects.put(taskId + "_delayed", delayedTask);
            } else {
                effectRunnable.run();
                if (data.repeatInterval > 0) {
                    BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, effectRunnable,
                            data.repeatInterval, data.repeatInterval);
                    activeEffects.put(taskId, task);
                }
            }
        }
    }

    private void updateAnimations(EffectData data) {
        // Вращение
        if (data.hasAnimation) {
            data.currentRotationAngle += Math.toRadians(data.animateSpeed);
        }

        // Пульсация радиуса
        if (data.pulse) {
            data.currentPulseOffset += data.pulseSpeed;
            double pulse = Math.sin(data.currentPulseOffset) * (data.pulseMax - data.pulseMin) + data.pulseMin;
            data.currentPulseRadius = pulse;
        }

        // Дыхание (плотность частиц)
        if (data.breathe) {
            data.currentBreatheState += data.breatheSpeed;
            data.currentBreatheDensity = (Math.sin(data.currentBreatheState) + 1.0) / 2.0;
        }

        // Смена цвета
        if (data.colorCycle) {
            data.currentColorIndex = (data.currentColorIndex + 1) % data.colors.length;
        }
    }

    public void updateEffectColorsForZone(Zone zone) {
        List<EffectData> effects = zone.getEffectDataList();
        for (EffectData data : effects) {
            if (!data.useTeamColors) continue;

            String capturingTeamId = zone.getCurrentCapturingTeam();
            if (capturingTeamId == null) {
                // 🔁 СБРОС НА ОРИГИНАЛЬНЫЕ ЦВЕТА
                data.colors = data.originalColors.clone();
                data.currentColorIndex = 0;
                continue;
            }

            TeamManager.Team team = TeamManager.getInstance().getTeam(capturingTeamId);
            if (team == null) {
                // 🔁 Тоже сброс, если команда не найдена
                data.colors = data.originalColors.clone();
                data.currentColorIndex = 0;
                continue;
            }

            // Установка цвета команды
            String colorHex = team.particleColor.trim();
            if (colorHex.startsWith("#")) colorHex = colorHex.substring(1);
            if (colorHex.length() != 6) colorHex = "FFFFFF";
            data.colors = new String[]{colorHex};
            data.currentColorIndex = 0;
        }
    }

    // ================ ЭФФЕКТЫ ================

    private void createLineEffect(Location center, EffectData data, Zone zone) {
        double minR = data.minRadius + (data.pulse ? data.currentPulseRadius : 0);
        double maxR = data.maxRadius + (data.pulse ? data.currentPulseRadius : 0);
        int totalSteps = data.particleCount > 0 ? data.particleCount : 360;
        double angleStep = 2 * Math.PI / totalSteps;
        for (int i = 0; i < totalSteps; i += data.angleInterval) {
            double angle = i * angleStep;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            int particlesPerLine = Math.max(1, (int) ((maxR - minR) / 0.5));
            for (int j = 0; j < particlesPerLine; j++) {
                if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                double progress = (double) j / (particlesPerLine - 1);
                double radius = minR + (maxR - minR) * progress + data.particleRadius;
                double x = center.getX() + radius * cos;
                double z = center.getZ() + radius * sin;
                double y = center.getY();
                if (data.zigzag && j % data.zigzags == 0) {
                    y += data.zigzagOffsetY;
                    x += data.zigzagOffsetX;
                    z += data.zigzagOffsetZ;
                }
                Location loc = new Location(center.getWorld(), x, y, z);
                spawnParticle(loc, data);
            }
        }
    }

    private void createVerticalLinesEffect(Location center, EffectData data, Zone zone) {
        double radius = data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
        int steps = data.particleCount > 0 ? data.particleCount : 360;
        double angleStep = 2 * Math.PI / steps;
        for (int i = 0; i < steps; i += Math.max(1, data.stepInterval)) {
            double angle = i * angleStep;
            double x = center.getX() + radius * Math.cos(angle);
            double z = center.getZ() + radius * Math.sin(angle);
            double yStart = center.getY() - zone.getVerticalRadius();
            double yEnd = center.getY() + zone.getVerticalRadius();
            int lineSteps = (int) ((yEnd - yStart) / data.heightStep);
            for (int j = 0; j <= lineSteps; j++) {
                if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                double y = yStart + j * data.heightStep;
                Location loc = new Location(center.getWorld(), x, y, z);
                spawnParticle(loc, data);
            }
        }
    }

    private void createBlockEffect(Location center, EffectData data, Zone zone) {
        if (!data.singleEntity) {
            int radius = (int) (data.effectRadius + data.particleRadius);
            int height = zone.getVerticalRadius();
            for (int x = -radius; x <= radius; x++) {
                for (int y = -height; y <= height; y++) {
                    for (int z = -radius; z <= radius; z++) {
                        Location loc = center.clone().add(x, y, z);
                        spawnParticle(loc, data);
                    }
                }
            }
            return;
        }

        String key = zone.getId() + "_block_entity";
        Set<ArmorStand> entities = zoneSingleEntities.get(key);
        ArmorStand as;
        if (entities == null || entities.isEmpty()) {
            Location loc = center.clone().add(data.offsetX, data.offsetY, data.offsetZ);
            as = (ArmorStand) loc.getWorld().spawnEntity(loc, EntityType.ARMOR_STAND);
            as.setVisible(false);
            as.setMarker(true);
            as.setGravity(false);
            as.setSmall(false);
            as.setArms(false);
            as.setBasePlate(false);
            as.setInvulnerable(true);

            Material mat = Material.getMaterial(data.material.toUpperCase());
            if (mat == null || !mat.isBlock()) mat = Material.STONE;
            ItemStack head = new ItemStack(mat);
            ItemMeta meta = head.getItemMeta();
            if (meta != null) {
                if (!data.nbtName.isEmpty()) {
                    meta.setDisplayName(org.bukkit.ChatColor.translateAlternateColorCodes('&', data.nbtName));
                }
                if (!data.nbtLore.isEmpty()) {
                    List<String> lore = new ArrayList<>();
                    for (String line : data.nbtLore) {
                        lore.add(org.bukkit.ChatColor.translateAlternateColorCodes('&', line));
                    }
                    meta.setLore(lore);
                }
                head.setItemMeta(meta);
            }
            as.setHelmet(head);

            if (data.glow) {
                enableGlow(as, data.glowColor);
            }
            if (data.scale != 1.0) {
                try {
                    java.lang.reflect.Method method = as.getClass().getMethod("setScale", float.class);
                    method.invoke(as, (float) data.scale);
                } catch (Exception ignored) {}
            }

            entities = new HashSet<>();
            entities.add(as);
            zoneSingleEntities.put(key, entities);
        } else {
            as = entities.iterator().next();
        }

        float yaw = data.yawOffset;
        float pitch = data.pitchOffset;
        if ("loop".equals(data.animateMode)) {
            data.currentLoopAngle += data.animateSpeed;
            data.currentLoopAngle %= 360.0;
            if (data.currentLoopAngle < 0) data.currentLoopAngle += 360.0;
            double angle = data.currentLoopAngle;
            switch (data.animateAxis) {
                case "y": yaw = (float) angle; break;
                case "x": pitch = (float) angle; break;
                case "z":
                    yaw = (float) angle;
                    pitch = (float) angle;
                    break;
            }
        } else if ("custom".equals(data.animateMode)) {
            if (!data.customCompleted) {
                data.currentCustomAngle += data.animateSpeed;
                if (Math.abs(data.currentCustomAngle) >= Math.abs(data.customAngle)) {
                    data.currentCustomCycle++;
                    if (data.currentCustomCycle >= data.customRepeats) {
                        data.customCompleted = true;
                        data.currentCustomAngle = data.customAngle;
                    } else {
                        data.currentCustomAngle = 0;
                    }
                }
            }
            double angle = data.customCompleted ? data.customAngle : data.currentCustomAngle;
            switch (data.animateAxis) {
                case "y": yaw = (float) angle; break;
                case "x": pitch = (float) angle; break;
                case "z":
                    yaw = (float) angle;
                    pitch = (float) angle;
                    break;
            }
        }
        as.setRotation(yaw, pitch);
    }

    private void createHollowCircleEffect(Location center, EffectData data, Zone zone) {
        double radius = data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
        for (int i = 0; i < data.particleCount; i++) {
            if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
            double angle = (2 * Math.PI * i) / data.particleCount;
            double x = center.getX() + radius * Math.cos(angle);
            double z = center.getZ() + radius * Math.sin(angle);
            Location loc = new Location(center.getWorld(),
                    x + (Math.random() - 0.5) * data.particleOffsetX,
                    center.getY() + data.particleOffsetY + (Math.random() - 0.5) * 0.5,
                    z + (Math.random() - 0.5) * data.particleOffsetZ);
            spawnParticle(loc, data);
        }
    }

    private void createHollowCubeEffect(Location center, EffectData data, Zone zone) {
        int radius = (int) (data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0));
        int height = zone.getVerticalRadius();
        for (int x = -radius; x <= radius; x++) {
            for (int y = -height; y <= height; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.abs(x) == radius || Math.abs(y) == height || Math.abs(z) == radius) {
                        if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                        Location loc = center.clone().add(x, y, z);
                        loc.add(
                                (Math.random() - 0.5) * data.particleOffsetX,
                                (Math.random() - 0.5) * data.particleOffsetY,
                                (Math.random() - 0.5) * data.particleOffsetZ
                        );
                        spawnParticle(loc, data);
                    }
                }
            }
        }
    }

    private void createPerimeterEffect(Location center, EffectData data, Zone zone) {
        String posType = zone.getPositionType();
        World world = center.getWorld();
        if ("single-chunk".equals(posType)) {
            int chunkX = center.getChunk().getX();
            int chunkZ = center.getChunk().getZ();
            double blockX = chunkX * 16.0;
            double blockZ = chunkZ * 16.0;
            drawChunkPerimeter(world, blockX, blockZ, center.getY(), zone.getVerticalRadius(), data.yLines, data);
        } else if ("multi-chunk".equals(posType)) {
            Set<ChunkKey> chunks = new HashSet<>();
            for (String chunkStr : zone.getChunkList()) {
                String[] parts = chunkStr.split(",");
                if (parts.length != 2) continue;
                try {
                    int x = Integer.parseInt(parts[0].trim());
                    int z = Integer.parseInt(parts[1].trim());
                    chunks.add(new ChunkKey(x, z));
                } catch (NumberFormatException ignored) {}
            }
            drawMultiChunkPerimeter(world, chunks, zone.getPerimeterMinY(), zone.getPerimeterMaxY(), data.yLines, data);
        } else if ("circle".equals(posType)) {
            double radius = zone.getHorizontalRadius() + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
            int steps = data.particleCount > 0 ? data.particleCount : 100;
            double yStart = center.getY() - zone.getVerticalRadius();
            double yEnd = center.getY() + zone.getVerticalRadius();
            double yStep = (yEnd - yStart) / Math.max(1, data.yLines - 1);
            for (int line = 0; line < data.yLines; line++) {
                double y = yStart + line * yStep;
                for (int i = 0; i < steps; i++) {
                    if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                    double angle = 2 * Math.PI * i / steps;
                    double x = center.getX() + radius * Math.cos(angle);
                    double z = center.getZ() + radius * Math.sin(angle);
                    Location loc = new Location(world, x, y, z);
                    spawnParticle(loc, data);
                }
            }
        } else if ("cube".equals(posType)) {
            int r = zone.getHorizontalRadius();
            double yStart = center.getY() - zone.getVerticalRadius();
            double yEnd = center.getY() + zone.getVerticalRadius();
            double yStep = (yEnd - yStart) / Math.max(1, data.yLines - 1);
            for (int line = 0; line < data.yLines; line++) {
                double y = yStart + line * yStep;
                double xMin = center.getX() - r - data.particleRadius - (data.pulse ? data.currentPulseRadius : 0);
                double xMax = center.getX() + r + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
                double zMin = center.getZ() - r - data.particleRadius - (data.pulse ? data.currentPulseRadius : 0);
                double zMax = center.getZ() + r + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
                for (double x = xMin; x <= xMax; x += 0.5) {
                    if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                    spawnParticle(new Location(world, x, y, zMin), data);
                    spawnParticle(new Location(world, x, y, zMax), data);
                }
                for (double z = zMin; z <= zMax; z += 0.5) {
                    if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                    spawnParticle(new Location(world, xMin, y, z), data);
                    spawnParticle(new Location(world, xMax, y, z), data);
                }
            }
        }
    }

    private void createWireframeCubeEffect(Location center, EffectData data, Zone zone) {
        int r = (int) (data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0));
        int h = zone.getVerticalRadius();
        World w = center.getWorld();
        double cx = center.getX(), cy = center.getY(), cz = center.getZ();
        double[][] baseCorners = {
                {-r, -h, -r}, {r, -h, -r},
                {r, -h, r}, {-r, -h, r},
                {-r, h, -r}, {r, h, -r},
                {r, h, r}, {-r, h, r}
        };
        double[][] rotatedCorners = new double[8][3];
        for (int i = 0; i < 8; i++) {
            double x = baseCorners[i][0];
            double y = baseCorners[i][1];
            double z = baseCorners[i][2];
            double finalX = x, finalY = y, finalZ = z;
            if (data.hasAnimation) {
                double cosA = Math.cos(data.currentRotationAngle);
                double sinA = Math.sin(data.currentRotationAngle);
                switch (data.animateAxis) {
                    case "x":
                        finalY = y * cosA - z * sinA;
                        finalZ = y * sinA + z * cosA;
                        break;
                    case "y":
                        finalX = x * cosA + z * sinA;
                        finalZ = -x * sinA + z * cosA;
                        break;
                    case "z":
                        finalX = x * cosA - y * sinA;
                        finalY = x * sinA + y * cosA;
                        break;
                }
            }
            rotatedCorners[i][0] = cx + finalX;
            rotatedCorners[i][1] = cy + finalY;
            rotatedCorners[i][2] = cz + finalZ;
        }
        int[][] edges = {
                {0,1}, {1,2}, {2,3}, {3,0},
                {4,5}, {5,6}, {6,7}, {7,4},
                {0,4}, {1,5}, {2,6}, {3,7}
        };
        for (int[] edge : edges) {
            Location a = new Location(w, rotatedCorners[edge[0]][0], rotatedCorners[edge[0]][1], rotatedCorners[edge[0]][2]);
            Location b = new Location(w, rotatedCorners[edge[1]][0], rotatedCorners[edge[1]][1], rotatedCorners[edge[1]][2]);
            drawLine(a, b, data);
        }
    }

    private void createRotatedCircleEffect(Location center, EffectData data, Zone zone) {
        double radius = data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
        int count = data.particleCount > 0 ? data.particleCount : 100;
        double tiltX = Math.toRadians(data.tiltX);
        double tiltZ = Math.toRadians(data.tiltZ);
        for (int i = 0; i < count; i++) {
            if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
            double angle = 2 * Math.PI * i / count;
            double x = radius * Math.cos(angle);
            double z = radius * Math.sin(angle);
            double y = 0;
            double y2 = y * Math.cos(tiltX) - z * Math.sin(tiltX);
            double z2 = y * Math.sin(tiltX) + z * Math.cos(tiltX);
            double x3 = x * Math.cos(tiltZ) - y2 * Math.sin(tiltZ);
            double y3 = x * Math.sin(tiltZ) + y2 * Math.cos(tiltZ);
            double finalX = x3, finalY = y3, finalZ = z2;
            if (data.hasAnimation) {
                double cosA = Math.cos(data.currentRotationAngle);
                double sinA = Math.sin(data.currentRotationAngle);
                switch (data.animateAxis) {
                    case "x":
                        finalY = y3 * cosA - z2 * sinA;
                        finalZ = y3 * sinA + z2 * cosA;
                        break;
                    case "y":
                        finalX = x3 * cosA + z2 * sinA;
                        finalZ = -x3 * sinA + z2 * cosA;
                        break;
                    case "z":
                        finalX = x3 * cosA - y3 * sinA;
                        finalY = x3 * sinA + y3 * cosA;
                        break;
                }
            }
            Location loc = new Location(center.getWorld(),
                    center.getX() + finalX + (Math.random() - 0.5) * data.particleOffsetX,
                    center.getY() + finalY + (Math.random() - 0.5) * data.particleOffsetY,
                    center.getZ() + finalZ + (Math.random() - 0.5) * data.particleOffsetZ);
            spawnParticle(loc, data);
        }
    }

    private void createSphereEffect(Location center, EffectData data, Zone zone) {
        double radius = data.effectRadius + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
        int count = data.particleCount > 0 ? data.particleCount : 200;
        for (int i = 0; i < count; i++) {
            if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
            double theta = Math.acos(2 * Math.random() - 1);
            double phi = 2 * Math.PI * Math.random();
            double x = radius * Math.sin(theta) * Math.cos(phi);
            double y = radius * Math.sin(theta) * Math.sin(phi);
            double z = radius * Math.cos(theta);
            double finalX = x, finalY = y, finalZ = z;
            if (data.hasAnimation) {
                double cosA = Math.cos(data.currentRotationAngle);
                double sinA = Math.sin(data.currentRotationAngle);
                switch (data.animateAxis) {
                    case "x":
                        finalY = y * cosA - z * sinA;
                        finalZ = y * sinA + z * cosA;
                        break;
                    case "y":
                        finalX = x * cosA + z * sinA;
                        finalZ = -x * sinA + z * cosA;
                        break;
                    case "z":
                        finalX = x * cosA - y * sinA;
                        finalY = x * sinA + y * cosA;
                        break;
                }
            }
            Location loc = new Location(center.getWorld(),
                    center.getX() + finalX + (Math.random() - 0.5) * data.particleOffsetX,
                    center.getY() + finalY + (Math.random() - 0.5) * data.particleOffsetY,
                    center.getZ() + finalZ + (Math.random() - 0.5) * data.particleOffsetZ);
            spawnParticle(loc, data);
        }
    }

    private void drawLine(Location a, Location b, EffectData data) {
        Vector dir = b.toVector().subtract(a.toVector());
        double length = dir.length();
        int steps = Math.max(1, (int)(length / 0.5));
        for (int i = 0; i <= steps; i++) {
            if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
            double t = (double) i / steps;
            Vector offset = dir.clone().multiply(t);
            Location loc = a.clone().add(offset);
            spawnParticle(loc, data);
        }
    }

    private void drawChunkPerimeter(World world, double baseX, double baseZ, double baseY, int verticalRadius, int yLines, EffectData data) {
        double yStart = baseY - verticalRadius;
        double yEnd = baseY + verticalRadius;
        double yStep = (yEnd - yStart) / Math.max(1, yLines - 1);
        double radius = 16.0 + data.particleRadius + (data.pulse ? data.currentPulseRadius : 0);
        for (int line = 0; line < yLines; line++) {
            double y = yStart + line * yStep;
            for (double x = baseX - data.particleRadius; x <= baseX + radius; x += 0.5) {
                if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                spawnParticle(new Location(world, x, y, baseZ - data.particleRadius), data);
                spawnParticle(new Location(world, x, y, baseZ + radius), data);
            }
            for (double z = baseZ - data.particleRadius; z <= baseZ + radius; z += 0.5) {
                if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                spawnParticle(new Location(world, baseX - data.particleRadius, y, z), data);
                spawnParticle(new Location(world, baseX + radius, y, z), data);
            }
        }
    }

    private List<LineSegment> getMultiChunkPerimeterSegments(Set<ChunkKey> chunks) {
        List<LineSegment> segments = new ArrayList<>();
        for (ChunkKey chunk : chunks) {
            int cx = chunk.x;
            int cz = chunk.z;
            double startX = cx * 16.0;
            double endX = (cx + 1) * 16.0;
            double startZ = cz * 16.0;
            double endZ = (cz + 1) * 16.0;

            // Северная граница (z = startZ)
            if (!chunks.contains(new ChunkKey(cx, cz - 1))) {
                segments.add(new LineSegment(startX, startZ, endX, startZ));
            }

            // Южная граница (z = endZ)
            if (!chunks.contains(new ChunkKey(cx, cz + 1))) {
                segments.add(new LineSegment(startX, endZ, endX, endZ));
            }

            // Западная граница (x = startX)
            if (!chunks.contains(new ChunkKey(cx - 1, cz))) {
                segments.add(new LineSegment(startX, startZ, startX, endZ));
            }

            // Восточная граница (x = endX)
            if (!chunks.contains(new ChunkKey(cx + 1, cz))) {
                segments.add(new LineSegment(endX, startZ, endX, endZ));
            }
        }
        return segments;
    }

    private void drawMultiChunkPerimeter(World world, Set<ChunkKey> chunks, int minY, int maxY, int yLines, EffectData data) {
        if (chunks.isEmpty()) return;
        List<LineSegment> perimeterSegments = getMultiChunkPerimeterSegments(chunks);

        if (yLines <= 1) {
            // Режим "сплошной вертикальной линии"
            for (LineSegment segment : perimeterSegments) {
                double startX = segment.startX;
                double startZ = segment.startZ;
                double endX = segment.endX;
                double endZ = segment.endZ;

                // Длина сегмента по X и Z
                double dx = endX - startX;
                double dz = endZ - startZ;
                double length = Math.sqrt(dx * dx + dz * dz);
                int horizontalSteps = Math.max(1, (int) (length / 0.5));

                for (int i = 0; i <= horizontalSteps; i++) {
                    if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                    double hProgress = (double) i / horizontalSteps;
                    double x = startX + dx * hProgress;
                    double z = startZ + dz * hProgress;

                    // Вертикальная линия от minY до maxY
                    int verticalSteps = Math.max(1, maxY - minY);
                    for (int j = 0; j <= verticalSteps; j++) {
                        if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                        double y = minY + (maxY - minY) * ((double) j / verticalSteps);
                        Location loc = new Location(world, x, y, z);
                        spawnParticle(loc, data);
                    }
                }
            }
        } else {
            // Старая логика: рисуем yLines горизонтальных срезов
            double yStart = minY;
            double yEnd = maxY;
            double yStep = (yEnd - yStart) / Math.max(1, yLines - 1);
            for (int line = 0; line < yLines; line++) {
                double y = yStart + line * yStep;
                for (LineSegment segment : perimeterSegments) {
                    double startX = segment.startX;
                    double startZ = segment.startZ;
                    double endX = segment.endX;
                    double endZ = segment.endZ;

                    // Длина сегмента по X и Z
                    double dx = endX - startX;
                    double dz = endZ - startZ;
                    double length = Math.sqrt(dx * dx + dz * dz);
                    int steps = Math.max(1, (int) (length / 0.5));

                    for (int i = 0; i <= steps; i++) {
                        if (data.breathe && Math.random() > data.currentBreatheDensity) continue;
                        double progress = (double) i / steps;
                        double x = startX + dx * progress;
                        double z = startZ + dz * progress;
                        Location loc = new Location(world, x, y, z);
                        spawnParticle(loc, data);
                    }
                }
            }
        }
    }

    private void enableGlow(ArmorStand as, String colorName) {
        String teamName = "glow_" + as.getUniqueId().toString().substring(0, 10);
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team team = sb.getTeam(teamName);
        if (team == null) {
            team = sb.registerNewTeam(teamName);
            team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
            try {
                team.setColor(org.bukkit.ChatColor.valueOf(colorName.toUpperCase()));
            } catch (Exception e) {
                team.setColor(org.bukkit.ChatColor.WHITE);
            }
        }
        team.addEntry(as.getUniqueId().toString());
        as.setGlowing(true);
    }

    private void spawnParticle(Location loc, EffectData data) {
        try {
            Particle particle = Particle.valueOf(data.particle.toUpperCase());
            if ("REDSTONE".equals(particle.name()) || "DUST".equals(particle.name())) {
                Color color = data.getCurrentColor();
                loc.getWorld().spawnParticle(particle, loc, 1, 0, 0, 0, 0, new DustOptions(color, 1.0f));
            } else if ("BLOCK_CRACK".equals(particle.name())) {
                Material mat = Material.getMaterial(data.material.toUpperCase());
                if (mat == null || !mat.isBlock()) mat = Material.STONE;
                loc.getWorld().spawnParticle(particle, loc, 1, 0, 0, 0, 0, mat.createBlockData());
            } else {
                loc.getWorld().spawnParticle(particle, loc, 1, 0, 0, 0, 0);
            }
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Unknown particle: " + data.particle + ". Using FLAME.");
            loc.getWorld().spawnParticle(Particle.FLAME, loc, 1);
        }
    }


    public void stopEffect(Zone zone) {
        // Удаляем и отменяем ВСЕ задачи, связанные с зоной
        activeEffects.entrySet().removeIf(entry -> {
            if (entry.getKey().startsWith(zone.getId() + "_effect_")) {
                entry.getValue().cancel();
                return true;
            }
            return false;
        });

        // Удаляем single-entity объекты
        String key = zone.getId() + "_block_entity";
        Set<ArmorStand> entities = zoneSingleEntities.remove(key);
        if (entities != null) {
            for (ArmorStand as : entities) {
                if (as != null && as.isValid()) {
                    as.remove();
                }
            }
        }
    }

    public void stopAllEffects() {
        for (Set<ArmorStand> set : zoneSingleEntities.values()) {
            for (ArmorStand as : set) {
                if (as != null && as.isValid()) as.remove();
            }
        }
        zoneSingleEntities.clear();
        activeEffects.values().forEach(BukkitTask::cancel);
        activeEffects.clear();
    }

    // ================ EFFECTDATA ================

    public static class EffectData {
        // Общие параметры
        public String type = "hollow";
        public int repeatInterval = 20;
        public int particleCount = 100;
        public String particle = "FLAME";
        public String[] colors = {"FF0000", "00FF00", "0000FF"};
        public double particleOffsetX = 0.01;
        public double particleOffsetY = 0.01;
        public double particleOffsetZ = 0.01;
        public double effectRadius;
        public double minRadius = 0.0;
        public double maxRadius;
        public double particleRadius = 0.0;
        public double offsetX = 0.0;
        public double offsetY = 0.0;
        public double offsetZ = 0.0;
        public double heightStep = 0.5;
        public int stepInterval = 1;
        public boolean zigzag = false;
        public int zigzags = 10;
        public double zigzagOffsetX = 0.0;
        public double zigzagOffsetY = 0.5;
        public double zigzagOffsetZ = 0.0;
        public String spawnType = "instant";
        public int spawnDelay = 40;
        public int angleInterval = 1;
        public int yLines = 1;
        public boolean useTeamColors = false;
        public final String[] originalColors;

        // Block-specific
        public String material = "STONE";
        public String nbtName = "";
        public List<String> nbtLore = new ArrayList<>();
        public boolean singleEntity = false;
        public float yawOffset = 0f;
        public float pitchOffset = 0f;
        public boolean glow = false;
        public String glowColor = "RED";
        public double scale = 1.0;

        // Circle-specific
        public double tiltX = 0.0;
        public double tiltZ = 0.0;

        // Анимация вращения
        public boolean hasAnimation = false;
        public String animateAxis = "y";
        public double animateSpeed = 0.0;
        public double currentRotationAngle = 0.0;

        // Пульсация
        public boolean pulse = false;
        public double pulseSpeed = 0.1;
        public double pulseMin = 0.0;
        public double pulseMax = 5.0;
        public double currentPulseRadius = 0.0;
        public double currentPulseOffset = 0.0; // ← НОВОЕ ПОЛЕ

        // Дыхание
        public boolean breathe = false;
        public double breatheSpeed = 0.1;
        public double currentBreatheDensity = 1.0;
        public double currentBreatheState = 0.0; // ← НОВОЕ ПОЛЕ

        // Смена цвета
        public boolean colorCycle = false;
        public int currentColorIndex = 0;

        // Внутренние состояния (не из конфига!)
        public double currentLoopAngle = 0.0;
        public double currentCustomAngle = 0.0;
        public int currentCustomCycle = 0;
        public boolean customCompleted = false;

        // Анимация ArmorStand
        public String animateMode = "static"; // "static", "loop", "custom"
        public int customRepeats = 1;
        public double customAngle = 360.0;

        public EffectData(ConfigurationSection config, int zoneRadius) {
            this.type = config.getString("type", "hollow");
            this.repeatInterval = config.getInt("repeat-interval", 20);
            this.particleCount = config.getInt("particle-count", 100);
            this.particle = config.getString("particle", "FLAME");
            this.colors = config.getString("colors", "FF0000,00FF00,0000FF").split(",");
            this.particleOffsetX = config.getDouble("particle-offset-x", 0.01);
            this.particleOffsetY = config.getDouble("particle-offset-y", 0.01);
            this.particleOffsetZ = config.getDouble("particle-offset-z", 0.01);
            this.effectRadius = config.getDouble("effect-radius", zoneRadius);
            this.minRadius = config.getDouble("min-radius", 0.0);
            this.maxRadius = config.getDouble("max-radius", zoneRadius);
            this.particleRadius = config.getDouble("particle-radius", 0.0);
            String[] offset = config.getString("offset-position", "0,0,0").split(",");
            this.offsetX = parseDouble(offset[0], 0.0);
            this.offsetY = parseDouble(offset[1], 0.0);
            this.offsetZ = parseDouble(offset[2], 0.0);
            this.heightStep = config.getDouble("height-step", 0.5);
            this.stepInterval = config.getInt("step-interval", 1);
            this.zigzag = config.getBoolean("zigzag", false);
            this.zigzags = config.getInt("zigzags", 10);
            String[] zigzagOffset = config.getString("zigzag_offset", "0,0.5,0").split(",");
            this.zigzagOffsetX = parseDouble(zigzagOffset[0], 0.0);
            this.zigzagOffsetY = parseDouble(zigzagOffset[1], 0.5);
            this.zigzagOffsetZ = parseDouble(zigzagOffset[2], 0.0);
            this.spawnType = config.getString("spawn", "instant");
            this.spawnDelay = config.getInt("spawn-delay", 40);
            this.angleInterval = config.getInt("angle-interval", 1);
            this.yLines = config.getInt("y-lines", 1);
            this.useTeamColors = config.getBoolean("team-colors", false);
            this.colors = config.getString("colors", "FF0000,00FF00,0000FF").split(",");
            this.originalColors = this.colors.clone();

            // Block
            this.material = config.getString("material", "STONE");
            this.nbtName = config.getString("nbt-name", "");
            this.nbtLore = config.getStringList("nbt-lore");
            this.singleEntity = config.getBoolean("single-entity", false);
            this.yawOffset = (float) config.getDouble("yaw-offset", 0.0);
            this.pitchOffset = (float) config.getDouble("pitch-offset", 0.0);
            this.glow = config.getBoolean("glow", false);
            this.glowColor = config.getString("glow-color", "RED");
            this.scale = config.getDouble("scale", 1.0);

            // Circle
            this.tiltX = config.getDouble("tilt-x", 0.0);
            this.tiltZ = config.getDouble("tilt-z", 0.0);

            // Анимация
            ConfigurationSection animateSection = config.getConfigurationSection("animate");
            if (animateSection != null) {
                this.hasAnimation = true;
                this.animateAxis = animateSection.getString("axis", "y").toLowerCase();
                this.animateSpeed = animateSection.getDouble("speed", 1.0);
            }

            // Пульсация
            this.pulse = config.getBoolean("pulse", false);
            this.pulseSpeed = config.getDouble("pulse-speed", 0.1);
            this.pulseMin = config.getDouble("pulse-min", 0.0);
            this.pulseMax = config.getDouble("pulse-max", 5.0);

            // Дыхание
            this.breathe = config.getBoolean("breathe", false);
            this.breatheSpeed = config.getDouble("breathe-speed", 0.1);

            // Смена цвета
            this.colorCycle = config.getBoolean("color-cycle", false);

            // ArmorStand анимация
            this.animateMode = config.getString("animate-mode", "static").toLowerCase();
            ConfigurationSection animateSec = config.getConfigurationSection("animate");
            if (animateSec != null) {
                this.animateAxis = animateSec.getString("axis", "y").toLowerCase();
                this.animateSpeed = animateSec.getDouble("speed", 1.0);
            }
            ConfigurationSection customSec = config.getConfigurationSection("animate-custom");
            if (customSec != null) {
                this.customRepeats = customSec.getInt("repeats", 1);
                this.customAngle = customSec.getDouble("angle", 360.0);
            }
        }

        private double parseDouble(String str, double def) {
            try {
                return Double.parseDouble(str.trim());
            } catch (NumberFormatException e) {
                return def;
            }
        }

        public Color getCurrentColor() {
            String colorStr = colors[currentColorIndex % colors.length].trim();
            if (colorStr.startsWith("#")) colorStr = colorStr.substring(1);
            try {
                int rgb = Integer.parseInt(colorStr, 16);
                return Color.fromRGB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
            } catch (NumberFormatException e) {
                return Color.RED;
            }
        }
    }

    private static class ChunkKey {
        final int x, z;
        ChunkKey(int x, int z) { this.x = x; this.z = z; }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            ChunkKey that = (ChunkKey) o;
            return x == that.x && z == that.z;
        }
        @Override public int hashCode() { return Objects.hash(x, z); }
    }

    private static class LineSegment {
        final double startX, startZ, endX, endZ;
        LineSegment(double startX, double startZ, double endX, double endZ) {
            this.startX = startX;
            this.startZ = startZ;
            this.endX = endX;
            this.endZ = endZ;
        }
    }
}
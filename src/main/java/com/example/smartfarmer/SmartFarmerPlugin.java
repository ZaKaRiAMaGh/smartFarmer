package com.example.smartfarmer;

import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.EnumSet;
import java.util.List;

/** Entry point. Registers the extra goal on each eligible farmer, without replacing vanilla AI. */
public final class SmartFarmerPlugin extends JavaPlugin {
    private static final double SEARCH_RADIUS = 12.0;
    private static final double SPEED = 0.85;

    @Override
    public void onEnable() {
        // Attach once to villagers already loaded, and to villagers spawned later.
        for (var world : Bukkit.getWorlds()) {
            for (Villager villager : world.getEntitiesByClass(Villager.class)) register(villager);
        }
        Bukkit.getPluginManager().registerEvents(new FarmerListener(this), this);
        // Re-check infrequently so baby villagers are registered after they grow up.
        // This is registration only; it never issues movement/pathfinding requests.
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (var world : Bukkit.getWorlds()) {
                for (Villager villager : world.getEntitiesByClass(Villager.class)) register(villager);
            }
        }, 100L, 100L);
        getLogger().info("SmartFarmer enabled; vanilla villager AI is left installed.");
    }

    void register(Villager villager) {
        if (!eligibleIdentity(villager)) return;
        GoalKey<Villager> key = HoeGoal.KEY;
        if (!getServer().getMobGoals().hasGoal(villager, key)) {
            // Low priority: vanilla movement goals win; this goal only runs when MOVE is available.
            getServer().getMobGoals().addGoal(villager, 10, new HoeGoal(this, villager));
        }
    }

    boolean eligibleIdentity(Villager villager) {
        return villager.isValid() && villager.isAdult()
                && villager.getProfession().equals(Villager.Profession.FARMER);
    }

    /** The claimed job-site memory must point at a composter, not merely a nearby composter. */
    Block composterJobSite(Villager villager) {
        Location jobSite = villager.getMemory(MemoryKey.JOB_SITE);
        if (jobSite == null || jobSite.getWorld() == null || !jobSite.getWorld().equals(villager.getWorld())) return null;
        Block block = jobSite.getBlock();
        return block.getType() == Material.COMPOSTER ? block : null;
    }

    /** Returns valid soil blocks in a 12-block horizontal radius, checking several ground heights. */
    List<Block> candidates(Villager villager) {
        Location here = villager.getLocation();
        int centerX = here.getBlockX();
        int centerY = here.getBlockY();
        int centerZ = here.getBlockZ();
        int radius = (int) Math.ceil(SEARCH_RADIUS);
        double radiusSquared = SEARCH_RADIUS * SEARCH_RADIUS;
        List<Block> result = new java.util.ArrayList<>();

        // Check chunk availability before looking up blocks, and reject square-corner
        // positions outside the intended circular horizontal search radius.
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if ((double) dx * dx + (double) dz * dz > radiusSquared) continue;
                int x = centerX + dx;
                int z = centerZ + dz;
                if (!villager.getWorld().isChunkLoaded(x >> 4, z >> 4)) continue;
                for (int dy = -3; dy <= 2; dy++) {
                    Block candidate = villager.getWorld().getBlockAt(x, centerY + dy, z);
                    Material type = candidate.getType();
                    if ((type == Material.DIRT || type == Material.GRASS_BLOCK)
                            && isValidHoeTarget(candidate)) {
                        result.add(candidate);
                    }
                }
            }
        }
        result.sort(java.util.Comparator.comparingDouble(
                b -> b.getLocation().add(0.5, 1.0, 0.5).distanceSquared(here)));
        return result;
    }

    /** Counts water blocks in the required 24-cell ring around a soil candidate. */
    int surroundingWaterCount(Block target) {
        int count = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                if (target.getRelative(dx, 0, dz).getType() == Material.WATER) count++;
            }
        }
        return count;
    }

    /** Gives a useful explanation when nearby dirt/grass almost matches the rule. */
    String targetFailureDetails(Villager villager) {
        Location here = villager.getLocation();
        int r = (int) Math.ceil(SEARCH_RADIUS);
        Block nearestSoil = null;
        double nearestDistance = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -3; dy <= 2; dy++) {
                    Block b = villager.getWorld().getBlockAt(here.getBlockX() + dx,
                            here.getBlockY() + dy, here.getBlockZ() + dz);
                    if (b.getChunk().isLoaded() && (b.getType() == Material.DIRT || b.getType() == Material.GRASS_BLOCK)) {
                        double distance = b.getLocation().add(0.5, 1.0, 0.5).distanceSquared(here);
                        if (distance < nearestDistance) { nearestDistance = distance; nearestSoil = b; }
                    }
                }
            }
        }
        if (nearestSoil == null) return "No dirt/grass candidate found within 12 horizontal blocks and 3 blocks below/2 above the villager.";
        int water = surroundingWaterCount(nearestSoil);
        boolean air = nearestSoil.getRelative(0, 1, 0).getType().isAir();
        return "Nearest soil at " + pos(nearestSoil) + ": air above=" + air
                + "; same-level ring water=" + water + "/24. All 24 ring positions must be WATER."
                + (water < 24 ? " Missing water positions=" + missingWaterPositions(nearestSoil) : "");
    }

    private String missingWaterPositions(Block target) {
        StringBuilder missing = new StringBuilder();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                if (target.getRelative(dx, 0, dz).getType() != Material.WATER) {
                    if (!missing.isEmpty()) missing.append(' ');
                    missing.append('(').append(dx).append(',').append(dz).append(')');
                }
            }
        }
        return missing.toString();
    }

    boolean isValidHoeTarget(Block target) {
        Material type = target.getType();
        if (type != Material.DIRT && type != Material.GRASS_BLOCK) return false;
        if (!target.getRelative(0, 1, 0).getType().isAir()) return false;
        // The 5x5 square around the target must have water in all 24 surrounding cells,
        // at exactly the target's Y level. The center cell is the soil to hoe.
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                if (target.getRelative(dx, 0, dz).getType() != Material.WATER) return false;
            }
        }
        return true;
    }

    String diagnose(Villager villager) {
        if (!villager.isAdult()) return "BLOCKED: villager is a baby.";
        if (!villager.getProfession().equals(Villager.Profession.FARMER)) return "BLOCKED: profession is " + villager.getProfession().key() + ", not farmer.";
        Block job = composterJobSite(villager);
        if (job == null) {
            Location memory = villager.getMemory(MemoryKey.JOB_SITE);
            return memory == null ? "BLOCKED: JOB_SITE memory is empty." : "BLOCKED: JOB_SITE is " + memory.getBlock().getType() + ", not a composter.";
        }
        List<Block> options = candidates(villager);
        if (options.isEmpty()) return "READY, BUT NO VALID TARGET. " + targetFailureDetails(villager);
        Block target = options.get(0);
        return "READY: composter job site at " + pos(job) + "; nearest valid target at " + pos(target) + ".";
    }

    static String pos(Block b) { return b.getX() + "," + b.getY() + "," + b.getZ(); }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                              @NotNull String label, @NotNull String[] args) {
        if (!command.getName().equalsIgnoreCase("farmer") || args.length != 1 || !args[0].equalsIgnoreCase("debug")) {
            sender.sendMessage("Usage: /farmer debug"); return true;
        }
        if (!(sender instanceof org.bukkit.entity.Player player)) {
            sender.sendMessage("Run this command in-game near the villager you want to inspect."); return true;
        }
        Villager nearest = null;
        double best = 16.0 * 16.0;
        for (Entity entity : player.getNearbyEntities(16, 16, 16)) {
            if (entity instanceof Villager villager) {
                double distance = villager.getLocation().distanceSquared(player.getLocation());
                if (distance < best) { best = distance; nearest = villager; }
            }
        }
        if (nearest == null) { sender.sendMessage("SmartFarmer: no villager within 16 blocks."); return true; }
        sender.sendMessage("SmartFarmer: " + nearest.getName() + " [" + nearest.getUniqueId() + "]");
        sender.sendMessage(diagnose(nearest));
        sender.sendMessage("Goal registered: " + getServer().getMobGoals().hasGoal(nearest, HoeGoal.KEY));
        sender.sendMessage("Bread pickup: mobGriefing=" + nearest.getWorld().getGameRuleValue(org.bukkit.GameRule.MOB_GRIEFING)
                + "; villager inventory slots occupied=" + java.util.Arrays.stream(nearest.getInventory().getContents())
                .filter(item -> item != null && !item.getType().isAir()).count() + "/8.");
        sender.sendMessage("Note: vanilla villager item pickup is not changed by SmartFarmer; the villager must be able to pick up items and have inventory space/food need.");
        return true;
    }

    /** A single-shot movement goal: path is set once in start(), never re-issued every tick. */
    private static final class HoeGoal implements Goal<Villager> {
        static final GoalKey<Villager> KEY = GoalKey.of(Villager.class,
                new NamespacedKey("smartfarmer", "hoe_farmland"));
        private final SmartFarmerPlugin plugin;
        private final Villager villager;
        private Block target;
        private int runningTicks;
        private long nextSearchTick;
        private boolean pathStarted;

        HoeGoal(SmartFarmerPlugin plugin, Villager villager) { this.plugin = plugin; this.villager = villager; }

        @Override public boolean shouldActivate() {
            if (villager.getWorld().getFullTime() < nextSearchTick) return false;
            if (!plugin.eligibleIdentity(villager) || plugin.composterJobSite(villager) == null || villager.isSleeping() || villager.hasActiveItem() || !isWorkTime()) return false;
            // Avoid hijacking an active trade or a villager currently carrying out an interaction.
            if (villager.getTrader() != null) return false;
            List<Block> choices = plugin.candidates(villager);
            if (choices.isEmpty()) {
                nextSearchTick = villager.getWorld().getFullTime() + 20L;
                return false;
            }
            target = choices.get(0);
            return true;
        }

        @Override public void start() {
            runningTicks = 0;
            pathStarted = false;
            if (target == null || !plugin.isValidHoeTarget(target)) return;
            // Pathfind to the air block directly ABOVE the soil. The soil block itself
            // is not a valid place for the villager's feet and caused failed approaches.
            Location stand = target.getRelative(0, 1, 0).getLocation().add(0.5, 0, 0.5);
            // The only pathfinding request for this run. The goal never spams moveTo().
            pathStarted = villager.getPathfinder().moveTo(stand, SPEED);
        }

        @Override public void tick() {
            runningTicks++;
            if (target == null || !target.getChunk().isLoaded() || !plugin.isValidHoeTarget(target)) return;
            villager.lookAt(target.getLocation().add(0.5, 0.5, 0.5));
            Location stand = target.getRelative(0, 1, 0).getLocation().add(0.5, 0, 0.5);
            if (villager.getLocation().distanceSquared(stand) <= 2.25) {
                // Re-check immediately before changing the block; no inventory, trade, or crop logic is touched.
                if (plugin.isValidHoeTarget(target) && plugin.composterJobSite(villager) != null) {
                    villager.swingMainHand();
                    target.setType(Material.FARMLAND, true);
                    villager.getWorld().playSound(target.getLocation(), Sound.ITEM_HOE_TILL, 1.0f, 1.0f);
                }
                villager.getPathfinder().stopPathfinding();
                target = null;
            }
        }

        @Override public boolean shouldStayActive() {
            if (target == null || !plugin.eligibleIdentity(villager) || plugin.composterJobSite(villager) == null
                    || villager.isSleeping() || villager.hasActiveItem() || villager.getTrader() != null || !isWorkTime() || !plugin.isValidHoeTarget(target)) return false;
            if (runningTicks > 160) return false; // Give up cleanly if blocked or unreachable.
            if (!pathStarted) return false;
            Location stand = target.getRelative(0, 1, 0).getLocation().add(0.5, 0, 0.5);
            return villager.getPathfinder().hasPath() || villager.getLocation().distanceSquared(stand) <= 2.25;
        }

        private boolean isWorkTime() {
            long time = villager.getWorld().getTime() % 24000L;
            return time >= 2000L && time < 9000L;
        }

        @Override public void stop() {
            // Only stop the path we started; no changes to vanilla goals or villager memories.
            if (pathStarted) villager.getPathfinder().stopPathfinding();
            target = null;
            pathStarted = false;
            // Avoid rescanning thousands of blocks every tick when no target is reachable.
            nextSearchTick = villager.getWorld().getFullTime() + 20L;
        }
        @Override public @NotNull GoalKey<Villager> getKey() { return KEY; }
        // Only claim MOVE. Looking at the soil does not need exclusive ownership
        // of the LOOK control, so vanilla look/interaction goals remain free to run.
        @Override public @NotNull EnumSet<GoalType> getTypes() { return EnumSet.of(GoalType.MOVE); }
    }
}

package com.strudsen.combat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class StrudsCombat extends JavaPlugin implements Listener {

    private static final long COMBAT_DURATION_MS = 15_000L; // 15 seconds

    private final Map<UUID, Long> combatExpiry = new HashMap<>();
    private final Set<UUID> combatLoggedPlayers = new HashSet<>();

    private static final Set<String> BLOCKED_COMMANDS = Set.of(
            "home", "homes", "sethome", "delhome",
            "rtp", "rtpqueue", "rtpq"
    );

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            Iterator> it = combatExpiry.entrySet().iterator();

            while (it.hasNext()) {
                Map.Entry<UUID, Long> entry = it.next();
                Player player = Bukkit.getPlayer(entry.getKey());

                if (player == null || !player.isOnline()) {
                    it.remove();
                    continue;
                }

                long remainingMs = entry.getValue() - now;
                if (remainingMs <= 0) {
                    it.remove();
                    player.sendActionBar(Component.text("You are no longer in combat.", NamedTextColor.GREEN));
                    player.sendMessage(Component.text("You are no longer in combat! You may now use /home and /rtp.", NamedTextColor.GREEN));
                } else {
                    double secondsLeft = remainingMs / 1000.0;
                    player.sendActionBar(
                            Component.text("⚔ In Combat: ", NamedTextColor.RED, TextDecoration.BOLD)
                                    .append(Component.text(String.format("%.1fs", secondsLeft), NamedTextColor.GOLD, TextDecoration.BOLD))
                                    .append(Component.text(" (Do not log out!)", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    );
                }
            }
        }, 5L, 5L);

        getLogger().info("StrudsCombat enabled! 15-second PvP combat tag & instant combat-log kill active.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerDamageByPlayer(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null || attacker.equals(victim)) {
            return; // Ignore mobs, environment, and self-damage
        }

        tagPlayer(victim);
        tagPlayer(attacker);
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player player) {
                return player;
            }
        }
        if (damager instanceof TNTPrimed tnt) {
            Entity source = tnt.getSource();
            if (source instanceof Player player) {
                return player;
            }
        }
        return null;
    }

    private void tagPlayer(Player player) {
        boolean wasAlreadyInCombat = isInCombat(player);
        combatExpiry.put(player.getUniqueId(), System.currentTimeMillis() + COMBAT_DURATION_MS);

        if (!wasAlreadyInCombat) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.8f);
            player.sendMessage(
                    Component.text("⚔ You are now in combat for ", NamedTextColor.RED)
                            .append(Component.text("15 seconds", NamedTextColor.GOLD, TextDecoration.BOLD))
                            .append(Component.text("! Logging out will kill you, and /home & /rtp are locked.", NamedTextColor.RED))
            );
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!isInCombat(player)) return;

        String raw = event.getMessage().trim();
        if (!raw.startsWith("/")) return;

        String firstWord = raw.substring(1).split("\\s+")[0].toLowerCase();
        int colonIndex = firstWord.indexOf(':');
        String baseCommand = (colonIndex != -1) ? firstWord.substring(colonIndex + 1) : firstWord;

        if (BLOCKED_COMMANDS.contains(baseCommand)) {
            event.setCancelled(true);
            double remaining = getRemainingSeconds(player);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            player.sendMessage(
                    Component.text("You cannot use /" + baseCommand + " while in combat! Wait ", NamedTextColor.RED)
                            .append(Component.text(String.format("%.1fs", remaining), NamedTextColor.GOLD, TextDecoration.BOLD))
                            .append(Component.text(".", NamedTextColor.RED))
            );
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        combatExpiry.remove(player.getUniqueId());

        // Guarantee loot drops on combat log
        if (combatLoggedPlayers.remove(player.getUniqueId())) {
            event.setKeepInventory(false);
            event.setKeepLevel(false);
            event.deathMessage(
                    Component.text("⚔ " + player.getName() + " combat logged and was slain!", NamedTextColor.RED, TextDecoration.BOLD)
            );
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (isInCombat(player)) {
            combatExpiry.remove(player.getUniqueId());
            combatLoggedPlayers.add(player.getUniqueId());

            // Strike visual lightning & kill the player immediately so all items drop
            player.getWorld().strikeLightningEffect(player.getLocation());
            player.setHealth(0.0);
        }
    }

    public boolean isInCombat(Player player) {
        Long expiry = combatExpiry.get(player.getUniqueId());
        if (expiry == null) return false;
        if (System.currentTimeMillis() >= expiry) {
            combatExpiry.remove(player.getUniqueId());
            return false;
        }
        return true;
    }

    public double getRemainingSeconds(Player player) {
        Long expiry = combatExpiry.get(player.getUniqueId());
        if (expiry == null) return 0.0;
        return Math.max(0.0, (expiry - System.currentTimeMillis()) / 1000.0);
    }
}

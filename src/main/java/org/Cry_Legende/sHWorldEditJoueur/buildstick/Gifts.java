package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Les BuildSticks offerts par l'équipe : le joueur le lit dans le chat. S'il n'est pas là, son cadeau l'attend dans gifts.yml et lui arrive un peu après sa
 * prochaine connexion, une seule fois : il quitte le fichier avant d'être donné. Fil principal.
 */
public final class Gifts implements Listener {

    private static final String FILE = "gifts.yml";
    /** Le temps que ses pages d'inventaire se chargent et que les messages d'arrivée passent (ticks). */
    private static final int AFTER_JOIN = 100;

    private record Gift(String kind, int amount, int blocks) {
        @Override
        public String toString() {
            return kind + ' ' + amount + ' ' + blocks;
        }

        static Gift read(String text) {
            String[] parts = text.trim().split(" +");
            return new Gift(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        }
    }

    private record Waiting(String name, List<Gift> gifts) {
    }

    private final SHWorldEditJoueur plugin;
    private final StickManager sticks;
    private final File file;
    private final Map<UUID, Waiting> waiting = new LinkedHashMap<>();

    public Gifts(SHWorldEditJoueur plugin, StickManager sticks) {
        this.plugin = plugin;
        this.sticks = sticks;
        file = new File(plugin.getDataFolder(), FILE);
        ConfigurationSection all = YamlConfiguration.loadConfiguration(file).getConfigurationSection("gifts");
        for (String id : all == null ? List.<String>of() : all.getKeys(false)) {
            try {
                waiting.put(UUID.fromString(id), new Waiting(all.getString(id + ".name", "?"), new ArrayList<>(all.getStringList(id + ".buildsticks").stream().map(Gift::read).toList())));
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, FILE + " : le cadeau de " + id + " est illisible, il est laissé de côté", e);
            }
        }
    }

    /** Offre des BuildSticks. Rend vrai si le joueur les a déjà, faux s'ils l'attendent. */
    public boolean give(OfflinePlayer player, String name, String kind, int amount, int blocks) {
        Gift gift = new Gift(kind, amount, blocks);
        plugin.getLogManager().logGift(name, amount, kind, blocks);
        if (player.getPlayer() instanceof Player here) {
            hand(here, List.of(gift));
            return true;
        }
        waiting.computeIfAbsent(player.getUniqueId(), id -> new Waiting(name, new ArrayList<>())).gifts.add(gift);
        save();
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!waiting.containsKey(event.getPlayer().getUniqueId())) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player player = event.getPlayer();
            // Reparti, ou mort en arrivant : ce sera pour la fois d'après
            if (!player.isConnected() || player.isDead()) {
                return;
            }
            Waiting mine = waiting.remove(player.getUniqueId());
            if (mine != null) {
                save();
                hand(player, mine.gifts);
            }
        }, AFTER_JOIN);
    }

    private void hand(Player player, List<Gift> gifts) {
        for (Gift gift : gifts) {
            if (sticks.blocks(gift.kind) == 0) {
                plugin.getLogger().warning("Cadeau de " + player.getName() + " : le BuildStick « " + gift.kind + " » n'existe plus dans buildsticks.yml, rien n'est donné (" + gift + ")");
                continue;
            }
            sticks.give(player, gift.kind, gift.amount, gift.blocks);
            Common.sendMessage(player, plugin.getConfigManager().getMessage("gift-received").replace("%amount%", String.valueOf(gift.amount)).replace("%blocks%", Common.number(gift.blocks)));
            player.playSound(player, "minecraft:entity.player.levelup", SoundCategory.PLAYERS, 0.5f, 1);
        }
    }

    /** Écrit tout de suite, à côté puis à la place : un cadeau donné ne doit pas revenir, même si le serveur s'arrête juste après. */
    private void save() {
        YamlConfiguration all = new YamlConfiguration();
        all.options().setHeader(List.of("BuildSticks offerts à des joueurs absents (/shworldeditjoueur gift). Chacun reçoit le sien à sa prochaine connexion, puis sa ligne s'en va.",
            "Écrit par le plugin : ne pas modifier ce fichier serveur allumé."));
        waiting.forEach((id, w) -> {
            all.set("gifts." + id + ".name", w.name);
            all.set("gifts." + id + ".buildsticks", w.gifts.stream().map(Gift::toString).toList());
        });
        try {
            File next = new File(file.getPath() + ".tmp");
            all.save(next);
            java.nio.file.Files.move(next.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, FILE + " n'a pas pu être écrit : les cadeaux en attente se perdraient au prochain arrêt", e);
        }
    }
}

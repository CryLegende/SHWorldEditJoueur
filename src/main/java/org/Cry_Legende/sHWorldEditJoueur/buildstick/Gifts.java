package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.socle.Ecriture;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Les BuildSticks offerts par l'équipe : le joueur le lit dans le chat. S'il n'est pas là, son cadeau l'attend dans gifts.yml et lui arrive un peu après sa
 * prochaine connexion. Il n'est donné qu'une fois sorti du fichier, et ce qui ne peut pas se donner y reste. Fil principal.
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

    private final SHWorldEditJoueur plugin;
    private final StickManager sticks;
    private final Path file;
    /** Ce que dit le fichier. Une ligne qu'on ne sait pas lire y reste, pour être corrigée. */
    private final YamlConfiguration waiting = new YamlConfiguration();

    public Gifts(SHWorldEditJoueur plugin, StickManager sticks) {
        this.plugin = plugin;
        this.sticks = sticks;
        file = plugin.getDataFolder().toPath().resolve(FILE);
        try {
            if (Files.exists(file)) {
                waiting.loadFromString(Files.readString(file));
            }
        } catch (IOException | InvalidConfigurationException e) {
            Path aside = file.resolveSibling(FILE + ".broken-" + System.currentTimeMillis());
            plugin.getLogger().log(Level.SEVERE, FILE + " est illisible : les cadeaux qui attendaient sont dans " + aside.getFileName() + ", à corriger puis à renommer " + FILE + " serveur éteint", e);
            try {
                Files.move(file, aside);
            } catch (IOException again) {
                plugin.getLogger().log(Level.SEVERE, FILE + " n'a pas pu être mis de côté", again);
            }
        }
        waiting.options().setHeader(List.of("BuildSticks offerts à des joueurs absents (/shworldeditjoueur gift). Chacun reçoit le sien à sa prochaine connexion, puis sa ligne s'en va.",
            "Écrit par le plugin : ne pas modifier ce fichier serveur allumé."));
    }

    /** Offre des BuildSticks. Rend vrai si le joueur les a déjà, faux s'ils l'attendent. */
    public boolean give(OfflinePlayer player, String name, String kind, int amount, int blocks) {
        Gift gift = new Gift(kind, amount, blocks);
        if (player.getPlayer() instanceof Player here) {
            hand(here, gift);
            return true;
        }
        String path = "gifts." + player.getUniqueId();
        List<String> all = new ArrayList<>(waiting.getStringList(path + ".buildsticks"));
        all.add(gift.toString());
        waiting.set(path + ".name", name);
        waiting.set(path + ".buildsticks", all);
        save();
        plugin.getLogManager().logGiftWaiting(name, amount, kind, blocks);
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (waiting.contains("gifts." + player.getUniqueId())) {
            // Reparti, ou mort en arrivant : ce sera pour la fois d'après
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isConnected() && !player.isDead()) {
                    deliver(player);
                }
            }, AFTER_JOIN);
        }
    }

    private void deliver(Player player) {
        UUID id = player.getUniqueId();
        String path = "gifts." + id + ".buildsticks";
        List<String> all = waiting.getStringList(path), kept = new ArrayList<>();
        List<Gift> gifts = new ArrayList<>();
        for (String line : all) {
            try {
                Gift gift = Gift.read(line);
                if (sticks.blocks(gift.kind) > 0) {
                    gifts.add(gift);
                    continue;
                }
                plugin.getLogger().warning(FILE + " : le BuildStick « " + gift.kind + " » de " + player.getName() + " n'est pas dans buildsticks.yml, son cadeau attend encore");
            } catch (RuntimeException e) {
                plugin.getLogger().warning(FILE + " : le cadeau « " + line + " » de " + player.getName() + " est mal écrit (sorte, quantité, blocs), il attend encore");
            }
            kept.add(line);
        }
        if (gifts.isEmpty()) {
            return;
        }
        waiting.set(kept.isEmpty() ? "gifts." + id : path, kept.isEmpty() ? null : kept);
        if (!save()) {
            // Encore dans le fichier : donné maintenant, il reviendrait au prochain démarrage
            waiting.set(path, all);
            return;
        }
        gifts.forEach(gift -> hand(player, gift));
        // Son inventaire ne s'enregistre que de temps en temps, et le cadeau n'est plus nulle part ailleurs
        player.saveData();
    }

    private void hand(Player player, Gift gift) {
        sticks.give(player, gift.kind, gift.amount, gift.blocks);
        plugin.getLogManager().logGift(player.getName(), gift.amount, gift.kind, gift.blocks);
        Common.sendMessage(player, plugin.getConfigManager().getMessage("gift-received").replace("%amount%", String.valueOf(gift.amount)).replace("%blocks%", Common.number(gift.blocks)));
        player.playSound(player, "minecraft:entity.player.levelup", SoundCategory.PLAYERS, 0.5f, 1);
    }

    /** Écrit tout de suite, d'un seul coup : un cadeau donné ne doit pas revenir, même si le serveur s'arrête juste après. */
    private boolean save() {
        try {
            Ecriture.ecrire(file, waiting.saveToString());
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, FILE + " n'a pas pu être écrit : les cadeaux de ce fichier attendent encore", e);
            return false;
        }
    }
}

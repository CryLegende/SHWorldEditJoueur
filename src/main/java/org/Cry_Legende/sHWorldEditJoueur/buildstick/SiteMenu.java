package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Left;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Order;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Les chantiers du joueur : ce qu'il reste à y faire, ce qui lui manque, et à combien de blocs de lui ils sont. Un clic en continue un sans y aller, deux clics droits l'effacent. */
final class SiteMenu implements InventoryHolder {

    private static final int SIZE = 45, FIRST = 10, ROW = 7, ALL = 38, BACK = 40, CLEAR = 42;
    /** Un double clic ne confirme rien : il faut avoir eu le temps de lire (ticks). */
    private static final int SURE = 6;
    /** Un jeu modifié peut envoyer des centaines de clics : un seul compte tous les tant de ticks. */
    private static final int PACE = 2;
    /** Lignes de ce qui manque, au plus. */
    private static final int LINES = 5;

    private final StickManager manager;
    private final ConfigManager config;
    private final StickSession session;
    private final Inventory inventory;
    private final List<Site> sites;
    /** Ce qu'il a demandé d'effacer, à confirmer, et quand : l'un d'eux, ou tous (CLEAR). */
    private int asked = -1, askedAt, clickedAt;
    /** Il a fait son choix : elle se ferme. */
    private boolean done;

    private SiteMenu(StickManager manager, StickSession session) {
        this.manager = manager;
        this.config = manager.config();
        this.session = session;
        sites = session.sites().all();
        inventory = manager.plugin().getServer().createInventory(this, SIZE, StickMenu.first(Message.icon(config, "stick-sites-title")));
    }

    static void open(StickManager manager, Player player, StickSession session) {
        SiteMenu menu = new SiteMenu(manager, session);
        menu.draw(player);
        Voile.montrer(player);
        player.openInventory(menu.inventory);
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    private static int slot(int i) {
        return FIRST + i % ROW + i / ROW * 9;
    }

    private void draw(Player player) {
        for (int i = 0; i < SIZE; i++) {
            boolean inside = i > 9 && i < 35 && i % 9 != 0 && i % 9 != 8;
            inventory.setItem(i, StickMenu.pane(config.getSticks(), inside));
        }
        for (int i = 0; i < sites.size() && i < StickSettings.Sites.MOST; i++) {
            draw(player, i);
        }
        if (session.sites().all().isEmpty()) {
            inventory.setItem(FIRST + ROW / 2, StickMenu.icon(config.getSticks().icon("zone"), Message.icon(config, "stick-sites-none-name"), Message.icon(config, "stick-sites-none-lore")));
        } else {
            boolean some = session.sites().reachable();
            ItemStack all = StickMenu.icon(config.getSticks().icon("all"), Message.icon(config, "stick-sites-all-name"), Message.icon(config, some ? "stick-sites-all-lore" : "stick-sites-all-elsewhere"));
            inventory.setItem(ALL, some ? all : Voile.poser(player, all, null));
            draw(player, CLEAR);
        }
        inventory.setItem(BACK, StickMenu.icon(config.getSticks().icon("back"), Message.icon(config, "stick-refill-back"), List.of()));
    }

    /** L'icône de ce chantier, ou de leur effacement à tous (CLEAR). */
    private void draw(Player player, int what) {
        if (what == CLEAR) {
            inventory.setItem(CLEAR, StickMenu.icon(config.getSticks().icon("erase"), Message.icon(config, "stick-sites-clear-name"), Message.icon(config, asked == CLEAR ? "stick-sites-clear-sure" : "stick-sites-clear-lore")));
        } else if (what >= 0 && session.sites().has(sites.get(what))) {
            inventory.setItem(slot(what), icon(player, sites.get(what), asked == what));
        }
    }

    private ItemStack icon(Player player, Site site, boolean sure) {
        Order o = site.order;
        Left left = site.left();
        Material item = o.item(), image = o.copies() ? o.model().main().getPlacementMaterial() : item != null ? item : config.getSticks().icon(o.mode().key);
        Message name = Message.icon(config, "stick-sites-" + o.mode().key + "-name").with("items", left == null ? "?" : Common.number(left.price())).with("amount", left == null ? "?" : Common.number(left.total()));
        if (item != null) {
            name.block("type", item);
        }
        boolean here = site.in(player.getWorld()), mine = session.sites().mine(site);
        List<Component> lore = new ArrayList<>(Message.icon(config, mine ? "stick-sites-lore" : here ? "stick-sites-lore-outside" : "stick-sites-lore-elsewhere").with("sizes", site.sizes())
            .with("far", here ? Common.number(Math.round(site.distance(player.getEyeLocation()))) : "").lore());
        lore.addAll(lacks(config, session.sites().lacks(site)));
        lore.addAll(Message.icon(config, sure ? "stick-sites-lore-sure" : mine ? "stick-sites-lore-end" : "stick-sites-lore-end-elsewhere").lore());
        ItemStack icon = StickMenu.icon(image == null || !image.isItem() || image.isAir() ? config.getSticks().icon("zone") : image, name, lore);
        // d'ici, il ne peut que l'effacer
        return mine ? icon : Voile.poser(player, icon, null);
    }

    /** Ce qui manque, une ligne par sorte de bloc. */
    static List<Component> lacks(ConfigManager config, Map<Material, Integer> lacks) {
        List<Component> lines = new ArrayList<>();
        lacks.entrySet().stream().limit(LINES).forEach(e -> lines.addAll(Message.icon(config, "stick-sites-lacks").with("amount", Common.number(e.getValue())).block("type", e.getKey()).lore()));
        if (lacks.size() > LINES) {
            lines.addAll(Message.icon(config, "stick-sites-lacks-more").with("amount", lacks.size() - LINES).lore());
        }
        return lines;
    }

    void click(Player player, int slot, boolean right) {
        int tick = Bukkit.getCurrentTick();
        if (done || tick - clickedAt < PACE) {
            return;
        }
        clickedAt = tick;
        if (slot == BACK) {
            manager.play(player, Cue.PAGE);
            StickMenu.open(manager, player, session, true);
            return;
        }
        if (session.sites().all().isEmpty()) {
            return;
        }
        if (slot == ALL) {
            if (session.sites().reachable()) {
                finish(player, () -> session.resume(null));
            } else {
                manager.play(player, Cue.REFUSE);
            }
        } else if (slot == CLEAR) {
            if (sure(player, CLEAR)) {
                session.sites().erase(sites);
                draw(player);
            }
        }
        for (int i = 0; i < sites.size() && i < StickSettings.Sites.MOST; i++) {
            Site site = sites.get(i);
            if (slot != slot(i) || !session.sites().has(site)) {
                continue;
            }
            if (right) {
                if (sure(player, i)) {
                    session.sites().erase(List.of(site));
                    draw(player);
                }
                return;
            } else if (session.sites().mine(site)) {
                finish(player, () -> session.resume(site));
            } else {
                manager.play(player, Cue.REFUSE);
            }
        }
    }

    /** Vrai s'il le confirme ; la première fois, son icône le lui demande. */
    private boolean sure(Player player, int what) {
        int tick = Bukkit.getCurrentTick();
        boolean again = asked == what;
        if (again && tick - askedAt < SURE) {
            return false;
        }
        int before = asked;
        asked = again ? -1 : what;
        askedAt = tick;
        manager.play(player, again ? Cue.CANCEL : Cue.CHOICE);
        if (!again) {
            draw(player, before);
            draw(player, what);
        }
        return again;
    }

    private void finish(Player player, Runnable request) {
        done = true;
        session.ask(player.getInventory().getHeldItemSlot(), request);
        manager.later(1, () -> {
            if (player.getOpenInventory().getTopInventory() == inventory) {
                player.closeInventory();
            }
        });
    }
}

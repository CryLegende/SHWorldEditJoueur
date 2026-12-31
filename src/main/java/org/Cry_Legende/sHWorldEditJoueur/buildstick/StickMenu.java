package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * La fenêtre d'un BuildStick (touche F, ou un clic qui demande un bloc tant qu'aucun n'est choisi) : ce que fait le clic droit, le bloc à poser, les chantiers, la
 * recharge, et défaire. Le joueur clique un bloc de son propre inventaire pour le choisir ; l'objet ne bouge pas. Qui a le droit de copier et de déplacer a une rangée de
 * plus.
 */
final class StickMenu implements InventoryHolder {

    /** « Défaire » est là où le jeu met la souris en ouvrant une fenêtre de cette taille : la touche F, puis un clic. */
    private static final int SIZE = 45, SET = 10, REPLACE = 11, REMOVE = 12, BLOCK = 14, SITES = 15, REFILL = 16, COPY = 19, MOVE = 20, MODELS = 21, MIRROR = 23, SAVE = 24, DROP = 25, UNDO = 40;
    /** Pendant combien de ticks « défaire » n'entend rien : le clic était parti avant que la fenêtre ne s'ouvre, ou c'est la suite de ceux qui l'ont ouverte. */
    private static final int EARLY = 4, EARLY_CLICKS = 15;
    private static final Map<Material, ItemStack> PANES = new ConcurrentHashMap<>();

    private final StickManager manager;
    private final ConfigManager config;
    private final StickSession session;
    private final Inventory inventory;
    private final boolean advanced;
    private final int undoAt;
    /** Il a fait son choix : elle se ferme, et ne sert qu'une fois. */
    private boolean asked;

    private StickMenu(StickManager manager, Player player, StickSession session, boolean clicked) {
        this.manager = manager;
        this.config = manager.config();
        this.session = session;
        advanced = manager.advanced(player);
        undoAt = Bukkit.getCurrentTick() + (clicked ? EARLY_CLICKS : EARLY);
        inventory = manager.plugin().getServer().createInventory(this, SIZE, first(Message.icon(config,
            !session.lacksBlock() ? "stick-menu-title" : Lesson.carries(manager, player) ? "stick-menu-title-none" : "stick-menu-title-empty")));
    }

    /** @param clicked un clic l'ouvre : d'autres suivent peut-être */
    static void open(StickManager manager, Player player, StickSession session, boolean clicked) {
        StickMenu menu = new StickMenu(manager, player, session, clicked);
        if (menu.draw(player)) {
            session.opened();
            Voile.montrer(player);
            player.openInventory(menu.inventory);
            // ce que le BuildStick ne pose pas se voile dans l'inventaire du joueur
            if (player.getOpenInventory().getTopInventory().getHolder(false) == menu) {
                manager.plugin().getVeil().montrer(player, manager.editor()::placeable);
            }
        }
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    private boolean draw(Player player) {
        StickItems.Stick stick = session.stick();
        if (stick == null) {
            return false;
        }
        for (int i = 0; i < SIZE; i++) {
            boolean inside = i > 9 && i < 35 && i % 9 != 0 && i % 9 != 8;
            inventory.setItem(i, pane(config.getSticks(), inside));
        }
        int sites = session.sites().all().size();
        if (sites > 0) {
            List<Component> lore = new ArrayList<>(Message.icon(config, "stick-menu-sites-lore").with("amount", sites).lore());
            lore.addAll(SiteMenu.lacks(config, session.sites().lacks()));
            lore.addAll(Message.icon(config, session.sites().reachable() ? "stick-menu-sites-end" : "stick-menu-sites-end-elsewhere").lore());
            inventory.setItem(SITES, icon(config.getSticks().icon("zone"), Message.icon(config, "stick-menu-sites-name").with("amount", sites), lore));
        }
        inventory.setItem(SET, mode(StickSession.Mode.SET));
        inventory.setItem(REPLACE, mode(StickSession.Mode.REPLACE));
        inventory.setItem(REMOVE, mode(StickSession.Mode.REMOVE));
        boolean lacks = session.lacksBlock();
        inventory.setItem(BLOCK, stick.block() == null ? icon(config.getSticks().icon("none"), "stick-menu-none", null, null, lacks) : icon(stick.block(), "stick-menu-chosen", stick.block(), null, lacks));
        boolean undoes = session.canUndo();
        ItemStack undo = icon("undo", session.undoesSite() ? "stick-menu-undo-site" : "stick-menu-undo", undoes ? "stick-menu-undo-yes" : "stick-menu-undo-no");
        inventory.setItem(UNDO, undoes ? undo : Voile.poser(player, undo.clone(), null));
        StickSettings.Refill refill = config.getSticks().refill;
        if (refill.on() && manager.money() != null) {
            inventory.setItem(REFILL, icon(config.getSticks().icon("refill"), Message.icon(config, "stick-menu-refill-name"),
                Message.icon(config, "stick-menu-refill-lore").with("price", StickSettings.Refill.text(refill.unit(player::hasPermission))).with("left", Common.number(stick.left()))));
        }
        if (advanced) {
            inventory.setItem(COPY, mode(StickSession.Mode.COPY));
            inventory.setItem(MOVE, mode(StickSession.Mode.MOVE));
            if (config.getSticks().advanced.saved() > 0) {
                inventory.setItem(MODELS, icon("models", "stick-menu-models", null));
            }
            Cargo cargo = session.cargo();
            if (cargo != null) {
                inventory.setItem(MIRROR, icon("mirror", "stick-menu-mirror", null));
                if (config.getSticks().advanced.saved() > 0) {
                    inventory.setItem(SAVE, icon("save", "stick-menu-save", null));
                }
                inventory.setItem(DROP, icon("drop", "stick-menu-drop", null));
            }
        }
        return true;
    }

    private ItemStack mode(StickSession.Mode mode) {
        boolean on = session.mode() == mode;
        // le clic gauche enlève déjà : ici, il n'y a que la zone qui attend à changer
        String choice = session.left(mode) ? session.converts() ? "stick-menu-left-zone" : "stick-menu-left" : on ? "stick-menu-on" : "stick-menu-choose";
        return icon(config.getSticks().icon(mode.key), "stick-menu-" + mode.key, null, choice, on);
    }

    private ItemStack icon(String image, String key, String choice) {
        return icon(config.getSticks().icon(image), key, null, choice, false);
    }

    /** Faite la première fois, puis gardée telle quelle : la fenêtre en prend une copie. */
    private ItemStack icon(Material material, String key, Material block, String choice, boolean shines) {
        String button = session.left(StickSession.Mode.REMOVE) ? "stick-left" : "stick-right";
        return config.getSticks().ready.computeIfAbsent(key + ' ' + block + ' ' + choice + ' ' + button + ' ' + shines, k -> {
            Message name = Message.icon(config, key + "-name"), lore = Message.icon(config, key + "-lore").with("choice", choice == null ? "" : config.getText(choice)).with("button", config.getText(button));
            if (block != null) {
                name.block("type", block);
                lore.block("type", block);
            }
            ItemStack icon = icon(material, name, lore);
            if (shines) {
                icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            }
            return icon;
        });
    }

    static ItemStack icon(Material material, Message name, Message lore) {
        return icon(material, name, lore.lore());
    }

    static ItemStack icon(Material material, Message name, List<Component> lore) {
        ItemStack icon = ItemStack.of(material);
        icon.editMeta(meta -> {
            meta.displayName(first(name));
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.values());
        });
        return Voile.net(icon);
    }

    /** La même pour toutes les cases et tous les joueurs : la fenêtre en prend une copie. */
    static ItemStack pane(StickSettings settings, boolean inside) {
        return PANES.computeIfAbsent(settings.icon(inside ? "inside" : "frame"), m -> {
            ItemStack pane = ItemStack.of(m);
            pane.editMeta(meta -> {
                meta.displayName(Component.empty());
                meta.setHideTooltip(true);
            });
            return Voile.net(pane);
        });
    }

    static Component first(Message message) {
        List<Component> lines = message.lore();
        return lines.isEmpty() ? Component.empty() : lines.getFirst();
    }

    private void click(InventoryClickEvent event, Player player) {
        if (asked) {
            return;
        }
        if (event.getClickedInventory() == player.getInventory()) {
            ItemStack item = event.getCurrentItem();
            if (item == null || item.isEmpty()) {
                return;
            }
            if (!manager.editor().placeable(item)) {
                Message.chat(config, "stick-menu-refused").send(player);
                manager.play(player, Cue.REFUSE);
                return;
            }
            Material material = item.getType();
            finish(player, () -> session.choose(material));
            return;
        }
        switch (event.getRawSlot()) {
            case SET -> finish(player, () -> session.change(StickSession.Mode.SET));
            case REPLACE -> finish(player, () -> session.change(StickSession.Mode.REPLACE));
            case REMOVE -> finish(player, () -> session.change(StickSession.Mode.REMOVE));
            case SITES -> {
                if (session.sites().all().isEmpty()) {
                    return;
                }
                if (!event.isRightClick() && session.sites().reachable()) {
                    finish(player, () -> session.resume(null));
                } else {
                    manager.play(player, Cue.PAGE);
                    SiteMenu.open(manager, player, session);
                }
            }
            case REFILL -> {
                if (config.getSticks().refill.on() && manager.money() != null) {
                    session.ask(player.getInventory().getHeldItemSlot(), () -> {
                        if (player.getOpenInventory().getTopInventory() == inventory) {
                            manager.play(player, Cue.PAGE);
                            RefillMenu.open(manager, player, session);
                        }
                    });
                }
            }
            case UNDO -> {
                if (Bukkit.getCurrentTick() < undoAt) {
                    return;
                }
                if (session.canUndo()) {
                    finish(player, session::undo);
                } else {
                    manager.play(player, Cue.REFUSE);
                }
            }
            default -> {
                if (manager.advanced(player)) {
                    advanced(event.getRawSlot(), player);
                }
            }
        }
    }

    private void advanced(int slot, Player player) {
        boolean saves = config.getSticks().advanced.saved() > 0;
        switch (slot) {
            case COPY -> finish(player, () -> session.change(StickSession.Mode.COPY));
            case MOVE -> finish(player, () -> session.change(StickSession.Mode.MOVE));
            case MODELS -> {
                if (saves) {
                    manager.play(player, Cue.PAGE);
                    ModelMenu.open(manager, player, session, inventory);
                }
            }
            case MIRROR -> {
                if (session.cargo() != null) {
                    finish(player, session::mirror);
                }
            }
            case SAVE -> {
                if (saves && session.cargo() != null) {
                    finish(player, session::save);
                }
            }
            case DROP -> {
                if (session.cargo() != null) {
                    finish(player, session::drop);
                }
            }
            default -> {
            }
        }
    }


    /** La fenêtre se ferme, et on voit tout de suite ce qu'on a demandé. */
    private void finish(Player player, Runnable request) {
        asked = true;
        session.ask(player.getInventory().getHeldItemSlot(), request);
        manager.later(1, () -> {
            if (player.getOpenInventory().getTopInventory() == inventory) {
                player.closeInventory();
            }
        });
    }

    /** Une fenêtre du BuildStick : celle-ci, la recharge, les modèles ou les chantiers. */
    static boolean ours(Inventory inventory) {
        InventoryHolder holder = inventory.getHolder(false);
        return holder instanceof StickMenu || holder instanceof RefillMenu || holder instanceof ModelMenu || holder instanceof SiteMenu;
    }

    /** L'oreille de toutes ces fenêtres. */
    static final class Clicks implements Listener {

        private final StickManager manager;

        Clicks(StickManager manager) {
            this.manager = manager;
        }

        @EventHandler(priority = EventPriority.LOW)
        public void onClick(InventoryClickEvent event) {
            Inventory top = event.getView().getTopInventory();
            if (event.getClick() == ClickType.SWAP_OFFHAND && ours(top) && event.getWhoClicked() instanceof Player player) {
                // la touche qui l'a ouverte la referme
                event.setCancelled(true);
                manager.later(1, () -> {
                    if (player.getOpenInventory().getTopInventory() == top) {
                        player.closeInventory();
                    }
                });
                return;
            }
            if (event.getView().getTopInventory().getHolder(false) instanceof StickMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() != null) {
                    menu.click(event, player);
                }
            } else if (event.getView().getTopInventory().getHolder(false) instanceof RefillMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() == event.getView().getTopInventory() && event.getClick() != ClickType.DOUBLE_CLICK) {
                    menu.click(player, event.getRawSlot());
                }
            } else if (event.getView().getTopInventory().getHolder(false) instanceof ModelMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() == event.getView().getTopInventory() && event.getClick() != ClickType.DOUBLE_CLICK) {
                    menu.click(player, event.getRawSlot(), event.isRightClick());
                }
            } else if (event.getView().getTopInventory().getHolder(false) instanceof SiteMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() == event.getView().getTopInventory() && event.getClick() != ClickType.DOUBLE_CLICK) {
                    menu.click(player, event.getRawSlot(), event.isRightClick());
                }
            }
        }

        @EventHandler(priority = EventPriority.LOW)
        public void onDrag(InventoryDragEvent event) {
            if (ours(event.getView().getTopInventory())) {
                event.setCancelled(true);
            }
        }
    }
}

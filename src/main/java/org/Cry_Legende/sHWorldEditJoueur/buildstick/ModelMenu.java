package org.Cry_Legende.sHWorldEditJoueur.buildstick;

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

import java.util.List;

/** Les modèles que le joueur a gardés. Un clic en prend un en main ; un clic droit ouvre le sien, pour le renommer ou le supprimer. */
final class ModelMenu implements InventoryHolder {

    private static final int FIRST = 10, ROW = 7, BACK = 31;
    private static final int TAKE = 11, RENAME = 13, DELETE = 15, BACK_ONE = 22;
    /** Un double clic ne confirme rien : il faut avoir eu le temps de lire (ticks). */
    private static final int SURE = 10;

    private final StickManager manager;
    private final ConfigManager config;
    private final StickSession session;
    private final Inventory inventory;
    private final List<Models.Saved> saved;
    /** Celui dont c'est la fenêtre, null : c'est la liste. */
    private final Models.Saved one;
    private boolean sure;
    /** Quand il a demandé à le supprimer. */
    private int askedAt;

    private ModelMenu(StickManager manager, StickSession session, List<Models.Saved> saved, Models.Saved one) {
        this.manager = manager;
        this.config = manager.config();
        this.session = session;
        this.saved = saved;
        this.one = one;
        inventory = manager.plugin().getServer().createInventory(this, one == null ? 36 : 27, StickMenu.first(Message.icon(config, "stick-models-title")));
        for (int i = 0; i < inventory.getSize(); i++) {
            boolean inside = i > 9 && i < inventory.getSize() - 10 && i % 9 != 0 && i % 9 != 8;
            inventory.setItem(i, StickMenu.pane(inside ? Material.GRAY_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE));
        }
    }

    /** La liste, si {@code from} est encore ouvert quand elle est lue. {@code from} null : quoi qu'il ait d'ouvert. */
    static void open(StickManager manager, Player player, StickSession session, Inventory from) {
        manager.models().list(player.getUniqueId(), saved -> {
            if (player.isOnline() && (from == null || player.getOpenInventory().getTopInventory() == from)) {
                ModelMenu menu = new ModelMenu(manager, session, saved, null);
                menu.list();
                menu.show(player);
            }
        });
    }

    private void show(Player player) {
        Voile.montrer(player);
        player.openInventory(inventory);
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    private static int slot(int i) {
        return FIRST + i % ROW + i / ROW * 9;
    }

    private void list() {
        for (int i = 0; i < saved.size() && i < StickSettings.Advanced.MOST_SAVED; i++) {
            inventory.setItem(slot(i), icon(saved.get(i), "stick-model-lore"));
        }
        if (saved.isEmpty()) {
            inventory.setItem(FIRST + ROW / 2, StickMenu.icon(config.getSticks().icon("models"), Message.icon(config, "stick-models-none-name"), Message.icon(config, "stick-models-none-lore")));
        }
        inventory.setItem(BACK, back());
    }

    private ItemStack back() {
        return StickMenu.icon(Material.PAPER, Message.icon(config, "stick-refill-back"), null);
    }

    private ItemStack icon(Models.Saved model, String lore) {
        Material icon = model.head().icon();
        return StickMenu.icon(icon == null || !icon.isItem() ? config.getSticks().icon("models") : icon, Message.icon(config, "stick-model-title").with("name", model.head().name()),
            Message.icon(config, lore).with("sizes", model.head().sizes()).with("amount", Common.number(model.head().size())));
    }

    private void one() {
        inventory.setItem(TAKE, icon(one, "stick-model-take-lore"));
        inventory.setItem(RENAME, StickMenu.icon(Material.NAME_TAG, Message.icon(config, "stick-model-rename-name"), Message.icon(config, "stick-model-rename-lore")));
        inventory.setItem(DELETE, StickMenu.icon(Material.LAVA_BUCKET, Message.icon(config, "stick-model-delete-name"), Message.icon(config, sure ? "stick-model-delete-sure" : "stick-model-delete-lore")));
        inventory.setItem(BACK_ONE, back());
    }

    void click(Player player, int slot, boolean right) {
        if (one != null) {
            clickOne(player, slot);
            return;
        }
        if (slot == BACK) {
            page(player);
            StickMenu.open(manager, player, session);
            return;
        }
        for (int i = 0; i < saved.size(); i++) {
            if (slot == slot(i)) {
                if (right) {
                    page(player);
                    ModelMenu menu = new ModelMenu(manager, session, saved, saved.get(i));
                    menu.one();
                    menu.show(player);
                } else {
                    take(player, saved.get(i));
                }
                return;
            }
        }
    }

    private void clickOne(Player player, int slot) {
        switch (slot) {
            case TAKE -> take(player, one);
            case RENAME -> {
                if (!manager.names().ask(player, one.head().name(), name -> manager.models().rename(player.getUniqueId(), one.id(), name, () -> open(manager, player, session, null)))) {
                    Message.chat(config, "stick-model-old").send(player);
                    no(player);
                }
            }
            case DELETE -> {
                int tick = Bukkit.getCurrentTick();
                if (sure && tick - askedAt >= SURE) {
                    player.playSound(player, "minecraft:ui.button.click", 0.25f, 0.8f);
                    manager.models().delete(player.getUniqueId(), one.id(), () -> open(manager, player, session, inventory));
                } else if (!sure) {
                    sure = true;
                    askedAt = tick;
                    one();
                    player.playSound(player, "minecraft:ui.button.click", 0.25f, 1);
                }
            }
            case BACK_ONE -> {
                page(player);
                open(manager, player, session, inventory);
            }
            default -> {
            }
        }
    }

    private void take(Player player, Models.Saved model) {
        manager.models().read(player.getUniqueId(), model.id(), read -> {
            if (player.getOpenInventory().getTopInventory() != inventory) {
                return;
            }
            if (read == null || read.size() == 0) {
                Message.chat(config, "stick-model-failed").send(player);
                no(player);
                return;
            }
            session.ask(player.getInventory().getHeldItemSlot(), () -> session.take(read));
            manager.later(1, () -> {
                if (player.getOpenInventory().getTopInventory() == inventory) {
                    player.closeInventory();
                }
            });
        });
    }

    private static void page(Player player) {
        player.playSound(player, "minecraft:item.book.page_turn", 0.8f, 1);
    }

    private static void no(Player player) {
        player.playSound(player, "minecraft:entity.villager.no", 0.6f, 1);
    }
}

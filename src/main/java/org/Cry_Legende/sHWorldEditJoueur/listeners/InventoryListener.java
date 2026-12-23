package org.Cry_Legende.sHWorldEditJoueur.listeners;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionData;
import org.Cry_Legende.sHWorldEditJoueur.menu.PlaceMenu;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Écoute les interactions des joueurs avec leur inventaire.
 * Gère spécifiquement la sélection de bloc pour la commande /place : dans la fenêtre de /place, ou dans l'inventaire
 * seul quand elle est fermée.
 */
public class InventoryListener implements Listener {

    private final SHWorldEditJoueur plugin;

    public InventoryListener(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInventoryClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        PlaceMenu menu = top.getHolder(false) instanceof PlaceMenu open ? open : null;
        // Chaque clic d'inventaire du serveur passe ici : personne n'attend, rien à faire
        if (menu == null && !plugin.getActionManager().hasAnyPendingAction()) {
            return;
        }
        // 1. S'assurer que le cliqueur est un joueur
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getWhoClicked();

        // Un autre plugin a déjà répondu à ce clic (sélecteur des pages d'inventaire, qui change de page)
        boolean handled = event.isCancelled();
        if (menu != null) {
            // Rien ne bouge tant que la fenêtre est ouverte, ni dans la fenêtre ni dessous
            event.setCancelled(true);
            if (event.getClickedInventory() == top) {
                menu.click(player, event.getSlot());
                return;
            }
        }

        // 2. Vérifier si le joueur a une action en attente
        ActionData action = plugin.getActionManager().getPendingAction(player);
        if (action == null) {
            return;
        }

        // 3. S'assurer que l'action est bien une action de PLACEMENT
        if (action.getType() != ActionData.ActionType.PLACE) {
            return;
        }

        // 4. S'assurer que le clic a lieu dans l'inventaire du joueur (et non un autre GUI)
        // et qu'un item a bien été cliqué.
        if (event.getClickedInventory() != player.getInventory() || event.getCurrentItem() == null) {
            return;
        }

        // Empêche le joueur de bouger l'item dans son inventaire. Le clic est juste une "information".
        event.setCancelled(true);

        ItemStack clickedItem = event.getCurrentItem();
        if (clickedItem.isEmpty()) {
            return;
        }
        ConfigManager config = plugin.getConfigManager();

        // 5. Vérifier que l'objet cliqué peut être posé (bloc ordinaire, autorisé, d'un seul bloc de haut).
        // Refusé : l'action reste en attente, le joueur peut cliquer un autre objet.
        String refusal = plugin.getWorldEditManager().placeRefusal(clickedItem);
        if (refusal != null && handled) {
            return;
        }
        // Un remplacement demande d'abord le bloc à enlever, choisi dans la fenêtre, et un autre bloc à mettre
        if (refusal == null && action.isReplacing()) {
            refusal = action.getReplaced() == null ? "replace-choose-first"
                : action.getReplaced() == clickedItem.getType() ? "replace-same-block" : null;
        }
        if (refusal != null) {
            Message.chat(config, refusal).block("type", clickedItem.getType()).send(player);
            config.playRefusalSound(player);
            return;
        }

        // L'action est confirmée, on retire le joueur de la liste d'attente.
        // On récupère les données de l'action en même temps.
        ActionData confirmedAction = plugin.getActionManager().confirmAndGetAction(player);

        // Il est possible que l'action ait expiré entre le get et la confirmation, donc on vérifie.
        if (confirmedAction == null) {
            return;
        }

        // L'objet cliqué est l'objet vivant de l'inventaire : la suite travaille sur une copie.
        ItemStack chosen = clickedItem.asOne();

        // On ferme l'inventaire pour une meilleure expérience utilisateur.
        player.closeInventory();

        // On délègue l'opération de placement au manager WorldEdit en lui passant toutes les infos nécessaires.
        plugin.getWorldEditManager().executePlace(player, confirmedAction, chosen);
    }

    /** Glisser un objet dans la fenêtre de /place ou dessous : rien ne bouge. */
    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof PlaceMenu) {
            event.setCancelled(true);
        }
    }

    /**
     * Fenêtre de /place fermée sans clic sur un bloc. Page des formes : la pose reste en attente, le joueur peut encore
     * cliquer un bloc dans son inventaire pendant le délai de la config. Page de remplacement : annulé, un remplacement ne
     * se lance que depuis la fenêtre.
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder(false) instanceof PlaceMenu menu) || !(event.getPlayer() instanceof Player player)) {
            return;
        }
        ActionData action = menu.getAction();
        if (plugin.getActionManager().getPendingAction(player) != action) {
            return;
        }
        // OPEN_NEW : l'autre page de la fenêtre, ou le menu des pages d'inventaire
        if (action.isReplacing() && event.getReason() != InventoryCloseEvent.Reason.OPEN_NEW) {
            plugin.getActionManager().cancelAction(player, true);
        } else {
            plugin.getActionManager().restartExpiration(player, action);
        }
    }
}

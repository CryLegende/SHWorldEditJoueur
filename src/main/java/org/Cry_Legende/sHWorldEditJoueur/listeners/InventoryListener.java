package org.Cry_Legende.sHWorldEditJoueur.listeners;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionData;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Écoute les interactions des joueurs avec leur inventaire.
 * Gère spécifiquement la sélection de bloc pour la commande /place.
 */
public class InventoryListener implements Listener {

    private final SHWorldEditJoueur plugin;

    public InventoryListener(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onInventoryClick(InventoryClickEvent event) {
        // Chaque clic d'inventaire du serveur passe ici : personne n'attend, rien à faire
        if (!plugin.getActionManager().hasAnyPendingAction()) {
            return;
        }
        // 1. S'assurer que le cliqueur est un joueur
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getWhoClicked();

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

        // 5. Vérifier que l'objet cliqué peut être posé (bloc ordinaire, autorisé, d'un seul bloc de haut).
        // Refusé : l'action reste en attente, le joueur peut cliquer un autre objet.
        String refusal = plugin.getWorldEditManager().placeRefusal(clickedItem);
        if (refusal != null) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage(refusal)
                .replace("%type%", clickedItem.getType().toString().toLowerCase(java.util.Locale.ROOT).replace("_", " ")));
            return;
        }

        // L'action est confirmée, on retire le joueur de la liste d'attente.
        // On récupère les données de l'action en même temps.
        ActionData confirmedAction = plugin.getActionManager().confirmAndGetAction(player);

        // Il est possible que l'action ait expiré entre le get et la confirmation, donc on vérifie.
        if (confirmedAction == null) {
            return;
        }

        // On ferme l'inventaire pour une meilleure expérience utilisateur.
        player.closeInventory();

        // On délègue l'opération de placement au manager WorldEdit en lui passant toutes les infos nécessaires.
        plugin.getWorldEditManager().executePlace(player, confirmedAction.getRegion(), clickedItem, confirmedAction.getIsland());
    }
}
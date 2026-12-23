package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import com.sk89q.worldedit.regions.Region;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.menu.PlaceMenu;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Shape;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Gère les actions en attente des joueurs (placement ou coupe).
 * Cette classe maintient un état temporaire pour chaque joueur ayant initié une commande
 * et gère l'expiration de ces actions.
 */
public class ActionManager {

    private final SHWorldEditJoueur plugin;
    // UUID d'un joueur -> son action en cours. Concurrente : la commande, le clic dans l'inventaire, la déconnexion et
    // l'expiration ne tournent pas toujours sur le même thread.
    private final Map<UUID, ActionData> pendingActions = new ConcurrentHashMap<>();
    // UUID d'un joueur -> sa dernière pose incomplète, que le bouton [Continuer] reprend. Perdue à la déconnexion.
    private final Map<UUID, Resume> resumes = new ConcurrentHashMap<>();
    private final AtomicInteger resumeIds = new AtomicInteger();

    /**
     * Une pose (ou un remplacement) arrêtée avant la fin de la zone.
     *
     * @param id       numéro porté par le bouton : un ancien bouton du chat ne reprend pas une autre pose
     * @param replaced objet du bloc à remplacer, null pour une pose
     * @param item     bloc à poser
     */
    public record Resume(int id, Region region, Shape shape, Material replaced, ItemStack item, Island island) {
    }

    public ActionManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    /**
     * Démarre une nouvelle action pour un joueur (place ou cut).
     *
     * @param player Le joueur qui commence l'action.
     * @param region La sélection WorldEdit au moment où la commande est lancée.
     * @param type   Le type d'action (PLACE ou CUT).
     * @param island L'île sur laquelle l'action a lieu.
     * @return L'action mise en attente.
     */
    public ActionData startAction(Player player, Region region, ActionData.ActionType type, Island island) {
        // Annule toute action précédente pour ce joueur pour éviter les conflits.
        cancelAction(player, false);

        // Crée un nouvel objet pour stocker les données de l'action.
        ActionData data = new ActionData(player, region, type, island);

        // Ajoute l'action à la liste des actions en attente.
        pendingActions.put(player.getUniqueId(), data);
        restartExpiration(player, data);
        return data;
    }

    /**
     * (Re)lance le délai de la config après lequel l'action est annulée toute seule. Tant que la fenêtre de /place est
     * ouverte le joueur choisit encore : le délai repart.
     */
    public void restartExpiration(Player player, ActionData data) {
        long expirationDelay = plugin.getConfigManager().getCancelTime() * 20L; // Convertir les secondes en ticks

        // La tâche précédente est annulée par setExpirationTask.
        data.setExpirationTask(plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            // On vérifie si l'action est toujours en attente avant de l'annuler.
            // Le joueur a peut-être déjà confirmé ou annulé manuellement.
            if (pendingActions.get(player.getUniqueId()) != data) {
                return;
            }
            if (PlaceMenu.isOpen(player, data)) {
                restartExpiration(player, data);
                return;
            }
            cancelAction(player, true); // true pour notifier le joueur de l'expiration.
        }, expirationDelay));
    }

    /**
     * Annule l'action en cours pour un joueur.
     *
     * @param player Le joueur dont l'action doit être annulée.
     * @param notify true pour envoyer un message de confirmation d'annulation au joueur.
     */
    public void cancelAction(Player player, boolean notify) {
        ActionData data = pendingActions.remove(player.getUniqueId());
        if (data != null) {
            // Il est crucial d'annuler la tâche d'expiration pour éviter qu'elle ne s'exécute inutilement.
            data.cancelExpiration();
            if (notify) {
                Common.sendMessage(player, plugin.getConfigManager().getMessage("action-cancelled"));
            }
        }
    }

    /**
     * Récupère l'action en attente pour un joueur.
     *
     * @param player Le joueur.
     * @return L'objet ActionData contenant les informations de l'action, ou null si aucune action n'est en attente.
     */
    public ActionData getPendingAction(Player player) {
        return pendingActions.get(player.getUniqueId());
    }

    /**
     * Confirme et termine une action en attente, et retourne ses données.
     * Appelée lorsque le joueur a validé l'étape suivante (clic sur un item, ou commande de confirmation).
     *
     * @param player Le joueur qui confirme l'action.
     * @return L'objet ActionData de l'action qui vient d'être confirmée, ou null si aucune action n'était en attente.
     */
    public ActionData confirmAndGetAction(Player player) {
        ActionData data = pendingActions.remove(player.getUniqueId());
        if (data != null) {
            // L'action est terminée, on annule donc la tâche d'expiration.
            data.cancelExpiration();
        }
        return data;
    }

    /**
     * Vérifie si un joueur a une action en attente.
     *
     * @param player Le joueur à vérifier.
     * @return true si le joueur a une action en attente.
     */
    public boolean hasPendingAction(Player player) {
        return pendingActions.containsKey(player.getUniqueId());
    }

    /**
     * @return true si au moins un joueur a une action en attente (la plupart du temps non : sert à écarter vite les
     * clics d'inventaire de tous les autres joueurs).
     */
    public boolean hasAnyPendingAction() {
        return !pendingActions.isEmpty();
    }

    /**
     * Retient une pose incomplète du joueur, à la place de la précédente.
     *
     * @return Son numéro, à mettre dans le bouton [Continuer].
     */
    public int rememberResume(Player player, Region region, Shape shape, Material replaced, ItemStack item, Island island) {
        Resume resume = new Resume(resumeIds.incrementAndGet(), region, shape, replaced, item, island);
        resumes.put(player.getUniqueId(), resume);
        return resume.id();
    }

    /**
     * @param id Numéro du bouton cliqué, 0 pour la dernière (commande tapée sans numéro).
     * @return La pose incomplète à reprendre, ou null si ce n'est plus celle-là.
     */
    public Resume getResume(Player player, int id) {
        Resume resume = resumes.get(player.getUniqueId());
        return resume == null || (id != 0 && resume.id() != id) ? null : resume;
    }

    /**
     * Oublie la pose incomplète du joueur : elle est finie, défaite, ou il est parti.
     */
    public void forgetResume(Player player) {
        resumes.remove(player.getUniqueId());
    }
}

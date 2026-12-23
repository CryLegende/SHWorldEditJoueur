package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import com.sk89q.worldedit.regions.Region;
import org.Cry_Legende.sHWorldEditJoueur.utils.Shape;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Représente les données d'une action en attente (place ou cut) initiée par un joueur.
 * Cet objet est temporaire et est détruit une fois l'action complétée, annulée ou expirée.
 */
public class ActionData {

    /**
     * Énumération pour distinguer les types d'actions possibles.
     */
    public enum ActionType {
        PLACE,
        CUT
    }

    private final Player player;
    private final Region region;
    private final ActionType type;
    private final Island island;
    private volatile BukkitTask expirationTask;
    // Choix faits dans la fenêtre de /place
    private volatile Shape shape = Shape.FULL;
    private volatile boolean replacing;
    private volatile Material replaced;

    /**
     * Construit une nouvelle instance de données d'action.
     *
     * @param player Le joueur qui a initié l'action.
     * @param region La sélection WorldEdit du joueur au moment de la commande.
     * @param type   Le type d'action (PLACE ou CUT).
     * @param island L'île sur laquelle l'action est effectuée.
     */
    public ActionData(Player player, Region region, ActionType type, Island island) {
        this.player = player;
        // Copie de la sélection : l'objet de WorldEdit est modifié en place quand le joueur reclique avec la hache
        // pendant le délai de confirmation, ce qui permettrait de viser une zone hors de l'île.
        this.region = region != null ? region.clone() : null;
        this.type = type;
        this.island = island;
    }

    /**
     * @return Le joueur associé à cette action.
     */
    public Player getPlayer() {
        return player;
    }

    /**
     * @return La région de la sélection WorldEdit.
     */
    public Region getRegion() {
        return region;
    }

    /**
     * @return Le type de l'action en cours.
     */
    public ActionType getType() {
        return type;
    }

    /**
     * @return L'île concernée par l'action.
     */
    public Island getIsland() {
        return island;
    }

    /**
     * @return La forme de la pose dans la sélection (toute la zone si le joueur n'a rien choisi).
     */
    public Shape getShape() {
        return shape;
    }

    /**
     * Choisit la forme d'une pose : l'action n'est plus un remplacement.
     */
    public void setShape(Shape shape) {
        this.shape = shape;
        this.replacing = false;
        this.replaced = null;
    }

    /**
     * @return true si l'action remplace un bloc de la sélection au lieu de remplir ses emplacements libres.
     */
    public boolean isReplacing() {
        return replacing;
    }

    /**
     * @return L'objet du bloc à remplacer, ou null tant que le joueur ne l'a pas choisi.
     */
    public Material getReplaced() {
        return replaced;
    }

    /**
     * L'action devient un remplacement.
     *
     * @param block L'objet du bloc à remplacer, null tant qu'il n'est pas choisi.
     */
    public void setReplaced(Material block) {
        this.replacing = true;
        this.replaced = block;
    }

    /**
     * Stocke la tâche responsable de l'annulation automatique de cette action après un certain temps.
     * Si une tâche d'expiration existait déjà, elle est annulée et remplacée.
     *
     * @param expirationTask La tâche planifiée par le BukkitScheduler.
     */
    public void setExpirationTask(BukkitTask expirationTask) {
        if (this.expirationTask != null && !this.expirationTask.isCancelled()) {
            this.expirationTask.cancel();
        }
        this.expirationTask = expirationTask;
    }

    /**
     * Annule la tâche d'expiration.
     * Doit être appelée lorsque l'action est confirmée ou annulée manuellement
     * pour empêcher l'exécution de l'annulation automatique.
     */
    public void cancelExpiration() {
        if (this.expirationTask != null && !this.expirationTask.isCancelled()) {
            this.expirationTask.cancel();
            this.expirationTask = null;
        }
    }
}

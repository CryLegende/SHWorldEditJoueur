package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.utils.ActionLog;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Écrit les actions du plugin dans le fichier « actions » de SHLogs.
 */
public class LogManager {

    private static final String LOG_FILE = "actions";

    private final SHWorldEditJoueur plugin;

    public LogManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    /**
     * Enregistre une action de placement (/place) dans les journaux.
     *
     * @param player Le joueur qui a effectué l'action.
     * @param amount La quantité de blocs placés.
     * @param type   Le type de bloc.
     * @param cost   Le coût total de l'opération.
     */
    public void logPlace(Player player, int amount, Material type, double cost) {
        String formattedCost = plugin.getVaultHook().format(cost);
        String message = String.format("%s a placé %d bloc(s) de %s pour %s.",
            player.getName(),
            amount,
            type.toString().toLowerCase(),
            formattedCost
        );
        log(message);
    }

    /**
     * Enregistre une action de coupe (/cut) dans les journaux avec la liste des items.
     *
     * @param player Le joueur qui a effectué l'action.
     * @param amount La quantité de blocs coupés.
     * @param cost   Le coût total de l'opération.
     * @param items  La liste formatée des items récupérés.
     */
    public void logCut(Player player, int amount, double cost, String items) {
        String formattedCost = plugin.getVaultHook().format(cost);
        String message = String.format("%s a coupé %d bloc(s) pour %s. Items récupérés: [%s]",
            player.getName(),
            amount,
            formattedCost,
            items
        );
        log(message);
    }

    /**
     * Enregistre un remplacement (/place, « Remplacer un bloc ») dans les journaux.
     *
     * @param player Le joueur qui a effectué l'action.
     * @param amount La quantité de blocs remplacés.
     * @param from   Le bloc enlevé (son objet).
     * @param to     Le bloc posé.
     * @param cost   Le coût total de l'opération.
     * @param items  La liste formatée des items récupérés.
     */
    public void logReplace(Player player, int amount, Material from, Material to, double cost, String items) {
        log(String.format("%s a remplacé %d bloc(s) de %s par %s pour %s. Items récupérés: [%s]",
            player.getName(),
            amount,
            from.toString().toLowerCase(),
            to.toString().toLowerCase(),
            plugin.getVaultHook().format(cost),
            items
        ));
    }

    /**
     * Enregistre un /place défait dans les journaux.
     *
     * @param player Le joueur qui a effectué l'action.
     * @param amount La quantité de blocs rendus.
     * @param placed La quantité de blocs que la pose avait mis.
     * @param type   Le type de bloc.
     * @param refund L'argent rendu.
     */
    public void logUndo(Player player, int amount, int placed, Material type, double refund) {
        log(String.format("%s a défait son /place : %d bloc(s) sur %d de %s et %s rendus.",
            player.getName(),
            amount,
            placed,
            type.toString().toLowerCase(),
            plugin.getVaultHook().format(refund)
        ));
    }

    /** Enregistre des BuildSticks réunis en un seul. */
    public void logStickMerge(Player player, int count, String kind, int left) {
        log(String.format("%s a réuni %d BuildSticks en un seul %s : %d bloc(s) restant(s).", player.getName(), count, kind, left));
    }

    /**
     * Enregistre une action de l'API (BuildStick), sans prix.
     *
     * @param player   Le joueur qui a effectué l'action.
     * @param done     L'action et ses blocs.
     * @param replaced Parmi eux, la quantité de blocs posés à la place d'un autre.
     * @param items    La liste formatée des items récupérés, vide pour une pose.
     */
    public void logZone(Player player, ZoneManager.Done done, int replaced, String items) {
        int amount = done.cells().size;
        log(switch (done.action()) {
            case PLACE -> String.format("%s a placé %d bloc(s) de %s au BuildStick, avec %d objet(s).",
                player.getName(), amount, name(done.template()), amount * done.perBlock());
            case REPLACE -> String.format("%s a remplacé %d bloc(s) de %s par %s au BuildStick, avec %d objet(s). Items récupérés: [%s]",
                player.getName(), amount, name(done.replaced()), name(done.template()), amount * done.perBlock(), items);
            case REMOVE -> String.format("%s a coupé %d bloc(s) au BuildStick. Items récupérés: [%s]",
                player.getName(), amount, items);
            case SET -> String.format("%s a posé %d bloc(s) de %s au BuildStick, dont %d à la place d'autres blocs, avec %d objet(s). Items récupérés: [%s]",
                player.getName(), amount, name(done.template()), replaced, amount * done.perBlock(), items);
        });
    }

    /**
     * Enregistre une action de l'API (BuildStick) défaite.
     *
     * @param player Le joueur qui a effectué l'action.
     * @param done   L'action et ses blocs.
     * @param amount La quantité de blocs revenus comme avant.
     * @param taken  La liste formatée des items repris au joueur.
     * @param given  La liste formatée des items qui lui sont rendus.
     */
    public void logZoneUndo(Player player, ZoneManager.Done done, int amount, String taken, String given) {
        log(String.format("%s a défait %s au BuildStick : %d bloc(s) sur %d. Items repris: [%s], rendus: [%s]",
            player.getName(),
            switch (done.action()) {
                case PLACE, SET -> "sa pose de " + name(done.template());
                case REPLACE -> "son remplacement de " + name(done.replaced()) + " par " + name(done.template());
                case REMOVE -> "sa coupe";
            },
            amount,
            done.cells().size,
            taken,
            given
        ));
    }

    private static String name(ItemStack item) {
        return name(item.getType());
    }

    private static String name(Material type) {
        return type.toString().toLowerCase();
    }

    private void log(String message) {
        ActionLog.write(plugin, LOG_FILE, message);
    }
}

package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.utils.ActionLog;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Écrit ce que font les BuildSticks dans le fichier « actions » de SHLogs. */
public final class LogManager {

    private static final String LOG_FILE = "actions";

    private final SHWorldEditJoueur plugin;

    public LogManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    /**
     * Des blocs posés ou enlevés.
     *
     * @param replaced parmi eux, ceux posés à la place d'un autre
     * @param type     le bloc posé, null s'ils ont été enlevés
     * @param items    les objets rendus par les blocs enlevés
     */
    void logChange(Player player, ZoneEditor.Action action, int amount, int replaced, Material type, String items) {
        log(action == ZoneEditor.Action.REMOVE
            ? String.format("%s a enlevé %d bloc(s) au BuildStick. Items récupérés: [%s]", player.getName(), amount, items)
            : String.format("%s a posé %d bloc(s) de %s au BuildStick, dont %d à la place d'autres blocs. Items récupérés: [%s]", player.getName(), amount, name(type), replaced, items));
    }

    /**
     * Une action défaite.
     *
     * @param did    ce qu'il avait fait de ces blocs : posé, enlevé, copié, déplacé
     * @param amount blocs revenus comme avant, sur {@code all}
     * @param taken  les objets repris au joueur, {@code given} : ceux qui lui sont rendus
     */
    void logUndo(Player player, String did, int amount, int all, String taken, String given) {
        log(String.format("%s a défait au BuildStick ce qu'il avait %s : %d bloc(s) sur %d. Items repris: [%s], rendus: [%s]", player.getName(), did, amount, all, taken, given));
    }

    /**
     * Un modèle posé.
     *
     * @param from d'où viennent ses blocs s'ils ont été déplacés, null s'il a été copié ; {@code to} : où est maintenant son coin
     * @param paid les objets pris au joueur
     */
    void logPaste(Player player, int[] from, int[] to, int amount, String paid) {
        log(from == null
            ? String.format("%s a copié %d bloc(s) au BuildStick en %d %d %d. Items pris: [%s]", player.getName(), amount, to[0], to[1], to[2], paid)
            : String.format("%s a déplacé %d bloc(s) au BuildStick de %d %d %d à %d %d %d.", player.getName(), amount, from[0], from[1], from[2], to[0], to[1], to[2]));
    }

    /** Des BuildSticks offerts par l'équipe : il les a. */
    public void logGift(String player, int amount, String kind, int blocks) {
        log(String.format("%s a reçu en cadeau %d × %s (%d blocs).", player, amount, kind, blocks));
    }

    /** Il n'est pas là : ils l'attendent. */
    public void logGiftWaiting(String player, int amount, String kind, int blocks) {
        log(String.format("Cadeau pour %s à sa prochaine connexion : %d × %s (%d blocs).", player, amount, kind, blocks));
    }

    /** Un BuildStick rechargé contre des SHCoins. */
    public void logRefill(Player player, int blocks, double price, int left) {
        log(String.format("%s a rechargé son BuildStick de %d blocs pour %.0f SHCoins : %d bloc(s) restant(s).", player.getName(), blocks, price, left));
    }

    /** Des BuildSticks réunis en un seul. */
    public void logStickMerge(Player player, int count, String kind, int left) {
        log(String.format("%s a réuni %d BuildSticks en un seul %s : %d bloc(s) restant(s).", player.getName(), count, kind, left));
    }

    private static String name(Material type) {
        return type.name().toLowerCase(java.util.Locale.ROOT);
    }

    private void log(String message) {
        ActionLog.write(plugin, LOG_FILE, message);
    }
}

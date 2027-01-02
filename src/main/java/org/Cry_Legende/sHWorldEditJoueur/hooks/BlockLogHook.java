package org.Cry_Legende.sHWorldEditJoueur.hooks;

import org.Cry_Legende.sHBlockLogs.api.Changements;
import org.Cry_Legende.sHBlockLogs.api.Journal;
import org.Cry_Legende.sHBlockLogs.api.Moyen;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

/**
 * SHBlockLogs (facultatif) note chaque bloc changé au nom du joueur, comme fait avec un outil de construction : l'équipe les voit en inspectant et sait les
 * remettre comme avant. De n'importe quel fil, et rien n'attend la base.
 */
public final class BlockLogHook {

    /** Des blocs changés ensemble : quand, et pour chacun sa place, ce qu'il y avait, ce qu'il y a. */
    public interface Changes {
        int size();

        /** L'heure du changement : il ne s'écrit parfois que plus tard. */
        long at();

        int x(int i);

        int y(int i);

        int z(int i);

        Kind before(int i);

        Kind after(int i);
    }

    public static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("SHBlockLogs");
    }

    /** À n'appeler que si {@link #present}. Tout fil. */
    public static void record(Player player, World world, Changes changes) {
        Link.record(player, world, changes);
    }

    private BlockLogHook() {
    }

    /** Seul endroit qui nomme les classes de SHBlockLogs : chargé au premier appel, donc jamais sans lui. */
    private static final class Link {

        static void record(Player player, World world, Changes changes) {
            Journal log = Journal.service();
            if (log != null) {
                log.construction(player.getUniqueId(), player.getName(), world.getName(), Moyen.OUTIL, changes.at(), new Changements() {
                    @Override
                    public int taille() {
                        return changes.size();
                    }

                    @Override
                    public int x(int i) {
                        return changes.x(i);
                    }

                    @Override
                    public int y(int i) {
                        return changes.y(i);
                    }

                    @Override
                    public int z(int i) {
                        return changes.z(i);
                    }

                    @Override
                    public BlockData avant(int i) {
                        return changes.before(i).data;
                    }

                    @Override
                    public BlockData apres(int i) {
                        return changes.after(i).data;
                    }
                });
            }
        }
    }
}

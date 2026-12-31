package org.Cry_Legende.sHWorldEditJoueur.api;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Un plugin qui garde quelque chose à l'endroit d'un bloc (le niveau d'un générateur, les améliorations d'une druse) et qui sait le faire suivre quand un BuildStick
 * déplace une construction. Ses blocs partent alors avec les autres. Sans lui, un bloc marqué ({@code protected-metadata} de config.yml) reste où il est. Dans les
 * deux cas, un BuildStick ne l'enlève pas, ne le remplace pas et ne le copie pas.
 *
 * <p>À inscrire dans le ServicesManager de Bukkit ; il en sort de lui-même quand son plugin s'arrête. Tout est appelé sur le fil du serveur.
 *
 * <pre>getServer().getServicesManager().register(BlockKeeper.class, new MonLien(), this, ServicePriority.Normal);</pre>
 */
public interface BlockKeeper {

    /** Un de ses blocs, de sa place d'avant à celle d'après. */
    record Move(int x, int y, int z, int toX, int toY, int toZ) {
    }

    /**
     * Ses blocs dans cette boîte que ce joueur a le droit d'emporter, même ceux dont la case est vide pour l'instant. Le déplacement se prépare en quelques ticks : un
     * bloc qui change de lui-même (celui d'un générateur) s'arrête une demi-seconde, sinon tout serait à relire.
     */
    @NotNull Collection<Block> within(@NotNull Player player, @NotNull World world, @NotNull BoundingBox box);

    /**
     * Ses blocs viennent de changer de place, leur état avec eux : ce qu'il garde doit les suivre tout de suite. Une même case peut être quittée par l'un et prise par
     * un autre : toutes se libèrent avant qu'une seule se remplisse. Défaire le déplacement l'appelle de nouveau, dans l'autre sens.
     */
    void moved(@NotNull Player player, @NotNull World world, @NotNull List<Move> moves);

    /** Parmi les {@code blocs-avec-donnees} de config.yml, ceux dont il répond : ceux que {@link #within} ne donne pas n'ont rien de plus que les autres. */
    default @NotNull Set<Material> answersFor() {
        return Set.of();
    }
}

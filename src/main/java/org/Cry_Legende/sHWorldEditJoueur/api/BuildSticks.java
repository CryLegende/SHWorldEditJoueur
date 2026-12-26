package org.Cry_Legende.sHWorldEditJoueur.api;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Reconnaître un BuildStick, pour un plugin qui le montre autrement. Ce qu'un joueur en fait s'écoute avec {@link PlayerBuildStickEvent}.
 *
 * <p>Dans le ServicesManager de Bukkit tant que les BuildSticks marchent. À relire à chaque usage plutôt qu'à garder. Tout est sûr depuis n'importe quel fil.
 *
 * <pre>BuildSticks sticks = Bukkit.getServicesManager().load(BuildSticks.class);</pre>
 */
public interface BuildSticks {

    /**
     * Un BuildStick lu dans un objet.
     *
     * @param id   sa sorte dans buildsticks.yml
     * @param left les blocs qui lui restent
     * @param most  ce qu'il en avait au plus haut
     * @param block le bloc choisi, null : aucun encore
     */
    record Stick(@NotNull String id, int left, int most, @Nullable Material block) {
    }

    /**
     * Ce que ferait maintenant le BuildStick qu'un joueur a en main.
     *
     * @param block    le bloc choisi, null : aucun encore, ou il n'a plus de quoi en changer
     * @param removes  il enlève des blocs au lieu d'en poser
     * @param replaces il met son bloc à la place d'autres
     */
    record Work(@Nullable Material block, boolean removes, boolean replaces) {
    }

    /** Null si cet objet n'est pas un BuildStick. Assez court pour être demandé à chaque instant. */
    @Nullable Stick read(@Nullable ItemStack item);

    /** L'objet du jeu dont ils sont tous faits : tout autre n'en est pas un. */
    @NotNull Material type();

    /** Null si ce joueur n'a pas de BuildStick en main. */
    @Nullable Work work(@NotNull Player player);
}

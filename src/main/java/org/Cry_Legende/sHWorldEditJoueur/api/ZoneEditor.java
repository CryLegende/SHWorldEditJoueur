package org.Cry_Legende.sHWorldEditJoueur.api;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Poser, remplacer ou enlever les blocs d'une zone au nom d'un joueur, sans prix : pour un outil qui s'use au lieu de
 * coûter de l'argent (bâton de pose). Mêmes règles que /place, son remplacement et /cut : l'île du joueur et son
 * privilège, la limite de blocs de son groupe, les blocs interdits, protégés ou remplis, les objets pris dans toutes ses
 * pages d'inventaire, le compte de l'île, les journaux.
 *
 * <p>Dans le ServicesManager de Bukkit tant que SHWorldEditJoueur est en marche. À relire à chaque usage plutôt qu'à
 * garder : un rechargement du plugin la remplace.
 *
 * <pre>ZoneEditor editor = Bukkit.getServicesManager().load(ZoneEditor.class);</pre>
 *
 * <p>Tout s'exécute tout de suite, dans le tick. {@link #cells}, {@link #apply} et {@link #undo} s'appellent sur le fil
 * principal du serveur, depuis une tâche du planificateur : Opale fait tourner ses mondes sur d'autres fils, où
 * {@code Bukkit.isPrimaryThread()} répond vrai aussi. Ailleurs, elles lèvent une {@link IllegalStateException} sans rien
 * toucher.
 *
 * <p>Rien n'est écrit au joueur : c'est l'appelant qui parle.
 *
 * <p>Une position tient dans un seul nombre : {@link #pack}, {@link #x}, {@link #y}, {@link #z}.
 */
public interface ZoneEditor {

    /** Ce qu'une action fait d'une zone. */
    enum Action {
        /** Remplit les cases libres (air, eau, lave), comme /place. */
        PLACE,
        /** Met un bloc à la place d'un autre, comme « Remplacer un bloc » dans la fenêtre de /place. */
        REPLACE,
        /** Enlève les blocs et rend leurs objets, comme /cut. */
        REMOVE,
        /**
         * Met un bloc partout : dans les cases libres comme {@link #PLACE}, et à la place des blocs que /cut prendrait, dont
         * les objets sont rendus. Restent en place les blocs en deux parties (porte, lit, grande plante) et ceux qui sont déjà
         * ce bloc.
         */
        SET
    }

    /** Pourquoi une action s'est arrêtée avant la dernière case. */
    enum Stop {
        /** Elle est allée au bout. Une case qui ne pouvait pas changer est passée sans rien coûter. */
        NONE,
        /** Le joueur n'a plus assez d'objets : de blocs à poser, ou à rendre quand il défait. */
        BLOCKS,
        /** Les objets rendus par un bloc de plus ne tiendraient pas chez lui. */
        ROOM,
        /** La limite de blocs par action de son groupe est atteinte. */
        LIMIT,
        /** Rien n'a été fait : {@link Result#refusal} dit pourquoi. */
        REFUSED,
        /** WorldEdit ou un autre plugin a échoué : {@link Result#cells} est ce qui a vraiment changé, la console a le détail. */
        ERROR
    }

    /**
     * Ce qu'une action a fait.
     *
     * @param action   l'action faite ou défaite
     * @param changed  blocs changés dans le monde : ce que l'outil perd, ou retrouve quand il défait
     * @param replaced parmi eux, ceux où un bloc a pris la place d'un autre : aucun pour {@link Action#PLACE} et
     *                 {@link Action#REMOVE}, tous pour {@link Action#REPLACE}
     * @param cells    les blocs changés, dans l'ordre où ils ont été donnés ({@link #pack})
     * @param stop     pourquoi elle s'est arrêtée
     * @param refusal  ce qu'il faut dire au joueur, seulement avec {@link Stop#REFUSED} ; vide s'il est mort ou parti
     */
    record Result(@NotNull Action action, int changed, int replaced, long @NotNull [] cells, @NotNull Stop stop,
                  @Nullable Component refusal) {
    }

    /** Blocs que le groupe du joueur peut changer en une action ; {@link Integer#MAX_VALUE} s'il n'a pas de limite. */
    int limit(@NotNull Player player);

    /**
     * Ce qui empêche le joueur de travailler dans ce monde maintenant, avec le texte des commandes : autre monde que le
     * sien, pas sur son île, privilège d'île refusé, une de ses actions ou une de son île en cours. Le texte est vide
     * s'il est mort ou déconnecté : il n'y a rien à lui dire.
     *
     * @return null s'il peut travailler
     */
    @Nullable Component refusal(@NotNull Player player, @NotNull World world);

    /**
     * Les bords de l'île du joueur dans ce monde, compris dedans : au-delà, rien ne change. De quoi arrêter là une zone qu'il
     * dessine.
     *
     * @return {minX, minZ, maxX, maxZ}, null s'il n'a pas d'île ou si ce monde n'en a pas
     */
    int @Nullable [] area(@NotNull Player player, @NotNull World world);

    /**
     * Cet objet peut-il être posé ? Mêmes règles que le clic de /place : un bloc ordinaire (ni nommé, ni enchanté, ni
     * rempli, ni marqué par un plugin), autorisé, d'une seule partie (ni porte, ni lit, ni grande fleur).
     */
    boolean placeable(@NotNull ItemStack item);

    /** Ce bloc peut-il être posé ? Faux aussi pour un bloc qui n'est pas lui-même un objet (torche murale, fil de redstone). */
    boolean placeable(@NotNull Material block);

    /** /cut prendrait ce bloc : ni interdit, ni protégé, ni rempli, cassable en survie. L'île n'est pas regardée ici. */
    boolean removable(@NotNull Block block);

    /**
     * Objets qu'il faut pour poser un bloc dans cet état : 2 pour une dalle double, 4 pour quatre bougies... C'est ce que
     * /cut rendrait pour lui, donc rien n'est créé en posant puis en enlevant.
     *
     * @return 0 si un bloc dans cet état ne se pose pas
     */
    int itemsPerBlock(@NotNull BlockData block);

    /** Exemplaires de cet objet que le joueur peut poser : inventaire porté et autres pages, sans la main secondaire. */
    int owned(@NotNull Player player, @NotNull Material item);

    /**
     * Les cases de la zone que l'action changerait, dans l'île du joueur seulement : cases libres pour
     * {@link Action#PLACE}, blocs {@code material} que /cut prendrait pour {@link Action#REPLACE}, tout ce que /cut prendrait
     * pour {@link Action#REMOVE}, et pour {@link Action#SET} les cases libres et ce que /cut prendrait, sauf ce qui est déjà
     * {@code material}, quel que soit son sens. Ni la limite ni les objets du joueur ne sont regardés.
     *
     * <p>Lecture seule, faite pour être rappelée pendant que le joueur dessine sa zone. Les chunks qui ne sont pas
     * chargés sont passés. La case où se tient le joueur en fait partie si elle est libre.
     *
     * @param x0       premier coin, compris dans la zone ; les deux coins se donnent dans n'importe quel ordre
     * @param material le bloc à remplacer pour {@link Action#REPLACE}, le bloc à poser pour {@link Action#SET}, ou l'objet qui
     *                 le pose : une torche murale est une torche. Null pour les deux autres
     * @param cap      nombre de cases à rendre au plus
     * @return du premier coin vers le second, couche par couche
     */
    long @NotNull [] cells(@NotNull Player player, @NotNull Action action, @NotNull World world,
                           int x0, int y0, int z0, int x1, int y1, int z1, @Nullable Material material, int cap);

    /**
     * Fait l'action sur ces cases, tout de suite et en une fois, dans leur ordre, jusqu'à ce qu'il manque quelque chose.
     * Tout est relu ici (droits, état des cases, objets, place) : des cases trouvées il y a un moment ne risquent rien,
     * celles qui ont changé sont passées.
     *
     * <p>Le bloc est posé dans l'état demandé pour ce qu'un joueur choisit (sens, moitié, raccords, nombre) et tout neuf
     * pour le reste : ni eau, ni pousse, ni contenu, ni courant, et des feuilles qui ne tombent pas. Ses voisins ne sont pas
     * mis à jour et lui non plus : l'appelant peut raccorder clôtures, murets et escaliers ensuite, ils restent défaisables.
     *
     * <p>{@link Action#REPLACE} garde le sens de chaque bloc remplacé : un toit d'escaliers garde ses pentes, des bûches leur
     * axe, des dalles leur moitié. L'état demandé ne sert que pour ce que l'ancien bloc n'a pas. Chaque case coûte pourtant
     * le même nombre d'objets, celui de l'état demandé : une dalle double remplacée par des dalles simples en devient une
     * simple, dans l'état demandé.
     *
     * <p>{@link Action#SET} pose l'état demandé partout, sauf à la place d'un bloc de la même famille (escalier pour escalier,
     * bûche pour bûche, dalle pour dalle), qui donne son sens au nouveau comme pour {@link Action#REPLACE}.
     *
     * <p>{@link Action#REMOVE} prend aussi l'autre moitié d'une porte, d'un lit ou d'une grande plante, donnée ou non :
     * elle compte parmi les blocs changés.
     *
     * @param block le bloc à poser, null pour {@link Action#REMOVE}
     * @param old   le bloc à remplacer pour {@link Action#REPLACE}, comme pour {@link #cells} ; null pour les autres actions
     */
    @NotNull Result apply(@NotNull Player player, @NotNull Action action, @NotNull World world, long @NotNull [] cells,
                          @Nullable BlockData block, @Nullable Material old);

    /** La dernière action faite par {@link #apply} pour ce joueur peut encore être défaite. */
    boolean canUndo(@NotNull Player player);

    /**
     * Défait la dernière action faite par {@link #apply} pour ce joueur : une seule fois, dans le délai de
     * {@code undo-time} (config.yml), perdu s'il se déconnecte. Le [Défaire] de /place reste à part.
     * <ul>
     *   <li>pose : les blocs encore en place, tels que posés, reviennent au joueur ; l'eau et la lave aussi reviennent ;</li>
     *   <li>blocs enlevés : reposés comme ils étaient sur les cases encore libres, en reprenant les objets rendus, autant
     *       que le joueur en a encore ;</li>
     *   <li>remplacement : les deux à la fois ;</li>
     *   <li>bloc mis partout : comme une pose pour les cases qui étaient libres, comme un remplacement pour les autres.</li>
     * </ul>
     * Une case changée entre-temps est laissée, comme un bloc dont un autre plugin avait remplacé les objets
     * ({@link PlayerCutBlocksEvent#setDrops}). L'action n'est pas perdue après un refus, ni s'il ne reste pas au joueur de
     * quoi remettre un seul bloc ({@link Stop#BLOCKS}, 0 changé) : il peut aller chercher ses objets et recommencer.
     *
     * @return {@link Result#changed} : l'outil retrouve autant d'utilisations
     */
    @NotNull Result undo(@NotNull Player player);

    /** Une position d'un monde en un seul nombre. */
    static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    static int x(long cell) {
        return (int) (cell >> 38);
    }

    static int y(long cell) {
        return (int) (cell << 52 >> 52);
    }

    static int z(long cell) {
        return (int) (cell << 26 >> 38);
    }
}

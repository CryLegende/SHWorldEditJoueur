package org.Cry_Legende.sHWorldEditJoueur.managers;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Poser ou enlever les blocs d'une zone au nom d'un joueur : son île et son privilège, les blocs interdits, protégés ou remplis, les objets
 * pris dans toutes ses pages d'inventaire, le compte de l'île, les journaux.
 *
 * <p>Ce qui est long ne retient pas le serveur : une zone se lit sur un autre fil ({@link #scan}), ce qu'elle devient s'y prépare aussi, et ses blocs changent
 * tous d'un coup ; seuls ceux qui gardent quelque chose changent un par un, quelques-uns par tick ({@link Edit}). Tout s'appelle sur le fil principal, depuis
 * une tâche du planificateur : les mondes tournent sur d'autres fils, où {@code Bukkit.isPrimaryThread()} répond vrai aussi.
 *
 * <p>Rien n'est écrit au joueur : c'est l'appelant qui parle. Une position tient dans un seul nombre : {@link #pack}, {@link #x}, {@link #y}, {@link #z}.
 */
public interface ZoneEditor {

    /** Ce qu'une action fait d'une zone. */
    enum Action {
        /**
         * Pose un bloc comme à la main : dans les cases libres (air, eau, lave) et à la place de l'herbe ou de la neige, dont les objets sont rendus. Un bloc
         * déjà là le reste ; le même s'y ajoute s'il le peut (une dalle en complète une autre).
         */
        SET,
        /**
         * Met un bloc à la place de ceux qui y sont et qu'on peut enlever, dont les objets sont rendus : les cases libres le restent. Restent aussi en place les
         * blocs en deux parties (porte, lit, grande plante) et ceux qui sont déjà ce bloc.
         */
        REPLACE,
        /** Enlève les blocs et rend leurs objets. */
        REMOVE
    }

    /** Pourquoi une action s'est arrêtée avant la dernière case. */
    enum Stop {
        /** Elle est allée au bout. Une case qui ne pouvait pas changer est passée sans rien coûter. */
        NONE,
        /** Le joueur n'a plus assez d'objets : de blocs à poser, ou à rendre quand il défait. */
        BLOCKS,
        /** Les objets rendus par un bloc de plus ne tiendraient pas chez lui. */
        ROOM,
        /** Le nombre de blocs demandé au plus est atteint. */
        LIMIT,
        /** Rien de plus n'est permis : {@link Result#refusal} dit pourquoi. */
        REFUSED,
        /** Le serveur ou un autre plugin a échoué : {@link Result#cells} est ce qui a vraiment changé, la console a le détail. */
        ERROR
    }

    /**
     * Ce qu'une action, ou une tranche d'elle, a fait.
     *
     * @param changed  blocs changés dans le monde : ce que l'outil perd, ou retrouve quand il défait
     * @param replaced parmi eux, ceux où un bloc a pris la place d'un autre
     * @param cells    les blocs changés, dans l'ordre où ils ont été donnés ({@link #pack})
     * @param stop     pourquoi elle s'est arrêtée
     * @param refusal  ce qu'il faut dire au joueur, seulement avec {@link Stop#REFUSED} ; vide s'il est mort ou parti
     */
    record Result(@NotNull Action action, int changed, int replaced, long @NotNull [] cells, @NotNull Stop stop, @Nullable Component refusal) {
    }

    /**
     * Ce qu'une lecture a trouvé dans une zone : les cases que l'action changerait, dans l'île du joueur seulement.
     *
     * @param cells les premières, du premier coin vers le second, couche par couche
     * @param over  le numéro de celles qui ont déjà un bloc
     * @param total combien il y en a en tout : plus que {@code cells} n'en donne si la zone est très grande
     * @param price les objets qu'il faut pour toutes les changer
     * @param apart une partie de la zone est trop loin de tout joueur pour se lire : elle n'est pas comptée
     * @param taken celles qui changeraient si personne ne s'y tenait : elles ne sont pas comptées non plus
     * @param clear il y a dans la zone du verre, de la glace ou de l'eau : un voile de couleur les effacerait
     * @param lost  les blocs qui s'en iraient sans rien rendre au joueur (config.yml, replace-give), ou en perdant leur récolte, du plus nombreux au moins nombreux
     */
    record Scan(long @NotNull [] cells, @NotNull BitSet over, int total, int price, boolean apart, int taken, boolean clear, @NotNull Map<Material, Integer> lost) {
    }

    /** Une action en cours. Chaque tranche est juste à elle seule : rien n'est perdu si elle s'arrête au milieu. */
    interface Edit {

        /** Commence à la préparer, sans rien changer : le joueur va sans doute la demander, et elle sera prête quand il le fera. */
        default void prepare() {
        }

        /** Elle se prépare sur un autre fil : {@link #step} ne fera rien avant le tick suivant. */
        default boolean waits() {
            return false;
        }

        /**
         * Sur le fil principal : change toutes les cases d'un coup si elles sont prêtes, sinon les {@code cells} suivantes, une par une. Tout est vérifié ici
         * (droits, état des cases, objets, place).
         */
        @NotNull Result step(int cells);

        /** Il ne reste rien à faire, ou quelque chose l'a arrêtée. */
        boolean done();

        /** À la fin de chaque tick où elle a avancé : le compte de l'île suit, et ce qui a changé part aux journaux. */
        void settle();

        /** À appeler une fois, quand elle est finie ou abandonnée : elle s'écrit dans le journal. */
        void end();
    }

    /**
     * Ce qui empêche le joueur de travailler dans ce monde maintenant : autre monde que le sien, pas sur son île, privilège d'île refusé. Le texte est vide
     * s'il est mort ou déconnecté : il n'y a rien à lui dire.
     *
     * @return null s'il peut travailler
     */
    @Nullable Component refusal(@NotNull Player player, @NotNull World world);

    /**
     * Les bords de l'île du joueur dans ce monde, compris dedans : au-delà, rien ne change.
     *
     * @return {minX, minZ, maxX, maxZ}, null s'il n'a pas d'île ou si ce monde n'en a pas
     */
    int @Nullable [] area(@NotNull Player player, @NotNull World world);

    /**
     * Cet objet peut-il être posé ? Un bloc ordinaire (ni nommé, ni enchanté, ni rempli, ni marqué par un plugin), autorisé, d'une seule partie (ni porte,
     * ni lit, ni grande fleur).
     */
    boolean placeable(@NotNull ItemStack item);

    /** Cet objet, donné par son nom, peut-il être posé ? Faux s'il n'est pas lui-même un bloc (graines, redstone). */
    boolean placeable(@NotNull Material block);

    /** Ce bloc peut-il être enlevé ? Ni interdit, ni protégé, ni rempli, cassable en survie. L'île n'est pas regardée ici. */
    boolean removable(@NotNull Block block);

    /** Ce bloc garde-t-il quelque chose que l'enlever ferait disparaître : des objets, un texte, un visage, de l'expérience ? */
    boolean full(@NotNull Block block);

    /**
     * Objets qu'il faut pour poser un bloc dans cet état : 2 pour une dalle double, 4 pour quatre bougies... C'est ce que l'enlever rendrait, donc rien n'est
     * créé en posant puis en enlevant.
     *
     * @return 0 si un bloc dans cet état ne se pose pas
     */
    int itemsPerBlock(@NotNull BlockData block);

    /** Pareil, pour le poser là : une dalle qui en complète une autre n'en coûte qu'une. Tout fil. */
    int price(@NotNull BlockData block, @NotNull Block at);

    /** Exemplaires de cet objet que le joueur peut poser : inventaire porté et autres pages, sans la main secondaire. */
    int owned(@NotNull Player player, @NotNull Material item);

    /** Le joueur en a-t-il au moins autant ? Plus vite que {@link #owned}. */
    boolean owns(@NotNull Player player, @NotNull Material item, int amount);

    /** L'action changerait-elle ce bloc ? {@code wanted} : comme pour {@link #scan}. */
    boolean changes(@NotNull Player player, @NotNull Action action, @NotNull Block block, @Nullable BlockData wanted);

    /** Ce que {@link #preview} sait d'un bloc. */
    enum Guess {
        YES, NO,
        /** Il garde peut-être quelque chose : seul le fil principal peut l'ouvrir ({@link #changes}). */
        UNSURE
    }

    /**
     * Comme {@link #changes}, de n'importe quel fil : de quoi montrer d'avance ce qu'un clic ferait. Le clic, lui, relit tout.
     *
     * @param area les bords de l'île du joueur ({@link #area}), null s'il n'en a pas ici
     */
    @NotNull Guess preview(@NotNull Player player, int @Nullable [] area, @NotNull Action action, @NotNull Block block, @Nullable BlockData wanted);

    /**
     * Lit une zone sur un autre fil. Les objets du joueur ne sont pas regardés ; les chunks qui ne sont pas chargés sont passés. La case où se
     * tient le joueur en fait partie s'il peut monter sur le bloc qui y viendrait ({@link #edit}).
     *
     * @param first    premier coin (x, y, z), compris dans la zone ; {@code last} : celui d'en face
     * @param wanted   le bloc à poser, dans son état : les cases qui l'ont déjà, et celles où il ne tiendrait pas, ne comptent pas. Null pour
     *                 {@link Action#REMOVE}
     * @param cap      nombre de cases à rendre au plus ; les autres sont seulement comptées
     * @param then     reçoit ce qui a été trouvé, sur le fil principal, à l'appel suivant de {@link #deliver}
     */
    void scan(@NotNull Player player, @NotNull Action action, @NotNull World world, int @NotNull [] first, int @NotNull [] last, @Nullable BlockData wanted, int cap,
              @NotNull Consumer<Scan> then);

    /** Rend ce que les lectures ont trouvé depuis la dernière fois. */
    void deliver();

    /**
     * Commence à changer ces cases, dans leur ordre. Des cases trouvées il y a un moment ne risquent rien : celles qui ont changé sont passées.
     *
     * <p>Le bloc est posé dans l'état demandé pour ce qu'un joueur choisit (sens, moitié, raccords, nombre) et tout neuf pour le reste : ni eau, ni pousse, ni
     * contenu, ni courant, et des feuilles qui ne tombent pas. À la place d'un bloc de la même famille (escalier pour escalier, bûche pour bûche, dalle pour
     * dalle), il prend le sens de celui-ci. Les voisins ne sont pas mis à jour : l'appelant peut raccorder clôtures, murets et escaliers ensuite, ils restent
     * défaisables. {@link Action#REMOVE} prend aussi l'autre moitié d'une porte, d'un lit ou d'une grande plante, donnée ou non.
     *
     * <p>Une torche, un rail, un tapis qui ne tenaient qu'aux blocs enlevés ou remplacés s'en vont juste après eux ({@link Falls}) : ils reviennent au joueur et se
     * défont avec eux, mais ne comptent ni dans {@link Result#changed} ni dans {@code most}. Le sable et le gravier restent en l'air.
     *
     * <p>Le joueur qui se tient là où un bloc apparaît monte dessus, de trois blocs au plus et si la place au-dessus est libre : sa zone n'a pas de trou à ses
     * pieds. Sinon, et pour tous les autres joueurs, leur case reste comme elle est.
     *
     * @param block le bloc à poser, null pour {@link Action#REMOVE}
     * @param most  blocs à changer au plus
     * @param more  c'est la suite de sa dernière action (une zone remplie en plusieurs fois) : elles se défont ensemble
     */
    @NotNull Edit edit(@NotNull Player player, @NotNull Action action, @NotNull World world, long @NotNull [] cells, @Nullable BlockData block, int most, boolean more);

    /** La dernière action de ce joueur peut encore être défaite. */
    boolean canUndo(@NotNull Player player);

    /**
     * Commence à défaire la dernière action de ce joueur, en partant de la fin : une seule fois, dans le délai de {@code undo-time} (config.yml), perdu s'il se
     * déconnecte. Les blocs posés encore en place lui reviennent, l'eau et la lave aussi ; les blocs enlevés se reposent sur les cases encore libres, en
     * reprenant les objets rendus, autant que le joueur en a encore. Une case changée entre-temps est laissée ; une torche accrochée depuis à un bloc posé revient au
     * joueur avec lui. L'action n'est pas perdue après un refus, ni s'il ne reste pas au joueur de quoi remettre un seul bloc ({@link Stop#BLOCKS}, 0 changé).
     */
    @NotNull Edit undo(@NotNull Player player);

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

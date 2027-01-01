package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Plan;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.ModelFile;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;
import java.util.UUID;

/**
 * Un chantier : une zone ou une copie que son joueur n'a pas pu finir, ou qu'il garde pour plus tard, et ce qu'il en reste à faire. Il le voit tant qu'il n'est pas
 * fini, même sans BuildStick en main, et peut en avoir plusieurs. Fil principal.
 */
final class Site {

    /**
     * Ce qu'il demande, du début à la fin. Rien n'y change.
     *
     * @param first le coin d'où il part, {@code last} : celui d'en face
     * @param block le bloc qu'il met partout ; null s'il en enlève, ou si c'est une copie
     * @param model ce qu'il copie, tourné ainsi ; null sinon
     */
    record Order(UUID world, Mode mode, int[] first, int[] last, BlockData block, Model model, Turn turn) {

        static Order of(Plan zone) {
            return new Order(zone.zone().world, zone.mode(), zone.zone().first(), zone.zone().last(), zone.block(), null, Turn.NONE);
        }

        static Order copy(UUID world, Model model, Turn turn, int[] corner) {
            int[] end = {corner[0] + (turn.across() ? model.sz : model.sx) - 1, corner[1] + model.sy - 1, corner[2] + (turn.across() ? model.sx : model.sz) - 1};
            return new Order(world, Mode.COPY, corner.clone(), end, null, model, turn);
        }

        boolean copies() {
            return model != null;
        }

        /** L'objet qu'il pose, null s'il en demande plusieurs sortes, ou aucune. */
        Material item() {
            return block == null ? null : block.getPlacementMaterial();
        }

        int[] min() {
            return new int[] {Math.min(first[0], last[0]), Math.min(first[1], last[1]), Math.min(first[2], last[2])};
        }

        int[] max() {
            return new int[] {Math.max(first[0], last[0]), Math.max(first[1], last[1]), Math.max(first[2], last[2])};
        }

        /** Le même travail, au même endroit. */
        boolean same(Order o) {
            return mode == o.mode && world.equals(o.world) && Arrays.equals(min(), o.min()) && Arrays.equals(max(), o.max()) && item() == o.item() && model == o.model && turn.equals(o.turn);
        }

        /** Une zone qu'on redessine au même endroit, avec le même bloc : l'une couvre plus de la moitié de l'autre. Deux murs qui partagent un angle n'en sont pas. */
        boolean redrawn(Plan zone) {
            return !copies() && mode == zone.mode() && item() == zone.item() && world.equals(zone.zone().world) && covers(min(), max(), zone.zone().min, zone.zone().max);
        }

        static boolean covers(int[] min, int[] max, int[] min2, int[] max2) {
            long common = 1, one = 1, two = 1;
            for (int i = 0; i < 3; i++) {
                common *= Math.max(0, Math.min(max[i], max2[i]) - Math.max(min[i], min2[i]) + 1);
                one *= max[i] - min[i] + 1;
                two *= max2[i] - min2[i] + 1;
            }
            return common * 2 > Math.min(one, two);
        }
    }

    /**
     * Ce qu'il en reste.
     *
     * @param cells   les premières cases à changer, {@code over} : le numéro de celles qui ont déjà un bloc, {@code total} : combien il y en a en tout
     * @param price   les objets qu'il faut pour finir, {@code needs} : lesquels, du plus demandé au moins demandé
     * @param apart   une partie est trop loin de tout joueur pour se lire
     * @param model   pour une copie, les blocs qui manquent, comptés depuis son coin ; null sinon
     * @param blocked pour une copie, ceux qui n'ont plus leur place
     * @param taken   les cases où quelqu'un se tient, en plus des autres : il y restera à faire quand elles se libéreront
     */
    record Left(long[] cells, BitSet over, int total, int price, Map<Material, Integer> needs, boolean apart, Model model, int blocked, int taken) {

        static Left of(Material item, long[] cells, BitSet over, int total, int price, boolean apart, int taken) {
            return new Left(cells, over, total, price, item == null || price == 0 ? Map.of() : Map.of(item, price), apart, null, 0, taken);
        }

        static Left of(Copier.Rest rest) {
            return new Left(rest.cells(), new BitSet(), rest.cells().length, rest.needs().values().stream().mapToInt(i -> i).sum(), rest.needs(), rest.apart(), rest.model(), rest.blocked(), 0);
        }

        /** Ce qu'il en restait la dernière fois. Ses cases sont à relire. */
        static Left remembered(int total, Map<Material, Integer> needs) {
            return new Left(new long[0], new BitSet(), total, needs.values().stream().mapToInt(i -> i).sum(), needs, true, null, 0, 0);
        }

        /** Il n'y a plus rien à y faire. */
        boolean nothing() {
            return total == 0 && !apart && taken == 0;
        }
    }

    final int id;
    final Order order;
    /** Quand il y a travaillé pour la dernière fois (ms). */
    long touched;
    /** La zone qu'il vient de dessiner et qu'aucun clic n'a encore remplie : il a rangé l'outil, et la retrouve telle quelle en le reprenant. Null ensuite. */
    Plan draft;

    /** Null : pas encore lu. */
    private Left left;
    /** La boîte de ce qui reste, et ce qu'un regard en touche. */
    private int[] min, max;
    private Target target;

    /** Il se voit, avec tant de morceaux au plus. {@code masked} : la zone qu'il dessine prend sa place. */
    boolean shown, masked;
    int most, drawing;
    /** La dernière lecture demandée : son numéro, quand, et si elle est encore attendue. Une plus ancienne qui arriverait après elle ne compte plus. */
    int reading, readAt = -1000;
    boolean waits;
    /** Ce qui lui manque pour le finir ; faux : ce qui en reste vient de changer, son étiquette est à écrire. */
    Map<Material, Integer> lacks = Map.of();
    boolean told;
    /** Il en est tout près ; il en est assez près pour le voir. */
    boolean close, beside;
    /**
     * Une copie commencée, dont il n'a sur lui aucun des blocs qui manquent : il n'en veut peut-être pas. Elle ne prend plus ses clics, et ses blocs à venir ne se montrent que tant
     * qu'il tient un modèle. Elle se réveille dès qu'il a l'un d'eux, et s'oublie s'il n'y revient pas ({@link StickSettings.Sites#forget}).
     */
    boolean asleep;
    /** Ce qui en manquait quand elle s'est endormie, 0 : elle ne dort pas. */
    private int rested;
    /** Son modèle tel qu'il s'écrit dans un fichier, une fois pour toutes. Fil des fichiers. */
    byte[] written;

    Site(int id, Order order, long touched) {
        this.id = id;
        this.order = order;
        this.touched = touched;
        min = order.min();
        max = order.max();
        target = new Target(id, min, max, null);
    }

    Left left() {
        return left;
    }

    /** La boîte de ce qui reste, et ce qu'un regard en touche. */
    record Shape(int[] min, int[] max, Target target) {
    }

    /** Cette lecture n'y a rien trouvé de nouveau. */
    boolean same(Left now) {
        return left != null && left.total == now.total && left.price == now.price && left.apart == now.apart && left.taken == now.taken && Arrays.equals(left.cells, now.cells);
    }

    /** La forme qu'il aurait avec cela. Tout fil : elle se calcule à côté quand il y a beaucoup de cases. */
    Shape shape(Left now) {
        boolean whole = now.cells.length == now.total && !now.apart && now.total > 0;
        int[] low = order.min(), high = order.max();
        if (whole) {
            int[] min = high, max = low;
            for (long c : now.cells) {
                int[] at = {ZoneEditor.x(c), ZoneEditor.y(c), ZoneEditor.z(c)};
                for (int i = 0; i < 3; i++) {
                    min[i] = Math.min(min[i], at[i]);
                    max[i] = Math.max(max[i], at[i]);
                }
            }
            low = min;
            high = max;
        }
        return new Shape(low, high, Target.of(id, low, high, whole ? now.cells : null));
    }

    /** Ce qu'une lecture y a trouvé. Rend vrai si quelque chose y a changé depuis la précédente. */
    boolean left(Left now) {
        if (same(now)) {
            return false;
        }
        left(now, shape(now));
        return true;
    }

    void left(Left now, Shape shape) {
        left = now;
        min = shape.min;
        max = shape.max;
        target = shape.target;
    }

    int[] min() {
        return min;
    }

    int[] max() {
        return max;
    }

    Target target() {
        return target;
    }

    /** Elle dort s'il lui manque tout cela. */
    boolean sleeps(Map<Material, Integer> lacks) {
        return order.copies() && left != null && left.price > 0 && left.total < order.model().size() && lacks.values().stream().mapToInt(i -> i).sum() >= left.price;
    }

    /** Vrai si l'on a cassé, depuis qu'elle dort, de ce qui en était posé : personne n'en veut plus, et son fantôme n'a pas à revenir. */
    boolean broken() {
        rested = !asleep || left == null ? 0 : rested == 0 ? left.total : rested;
        return rested != 0 && left.total > rested;
    }

    boolean in(World world) {
        return order.world.equals(world.getUID());
    }

    /** De combien il est loin de ces yeux, dans son monde. */
    double distance(Location eyes) {
        double dx = Math.max(0, Math.max(min[0] - eyes.getX(), eyes.getX() - max[0] - 1)), dy = Math.max(0, Math.max(min[1] - eyes.getY(), eyes.getY() - max[1] - 1)),
            dz = Math.max(0, Math.max(min[2] - eyes.getZ(), eyes.getZ() - max[2] - 1));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Les mesures de ce qui reste, écrites comme celles d'une zone. */
    String sizes() {
        return ModelFile.Head.sizes(max[0] - min[0] + 1, max[1] - min[1] + 1, max[2] - min[2] + 1);
    }
}

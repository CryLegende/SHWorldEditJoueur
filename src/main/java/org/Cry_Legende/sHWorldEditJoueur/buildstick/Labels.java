package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;

import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Ce qu'un joueur lit à l'écran, ses étiquettes, celles des autres et la consigne au viseur : quand deux se recouvrent, aucune ne se lit. La plus utile reste,
 * l'autre s'efface jusqu'à ce qu'il bouge.
 */
final class Labels {

    /** Un point de texte, en blocs, à la taille 1 ; la hauteur d'une ligne, et la largeur d'un nom de bloc, qu'on ne connaît que dans la langue du joueur (points). */
    private static final double POINT = 0.025;
    private static final int LINE = 10, NAME = 96;
    /** Pour s'effacer, il faut se recouvrir un peu ; pour revenir, s'être vraiment écarté : sinon elle clignoterait au moindre pas. */
    private static final double COVERED = 0.9, CLEAR = 1.15;
    /** Une consigne au viseur, comme si elle flottait à {@code AHEAD} blocs devant lui : de combien elle est plus bas que son regard (degrés), sa hauteur, et la largeur d'un point (blocs). */
    private static final double AHEAD = 10, GUIDE_HIGH = 1.1, GUIDE_POINT = 0.104;
    private static final float LOWER = 4.6f;

    private Labels() {
    }

    /**
     * Une étiquette, tournée vers lui.
     *
     * @param x    le milieu de son bas ({@code y}, {@code z})
     * @param wide sa largeur, {@code high} : sa hauteur, en blocs
     */
    record Label(double x, double y, double z, double wide, double high) {

        static Label of(Component text, double x, double y, double z, double size) {
            int[] points = points(text);
            return new Label(x, y, z, points[0] * POINT * size, points[1] * POINT * size);
        }
    }

    /** Ce qui se lit, et peut s'effacer devant plus utile. */
    interface Text {

        /** Où il est, null : il ne se montre pas. */
        Label label();

        boolean mute();

        void mute(boolean on, List<PacketWrapper<?>> batch);
    }

    /** La consigne au viseur. Son jeu ne dit ni la taille de son interface ni son champ de vision : à la plus grande taille, avec le champ d'usine. */
    static Label guide(Location eyes, Component text) {
        Location look = eyes.clone();
        look.setPitch(eyes.getPitch() + LOWER);
        Location at = eyes.clone().add(look.getDirection().multiply(AHEAD));
        return new Label(at.getX(), at.getY() - GUIDE_HIGH / 2, at.getZ(), points(text)[0] * GUIDE_POINT, GUIDE_HIGH);
    }

    /** Celles qui se montrent, de la plus proche à la plus lointaine. */
    static List<ZoneDisplay> nearest(Location eyes, Collection<ZoneDisplay> all) {
        return all.stream().filter(d -> d.label() != null).sorted(Comparator.comparingDouble(d -> far(eyes, d.label()))).toList();
    }

    private static double far(Location eyes, Label l) {
        return Math.pow(l.x - eyes.getX(), 2) + Math.pow(l.y - eyes.getY(), 2) + Math.pow(l.z - eyes.getZ(), 2);
    }

    /** Efface ce qui recouvre plus utile, et remontre le reste. {@code all} : du plus utile au moins utile. */
    static void untangle(Location eyes, List<? extends Text> all, List<PacketWrapper<?>> batch) {
        BitSet before = new BitSet();
        for (int i = 0; i < all.size(); i++) {
            before.set(i, all.get(i).mute());
        }
        BitSet hidden = hidden(eyes, all.stream().map(Text::label).toList(), before);
        for (int i = 0; i < all.size(); i++) {
            all.get(i).mute(hidden.get(i), batch);
        }
    }

    /**
     * Celles qui s'effacent.
     *
     * @param all    de la plus utile à la moins utile ; null : elle ne se montre pas
     * @param before celles qui étaient effacées
     */
    static BitSet hidden(Location eyes, List<Label> all, BitSet before) {
        BitSet hidden = new BitSet();
        for (int i = 1; i < all.size(); i++) {
            for (int k = 0; k < i && all.get(i) != null; k++) {
                if (all.get(k) != null && !hidden.get(k) && cover(eyes, all.get(i), all.get(k), before.get(i) ? CLEAR : COVERED)) {
                    hidden.set(i);
                    break;
                }
            }
        }
        return hidden;
    }

    private static boolean cover(Location eyes, Label a, Label b, double loose) {
        double[] p = seen(eyes, a), q = seen(eyes, b);
        double turn = Math.abs(((p[0] - q[0]) % (2 * Math.PI) + 3 * Math.PI) % (2 * Math.PI) - Math.PI);
        // vus d'en haut, deux points à l'opposé l'un de l'autre peuvent se toucher
        return turn * Math.cos((p[1] + q[1]) / 2) < (p[2] + q[2]) * loose && Math.abs(p[1] - q[1]) < (p[3] + q[3]) * loose;
    }

    /** Où elle est à l'écran : à droite ou à gauche, en haut ou en bas, et la moitié de sa largeur et de sa hauteur. En angles. */
    private static double[] seen(Location eyes, Label l) {
        double dx = l.x - eyes.getX(), dy = l.y + l.high / 2 - eyes.getY(), dz = l.z - eyes.getZ(), flat = Math.hypot(dx, dz), far = Math.max(0.1, Math.hypot(flat, dy));
        return new double[] {Math.atan2(dz, dx), Math.atan2(dy, flat), Math.atan(l.wide / 2 / far), Math.atan(l.high / 2 / far)};
    }

    /** La largeur de sa plus longue ligne et la hauteur de toutes, à peu près, en points. */
    static int[] points(Component text) {
        int[] size = {0, 0, 0};
        add(text, false, size);
        return new int[] {Math.max(size[0], size[2]), (size[1] + 1) * LINE};
    }

    /** {@code size} : la plus longue ligne finie, combien il y en a, et la longueur de celle en cours. */
    private static void add(Component text, boolean bold, int[] size) {
        TextDecoration.State own = text.decoration(TextDecoration.BOLD);
        boolean thick = own == TextDecoration.State.NOT_SET ? bold : own == TextDecoration.State.TRUE;
        if (text instanceof TextComponent t) {
            for (int i = 0; i < t.content().length(); i++) {
                char c = t.content().charAt(i);
                if (c == '\n') {
                    size[0] = Math.max(size[0], size[2]);
                    size[1]++;
                    size[2] = 0;
                } else {
                    size[2] += (c == ' ' ? 4 : "il!.,:;|'’•".indexOf(c) >= 0 ? 3 : 6) + (thick ? 1 : 0);
                }
            }
        } else {
            size[2] += NAME;
        }
        text.children().forEach(child -> add(child, thick, size));
    }
}

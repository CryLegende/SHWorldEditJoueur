package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Map;

/**
 * Le modèle qu'un joueur tient au bout de son BuildStick, et ce qu'on sait de la place où il le poserait. Il suit son regard, sauf s'il le tient du bouton droit, l'a calé
 * quelque part, ou n'a pas encore regardé ailleurs depuis qu'il l'a pris ou posé. Fil principal.
 */
final class Cargo {

    /** Quatre degrés : une main qui tremble ne fait rien bouger. */
    private static final double TURNED = Math.cos(Math.toRadians(4));

    final Model model;
    /** D'où viennent ses blocs s'ils se déplacent, null s'il en pose une copie ; et dans quel monde. */
    final Copier.From from;
    final World home;
    /** La hauteur de sa base là d'où il vient. */
    final int ground;

    Turn turn = Turn.NONE;
    /** Son coin s'il ne suit pas le regard, null sinon. */
    private int[] at;
    /** Son regard quand il l'a pris, ou vient de le poser : tant qu'il n'a pas bougé, le modèle reste là. Rien ne saute devant ses yeux. */
    private Location still;
    /** Il l'a calé là : un clic le pose, où qu'il regarde. */
    private boolean pinned;
    /** Le bouton droit est enfoncé dessus ; {@code loose} : il suivait le regard juste avant. */
    private boolean gripped, loose;
    /** D'où il est parti : là où il l'a copié, ou la dernière copie posée, dans ce sens-là. Null : aucune. */
    private int[] root;
    private Turn rootTurn = Turn.NONE;
    /** Depuis, il a suivi le regard. Sinon, seules des touches l'ont bougé. */
    private boolean led = true;
    /** Il vient de le poser : le modèle ne cache pas ce qu'il a bâti, il se remontre dès qu'il regarde ailleurs. */
    boolean quiet;

    /** Il est montré. */
    boolean shown;
    /** Ce que le poser à ce coin ferait. */
    int[] fitted;
    Copier.Fit fit;
    boolean asking;
    int askedAt, countAt;
    /** Ce qu'il lui manque pour le poser là, du plus demandé au moins demandé. */
    Map<Material, Integer> missing = Map.of();

    Cargo(Model model, Copier.From from, World home, int ground) {
        this.model = model;
        this.from = from;
        this.home = home;
        this.ground = ground;
    }

    boolean moves() {
        return from != null;
    }

    Carried carried(World world, double reach, Look look) {
        int[] lifted = null;
        if (moves()) {
            int[] low = from.taken().at();
            lifted = new int[] {low[0], low[1], low[2], low[0] + model.sx - 1, low[1] + model.sy - 1, low[2] + model.sz - 1};
        }
        return new Carried(world, width(), model.sy, depth(), ground, reach, at == null ? null : at.clone(), pinned || gripped, lifted, look);
    }

    private int width() {
        return turn.across() ? model.sz : model.sx;
    }

    private int depth() {
        return turn.across() ? model.sx : model.sz;
    }

    /** Son coin s'il ne suit pas le regard, null sinon. */
    int[] at() {
        return at;
    }

    boolean pinned() {
        return pinned;
    }

    boolean gripped() {
        return gripped;
    }

    // ------------------------------------------------------------------ où il est

    /** Il est là, pris ou posé à l'instant, jusqu'à ce que le joueur regarde ailleurs. */
    void rest(Location eyes, int[] corner) {
        still = eyes;
        at = corner.clone();
        pinned = gripped = led = false;
        root = corner.clone();
        rootTurn = turn;
    }

    /** Vrai s'il restait en place et que ce regard-là le fait repartir. */
    boolean wakes(Location eyes) {
        if (still == null || gripped || eyes.getWorld() == still.getWorld() && eyes.toVector().distanceSquared(still.toVector()) < 0.5 && eyes.getDirection().dot(still.getDirection()) > TURNED) {
            return false;
        }
        free();
        return true;
    }

    /** Le bouton droit s'enfonce : il ne bouge plus de ce coin, celui où il se voit. */
    void grip(int[] corner) {
        gripped = true;
        loose = at == null;
        at = corner.clone();
    }

    /** Ses touches le poussent d'autant. */
    void push(int[] by) {
        for (int i = 0; i < 3; i++) {
            at[i] += by[i];
        }
    }

    /** Le bouton est relâché, les yeux là. {@code pin} : il l'a réglé, il reste là ; sinon, comme avant ce clic, il repart dès que le joueur regarde ailleurs. */
    void ungrip(boolean pin, Location eyes) {
        gripped = false;
        led |= loose;
        if (pin) {
            pinned = true;
            still = null;
        } else if (loose) {
            still = eyes;
        }
    }

    /** Il suit de nouveau le regard. */
    void free() {
        at = null;
        still = null;
        pinned = gripped = quiet = false;
        led = true;
    }

    /**
     * Une copie vient d'être posée à ce coin. Amenée là par ses seules touches, ou calée bien alignée avec celle d'avant, la suivante se propose calée au même écart : dix étages,
     * dix clics. Rend vrai dans ce cas ; sinon il reste là, caché, jusqu'à ce que le joueur regarde ailleurs.
     */
    boolean placed(Location eyes, int[] corner) {
        int[] step = shift(corner);
        boolean again = step != null && (led ? pinned && axes(step) == 1 : axes(step) > 0);
        rest(eyes, corner);
        if (!again) {
            quiet = true;
            return false;
        }
        quiet = false;
        still = null;
        pinned = true;
        push(step);
        return true;
    }

    /** Le coin d'où il est parti, null : aucun. */
    int[] root() {
        return root;
    }

    /** De combien ce coin est décalé de là d'où il est parti, en x, y et z ; null s'il n'est parti de nulle part, ou a tourné depuis. */
    int[] shift(int[] corner) {
        return root == null || !turn.equals(rootTurn) ? null : new int[] {corner[0] - root[0], corner[1] - root[1], corner[2] - root[2]};
    }

    /** Sur combien d'axes il est décalé : un seul, il est aligné. */
    static int axes(int[] shift) {
        int n = 0;
        for (int by : shift) {
            n += by == 0 ? 0 : 1;
        }
        return n;
    }

    /** Le tourne ; s'il ne suit pas le regard, autour de son milieu. */
    void turn(Turn next) {
        int w = width(), d = depth();
        turn = next;
        if (quiet && !gripped) {
            free();
        } else if (at != null) {
            at = new int[] {at[0] + (w - width()) / 2, at[1], at[2] + (d - depth()) / 2};
        }
    }

    // ------------------------------------------------------------------ ce que le poser là ferait

    /** Il ne s'y poserait pas. */
    boolean blocked() {
        return fit != null && (moves() ? fit.blocked() + fit.outside() > 0 : fit.places() == 0 && fit.here() < model.size());
    }

    /** Il n'a rien de ce qu'il faut pour en poser un seul bloc. */
    boolean penniless() {
        return fit != null && !missing.isEmpty() && sum(missing) >= sum(fit.needs());
    }

    private static int sum(Map<Material, Integer> all) {
        return all.values().stream().mapToInt(i -> i).sum();
    }
}

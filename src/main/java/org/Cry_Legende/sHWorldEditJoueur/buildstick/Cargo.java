package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Map;

/** Le modèle qu'un joueur tient au bout de son BuildStick, et ce qu'on sait de la place où il le poserait. Fil principal. */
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
    /** Son coin s'il ne suit plus le regard : il lui manquait des objets, et la suite se posera là. */
    int[] pinned;
    /** Une partie est posée là : la suite s'y ajoute, et tout se défait ensemble. */
    boolean begun;
    /** Son regard quand il l'a pris, ou vient de le poser : tant qu'il n'a pas bougé, le modèle reste à ce coin. Rien ne saute devant ses yeux. */
    private Location still;
    private int[] at;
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

    Carried carried(World world, double reach, int veil) {
        int[] lifted = null;
        if (moves()) {
            int[] low = from.taken().at();
            lifted = new int[] {low[0], low[1], low[2], low[0] + model.sx - 1, low[1] + model.sy - 1, low[2] + model.sz - 1};
        }
        return new Carried(world, width(), model.sy, depth(), ground, reach, pinned != null ? pinned : still != null ? at : null, lifted, veil);
    }

    private int width() {
        return turn.across() ? model.sz : model.sx;
    }

    private int depth() {
        return turn.across() ? model.sx : model.sz;
    }

    /** Il reste à ce coin jusqu'à ce que le joueur regarde ailleurs. */
    void rest(Location eyes, int[] corner) {
        still = eyes;
        at = corner.clone();
    }

    /** Vrai s'il restait en place et que ce regard-là le fait repartir. */
    boolean wakes(Location eyes) {
        if (still == null || eyes.getWorld() == still.getWorld() && eyes.distanceSquared(still) < 0.5 && eyes.getDirection().dot(still.getDirection()) > TURNED) {
            return false;
        }
        still = null;
        quiet = false;
        return true;
    }

    /** Le tourne ; tant qu'il reste en place, autour de son milieu. */
    void turn(Turn next) {
        int w = width(), d = depth();
        turn = next;
        if (quiet) {
            still = null;
            quiet = false;
        } else if (still != null) {
            at = new int[] {at[0] + (w - width()) / 2, at[1], at[2] + (d - depth()) / 2};
        }
    }

    /** Il ne s'y poserait pas. */
    boolean blocked() {
        return fit != null && (moves() ? fit.blocked() + fit.outside() > 0 : fit.places() == 0 && fit.here() < model.size());
    }
}

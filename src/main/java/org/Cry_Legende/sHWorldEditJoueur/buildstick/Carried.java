package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.ModelFile;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Où va le modèle qu'un joueur tient, selon où il regarde : posé sur le sol, contre un mur, pendu sous un plafond, le milieu là où il vise. Dans le vide, il reste à
 * la distance où il était ({@link Follow}), la base au viseur, sans descendre plus bas que la hauteur d'où il vient. Tout fil.
 *
 * @param sx     largeur, hauteur ({@code sy}) et profondeur ({@code sz}) du modèle
 * @param ground la hauteur de sa base là d'où il vient
 * @param fixed  son coin, s'il ne suit pas le regard ; null sinon
 * @param claims il est calé, ou le joueur le règle : ses clics sont pour lui, même devant un chantier
 * @param lifted la boîte d'où ses blocs vont partir, deux coins à la suite : on vise au travers, comme si elle était déjà soulevée. Null s'ils restent
 * @param look   ses couleurs
 */
record Carried(World world, int sx, int sy, int sz, int ground, double reach, int[] fixed, boolean claims, int[] lifted, Look look) {

    /** Un modèle repris de ses copies enregistrées flotte d'abord à cette distance, plus sa largeur. */
    private static final double AHEAD = 5;
    /** Dans le vide, il ne vient pas plus près que cela de ses yeux, plus la moitié de sa largeur : il l'entourerait. */
    private static final double NEAR = 3;
    /** Entre deux cases, il garde la sienne tant que le regard n'a pas dépassé le milieu de ce dont une main tremble. */
    private static final double KEEPS = 0.62;

    /** Son coin, et à quelle distance il se tient. */
    record Spot(int[] corner, Follow follow) {
    }

    /**
     * Où il va quand il suit ce regard.
     *
     * @param before à quelle distance il se tenait, {@code last} : le coin qu'il avait, null s'il ne se montrait pas encore
     */
    Spot spot(Follow before, int[] last, Location eyes, long now) {
        Vector look = eyes.getDirection();
        RayTraceResult hit = world.rayTraceBlocks(eyes, look, reach, FluidCollisionMode.NEVER, true, block -> !lifts(block));
        int[] there = hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null ? null : against(hit.getHitBlock(), hit.getHitBlockFace(), hit.getHitPosition(), last);
        Follow follow = before.next(there == null ? Double.POSITIVE_INFINITY : far(there, eyes), now);
        if (there != null && !follow.waits()) {
            return new Spot(there, follow);
        }
        // vers le bas, il s'arrête à la hauteur d'où il vient
        double up = ground - eyes.getY(), far = up * look.getY() > 0 ? Math.min(up / look.getY(), follow.far()) : follow.far();
        Vector at = eyes.toVector().add(look.multiply(far));
        return new Spot(new int[] {middle(at.getX(), sx, last, 0), inside(settled(at.getY(), last, 1)), middle(at.getZ(), sz, last, 2)}, follow);
    }

    /** La distance où il se tient d'abord. {@code corner} : d'où il part, null si c'est de nulle part. */
    Follow start(int[] corner, Location eyes) {
        return corner == null ? Follow.ahead(AHEAD + Math.max(sx, sz)) : Follow.at(far(corner, eyes));
    }

    /** À quelle distance est le milieu de sa base quand il a ce coin, le long de ce regard. */
    private double far(int[] corner, Location eyes) {
        double near = NEAR + Math.max(sx, sz) / 2.0;
        Vector to = new Vector(corner[0] + sx / 2.0, corner[1], corner[2] + sz / 2.0).subtract(eyes.toVector());
        return Math.clamp(to.dot(eyes.getDirection()), near, Math.max(near, reach));
    }

    private boolean lifts(Block b) {
        return lifted != null && b.getX() >= lifted[0] && b.getY() >= lifted[1] && b.getZ() >= lifted[2] && b.getX() <= lifted[3] && b.getY() <= lifted[4] && b.getZ() <= lifted[5];
    }

    private int[] against(Block b, BlockFace face, Vector hit, int[] last) {
        int x = middle(hit.getX(), sx, last, 0), z = middle(hit.getZ(), sz, last, 2);
        return switch (face) {
            case UP -> new int[] {x, inside(b.getY() + 1), z};
            case DOWN -> new int[] {x, inside(b.getY() - sy), z};
            case EAST -> new int[] {b.getX() + 1, inside(b.getY()), z};
            case WEST -> new int[] {b.getX() - sx, inside(b.getY()), z};
            case SOUTH -> new int[] {x, inside(b.getY()), b.getZ() + 1};
            default -> new int[] {x, inside(b.getY()), b.getZ() - sz};
        };
    }

    /** Le coin qui met son milieu là. */
    private static int middle(double at, int size, int[] last, int i) {
        return settled(at - size / 2.0, last, i);
    }

    private static int settled(double at, int[] last, int i) {
        return last != null && Math.abs(at - last[i]) < KEEPS ? last[i] : (int) Math.round(at);
    }

    /** Toute sa hauteur reste dans le monde. */
    int inside(int y) {
        return Math.max(world.getMinHeight(), Math.min(y, world.getMaxHeight() - sy));
    }

    int[] end(int[] corner) {
        return new int[] {corner[0] + sx - 1, corner[1] + sy - 1, corner[2] + sz - 1};
    }

    /** Ses mesures, écrites comme celles d'une zone. */
    String sizes() {
        return ModelFile.Head.sizes(sx, sy, sz);
    }

    /** De combien il est loin d'eux, quand il a ce coin. */
    double distance(int[] corner, Location eyes) {
        double dx = Math.max(0, Math.max(corner[0] - eyes.getX(), eyes.getX() - corner[0] - sx)), dy = Math.max(0, Math.max(corner[1] - eyes.getY(), eyes.getY() - corner[1] - sy)),
            dz = Math.max(0, Math.max(corner[2] - eyes.getZ(), eyes.getZ() - corner[2] - sz));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}

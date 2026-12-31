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
 * Où va le modèle qu'un joueur tient, selon où il regarde : posé sur le sol, contre un mur, pendu sous un plafond, le milieu là où il vise. Dans le vide, il
 * glisse à la hauteur d'où il vient, et flotte devant lui s'il regarde plus haut. Tout fil.
 *
 * @param sx     largeur, hauteur ({@code sy}) et profondeur ({@code sz}) du modèle
 * @param ground la hauteur de sa base là d'où il vient
 * @param fixed  son coin, s'il ne suit pas le regard ; null sinon
 * @param lifted la boîte d'où ses blocs vont partir, deux coins à la suite : on vise au travers, comme si elle était déjà soulevée. Null s'ils restent
 * @param veil   la couleur de son voile
 */
record Carried(World world, int sx, int sy, int sz, int ground, double reach, int[] fixed, int[] lifted, int veil) {

    /** Dans le vide, il flotte à cette distance, plus sa largeur. */
    private static final double AHEAD = 5;

    /** Son coin quand il regarde par là. */
    int[] corner(Location eyes) {
        if (fixed != null) {
            return fixed;
        }
        Vector look = eyes.getDirection(), from = eyes.toVector();
        RayTraceResult hit = world.rayTraceBlocks(eyes, look, reach, FluidCollisionMode.NEVER, true, block -> !lifts(block));
        if (hit != null && hit.getHitBlock() != null && hit.getHitBlockFace() != null) {
            return against(hit.getHitBlock(), hit.getHitBlockFace(), hit.getHitPosition());
        }
        double up = ground - from.getY(), far = up / look.getY();
        if (up * look.getY() > 0) {
            // la hauteur d'où il vient, aussi loin que le BuildStick porte
            Vector at = from.add(look.multiply(Math.min(far, reach)));
            return at(at.getX(), ground, at.getZ());
        }
        Vector at = from.add(look.multiply(Math.min(reach, AHEAD + Math.max(sx, sz))));
        return at(at.getX(), at.getY() - sy / 2.0, at.getZ());
    }

    private boolean lifts(Block b) {
        return lifted != null && b.getX() >= lifted[0] && b.getY() >= lifted[1] && b.getZ() >= lifted[2] && b.getX() <= lifted[3] && b.getY() <= lifted[4] && b.getZ() <= lifted[5];
    }

    private int[] against(Block b, BlockFace face, Vector hit) {
        return switch (face) {
            case UP -> at(hit.getX(), b.getY() + 1, hit.getZ());
            case DOWN -> at(hit.getX(), b.getY() - sy, hit.getZ());
            case EAST -> new int[] {b.getX() + 1, inside(b.getY()), middle(hit.getZ(), sz)};
            case WEST -> new int[] {b.getX() - sx, inside(b.getY()), middle(hit.getZ(), sz)};
            case SOUTH -> new int[] {middle(hit.getX(), sx), inside(b.getY()), b.getZ() + 1};
            default -> new int[] {middle(hit.getX(), sx), inside(b.getY()), b.getZ() - sz};
        };
    }

    private int[] at(double x, double y, double z) {
        return new int[] {middle(x, sx), inside((int) Math.round(y)), middle(z, sz)};
    }

    private static int middle(double at, int size) {
        return (int) Math.round(at - size / 2.0);
    }

    /** Toute sa hauteur reste dans le monde. */
    private int inside(int y) {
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

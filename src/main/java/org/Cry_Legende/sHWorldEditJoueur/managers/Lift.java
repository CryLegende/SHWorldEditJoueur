package org.Cry_Legende.sHWorldEditJoueur.managers;

import io.papermc.paper.entity.TeleportFlag.Relative;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.util.BoundingBox;

/**
 * Celui qui pose des blocs là où il se tient monte dessus, au lieu de laisser un trou à ses pieds : comme un joueur qui saute et pose sous lui, mais pour toute une
 * zone.
 */
final class Lift {

    /** De combien il monte au plus : redescendre de là ne le blesse pas. */
    static final double MOST = 3.01;
    private static final double TOUCH = 1e-4;

    private Lift() {
    }

    /** Quelque chose de vrai, ou non, pour une case. */
    interface Cells {
        boolean at(int x, int y, int z);
    }

    /**
     * Où seraient ses pieds si ces cases se remplissaient.
     *
     * @param tall   jusqu'où monte le bloc posé dans sa case
     * @param filled les cases où il apparaît
     * @param solid  celles où un bloc est déjà là
     * @return leur hauteur d'aujourd'hui si rien n'apparaît sur lui ; NaN s'il n'a pas la place, ou s'il monterait trop haut
     */
    static double feet(BoundingBox body, double tall, Cells filled, Cells solid) {
        double now = body.getMinY(), height = body.getHeight(), y = now;
        int x0 = floor(body.getMinX() + TOUCH), x1 = floor(body.getMaxX() - TOUCH), z0 = floor(body.getMinZ() + TOUCH), z1 = floor(body.getMaxZ() - TOUCH);
        // jusqu'à cette rangée, il y est déjà : ce qui s'y trouve ne le gêne pas
        int known = floor(now + height - TOUCH);
        while (true) {
            double up = y;
            for (int cy = floor(y + TOUCH); cy < y + height - TOUCH; cy++) {
                for (int cx = x0; cx <= x1; cx++) {
                    for (int cz = z0; cz <= z1; cz++) {
                        if (filled.at(cx, cy, cz)) {
                            up = Math.max(up, cy + tall);
                        } else if (cy > known && solid.at(cx, cy, cz)) {
                            return Double.NaN;
                        }
                    }
                }
            }
            if (up <= y + TOUCH) {
                return y;
            }
            if (up - now > MOST) {
                return Double.NaN;
            }
            y = up;
        }
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }

    /** Il peut être déplacé : ni en barque, ni à cheval, ni endormi. */
    static boolean free(Player player) {
        return !player.isInsideVehicle() && !player.isSleeping();
    }

    /** Le monte à cette hauteur. Les blocs viennent d'apparaître : son jeu les reçoit d'abord, sinon il s'y enfoncerait un instant. */
    static void raise(Player player, double feet) {
        Location to = player.getLocation();
        BoundingBox body = player.getBoundingBox();
        World world = player.getWorld();
        for (int x = floor(body.getMinX()); x < body.getMaxX(); x++) {
            for (int z = floor(body.getMinZ()); z < body.getMaxZ(); z++) {
                for (int y = floor(to.getY()); y < feet; y++) {
                    Block b = world.getBlockAt(x, y, z);
                    player.sendBlockChange(b.getLocation(), b.getBlockData());
                }
            }
        }
        to.setY(feet);
        player.setFallDistance(0);
        // une correction, pas un voyage : rien ne fête son départ ni son arrivée
        player.teleport(to, TeleportCause.UNKNOWN, Relative.VELOCITY_X, Relative.VELOCITY_Y, Relative.VELOCITY_Z, Relative.VELOCITY_ROTATION);
    }
}

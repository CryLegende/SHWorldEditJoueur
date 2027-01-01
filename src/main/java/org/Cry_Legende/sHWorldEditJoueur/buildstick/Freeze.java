package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerAbilities;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Un joueur qui reste sur place pendant que ses touches bougent ce qu'il tient. Son jeu se croit en vol, à vitesse nulle : rien ne change sur le serveur, qui lui
 * redit ses vraies capacités dès que c'est fini. Fil principal.
 */
final class Freeze {

    /** Son élan s'annule pendant tant de ticks, et ses capacités se redisent tous les tant de ticks : un autre plugin a pu lui rendre les vraies. */
    private static final int STOPS = 4, AGAIN = 20;
    /** En vol, le jeu élargit la vue de tant ; à pied, on le compense par la vitesse de marche, dont la vue dépend aussi. */
    private static final double WIDER = 1.1;

    private final Player player;
    private final User user;
    private boolean on;
    private int since;

    Freeze(Player player, User user) {
        this.player = player;
        this.user = user;
    }

    /** À chaque tick où ses touches sont prises. Faux : il tombe, ou quelque chose le porte ; elles sont encore pour lui. */
    boolean hold(int tick) {
        if (!on) {
            if (user == null || player.isInsideVehicle() || player.isGliding() || !player.isFlying() && !((Entity) player).isOnGround()) {
                return false;
            }
            on = true;
            since = tick;
        }
        int age = tick - since;
        List<PacketWrapper<?>> batch = new ArrayList<>(2);
        if (age < STOPS) {
            batch.add(new WrapperPlayServerEntityVelocity(player.getEntityId(), new Vector3d(0, 0, 0)));
        }
        if (age % AGAIN == 0) {
            boolean creative = player.getGameMode() == GameMode.CREATIVE;
            batch.add(new WrapperPlayServerPlayerAbilities(creative, true, false, creative, 0, walk()));
        }
        StickSight.send(player, user, batch);
        return true;
    }

    private float walk() {
        double walk = player.getWalkSpeed() / 2;
        AttributeInstance speed = player.getAttribute(Attribute.MOVEMENT_SPEED);
        if (player.isFlying() || speed == null || walk <= 0) {
            return (float) walk;
        }
        double wide = (speed.getValue() / walk + 1) / WIDER - 1;
        return (float) (wide > 0.1 ? speed.getValue() / wide : walk);
    }

    /** C'est fini : il bouge de nouveau. */
    void release() {
        if (on) {
            on = false;
            if (player.isConnected()) {
                // le serveur redit toutes ses capacités, telles qu'elles sont
                player.setFlySpeed(player.getFlySpeed());
            }
        }
    }
}

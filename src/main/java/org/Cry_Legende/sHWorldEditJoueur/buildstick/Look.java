package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.EntityEffect;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Ce qu'on voit d'un BuildStick dans la main, au-delà de son image : rien, sans SH3DItems. Avec lui, voir {@link Look3D}. */
class Look {

    /** Ses réglages ont changé. */
    void reload() {
    }

    /** Un clic droit ferait quelque chose maintenant : le modèle peut répondre sans attendre le serveur. Null : le BuildStick est rangé. */
    void ready(Player player, Boolean ready) {
    }

    /** Le modèle fait ce geste ; {@code force} : jusqu'où il s'avance. */
    void gesture(Player player, String gesture, double force) {
    }

    /** Ce qu'il porte : un bloc, et un verre autour (null : rien). */
    void carry(Player player, Material block, Material around) {
    }

    /** Sa dernière utilisation : à appeler juste avant que l'objet ne quitte la main. */
    void broken(Player player) {
        player.playEffect(EntityEffect.BREAK_EQUIPMENT_MAIN_HAND);
    }
}

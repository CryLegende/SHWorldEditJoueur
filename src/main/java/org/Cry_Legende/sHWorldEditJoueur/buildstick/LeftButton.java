package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Location;

/**
 * Le bouton gauche d'un joueur, d'après ce que dit son jeu, qui ne dit jamais « relâché ».
 *
 * <p>Tant qu'il le tient sur un bloc, son bras bouge à chaque tick de son jeu. Au premier, et à chaque bloc de plus sous le viseur, il dit aussi « je creuse » ; en quittant un
 * bloc, « j'arrête », puis « je creuse » dans le même tick s'il y en a un autre derrière. Son jeu annonce la fin de chacun de ses ticks : un tick où il s'arrête sans rien
 * reprendre, ou sans coup de bras, est celui où il a relâché le bouton, ou perdu tout bloc de vue. Revenu du vide sur le bloc qu'il avait quitté, il ne redit pas « je creuse » :
 * seul son bras bouge de nouveau ({@link #again}).
 *
 * <p>« Tenu » veut donc dire ici : tenu, sur un bloc. Dans le vide, personne ne peut le savoir ({@link StickSession}).
 *
 * <p>Écrit par le fil réseau de ce joueur ; {@link #again} vient du fil principal.
 */
final class LeftButton {

    /** Un jeu qui n'annonce pas la fin de ses ticks : sans nouvelles depuis tant de temps, il ne tient plus rien (ns). */
    private static final long QUIET = 250_000_000L;

    private volatile boolean down, digs, beaten;
    /** Son jeu annonce ses ticks ; la dernière fois qu'il a parlé de ce bouton. */
    private volatile boolean ticks;
    private volatile long heardAt;
    /** Ses yeux au dernier tick où il tenait un bloc, null : pas encore de tick. */
    private volatile Location eyes;

    /** « Je creuse ». Rend vrai si le bouton vient de s'enfoncer, faux s'il change seulement de bloc. */
    boolean start(long now) {
        boolean first = !down;
        if (first) {
            eyes = null;
        }
        heardAt = now;
        digs = beaten = down = true;
        return first;
    }

    /** « J'arrête ». Un « je creuse » peut suivre dans le même tick. Rend faux s'il avait commencé avec un autre objet en main : le serveur l'attend. */
    boolean stop() {
        digs = false;
        return down;
    }

    /** Son bras bouge. Faux : le bouton n'y est pour rien, ou il clique dans le vide. */
    boolean swing(long now) {
        if (!down) {
            return false;
        }
        heardAt = now;
        beaten = true;
        return true;
    }

    /** Son jeu finit un tick, les yeux là. Rend vrai s'il vient de quitter tout bloc : relâché, ou dans le vide. */
    boolean tick(Location now) {
        ticks = true;
        if (!down) {
            return false;
        }
        if (!digs || !beaten) {
            down = false;
            return true;
        }
        beaten = false;
        eyes = now;
        return false;
    }

    /** Il tenait toujours le bouton : son regard est revenu sur le bloc qu'il avait quitté. */
    void again(long now) {
        heardAt = now;
        digs = beaten = down = true;
    }

    void clear() {
        down = digs = false;
    }

    /** Il tient un bloc. */
    boolean down(long now) {
        return down && (ticks || digs && now - heardAt < QUIET);
    }

    Location eyes() {
        return eyes;
    }
}

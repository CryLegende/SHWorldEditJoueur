package org.Cry_Legende.sHWorldEditJoueur.buildstick;

/**
 * L'élan d'une main qui clique. Un clic vient de finir quelque chose, une zone posée ou un chantier effacé : redit au même endroit dans la foulée, il poserait ou enlèverait un bloc que
 * personne n'a demandé. Donné ailleurs, c'est un autre clic, si vite qu'il vienne.
 */
final class Momentum {

    /** Combien de ticks il dure, et de combien le regard peut trembler (cosinus de 2°). */
    private static final int LONG = 10;
    private static final double STILL = 0.99939;

    private int until = Integer.MIN_VALUE;
    private boolean left;
    private double[] look = {0, 0, 0};

    /** Un clic de ce bouton, donné en regardant par là, vient de finir quelque chose. */
    void done(int tick, boolean left, double[] look) {
        until = tick + LONG;
        this.left = left;
        this.look = look;
    }

    /** Il ne dure pas au-delà de ce tick : le clic suivant est attendu. */
    void until(int tick) {
        until = Math.min(until, tick);
    }

    /** Ce clic n'est que la suite de celui-là. */
    boolean takes(int tick, boolean left, double[] look) {
        return tick < until && left == this.left && look[0] * this.look[0] + look[1] * this.look[1] + look[2] * this.look[2] > STILL;
    }
}

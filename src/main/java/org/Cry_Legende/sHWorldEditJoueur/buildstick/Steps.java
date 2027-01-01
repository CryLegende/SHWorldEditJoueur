package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import java.util.Arrays;

/**
 * Les touches de déplacement d'un joueur, pendant qu'elles bougent ce qu'il tient au lieu de lui : une case par appui, puis d'autres tant qu'il en garde une
 * enfoncée. Chacune pousse là où elle l'aurait fait aller : devant lui, de côté, en haut ou en bas.
 *
 * <p>Les instants sont les ticks de son jeu. Son fil réseau dit ses touches, le fil principal prend les cases.
 */
final class Steps {

    static final int FORWARD = 0, BACK = 1, LEFT = 2, RIGHT = 3, UP = 4, DOWN = 5, KEYS = 6;
    /** Gardée enfoncée, une touche recommence après tant de ticks, puis tous les tant de ticks. */
    private static final int AGAIN = 7, EVERY = 3;
    /** Vers où mène « avancer » à chaque quart de tour, en x et en z : sud, ouest, nord, est. */
    private static final int[][] WAYS = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
    /** Il faut dépasser la diagonale de tant de degrés pour qu'« avancer » change d'axe : en regardant de travers, une touche garde son sens d'un appui à l'autre. */
    private static final double PAST = 10;

    /** Celles qui sont enfoncées, un bit chacune ; les cases qu'elles ont fait gagner et que personne n'a prises ; et quand chacune recommencera. */
    private int down;
    private final int[] due = new int[KEYS], next = new int[KEYS];

    Steps() {
        start();
    }

    /** Elles bougent ce qu'il tient à partir de maintenant. Celles qui étaient déjà enfoncées le faisaient avancer, lui : elles attendent d'être relâchées. */
    synchronized void start() {
        Arrays.fill(due, 0);
        Arrays.fill(next, Integer.MAX_VALUE);
    }

    /** Celles qui sont enfoncées à ce tick. */
    synchronized void keys(int now, int clock) {
        for (int k = 0; k < KEYS; k++) {
            boolean was = (down >> k & 1) != 0, is = (now >> k & 1) != 0;
            repeat(k, clock);
            if (is && !was) {
                due[k]++;
                next[k] = clock + AGAIN;
            } else if (!is) {
                next[k] = Integer.MAX_VALUE;
            }
        }
        down = now;
    }

    private void repeat(int k, int clock) {
        while (next[k] <= clock) {
            due[k]++;
            next[k] += EVERY;
        }
    }

    /** De combien de cases elles ont bougé ce qu'il tient depuis la dernière fois, en x, y et z. {@code quarter} : voir {@link #quarter}. */
    synchronized int[] take(int clock, int quarter) {
        int[] move = new int[3];
        for (int k = 0; k < KEYS; k++) {
            repeat(k, clock);
            int[] way = way(k, quarter);
            for (int i = 0; i < 3; i++) {
                move[i] += way[i] * due[k];
            }
            due[k] = 0;
        }
        return move;
    }

    /** Vers où pousse cette touche, en x, y et z. */
    static int[] way(int key, int quarter) {
        if (key >= UP) {
            return new int[] {0, key == UP ? 1 : -1, 0};
        }
        int[] way = WAYS[quarter + switch (key) {
            case FORWARD -> 0;
            case RIGHT -> 1;
            case BACK -> 2;
            default -> 3;
        } & 3];
        return new int[] {way[0], 0, way[1]};
    }

    /** L'axe du monde le plus proche de son regard, de 0 à 3 depuis le sud. {@code now} : celui d'avant, -1 s'il n'y en a pas. */
    static int quarter(float yaw, int now) {
        double off = ((yaw - now * 90.0) % 360 + 540) % 360 - 180;
        return now >= 0 && Math.abs(off) <= 45 + PAST ? now : Math.round(yaw / 90) & 3;
    }
}

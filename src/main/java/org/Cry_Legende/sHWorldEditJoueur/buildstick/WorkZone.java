package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.UUID;

/**
 * Une zone que le joueur dessine du regard : un rectangle, du bloc cliqué jusqu'où il regarde, dont il tire ensuite les bords et les faces.
 *
 * <p>Une seule règle : son coin est sous le viseur. S'il regarde le sol, elle est couchée ; plus haut, elle se dresse en mur, dans le plan qu'il voit le plus de
 * face. Un bloc plein arrête son regard, et la zone avec : elle ne passe ni derrière un mur, ni hors d'une pièce. Partie d'un mur, elle suit ce mur, ou se couche
 * devant lui quand il regarde à son pied.
 *
 * <p>Elle est à la place du bloc cliqué, ou contre sa face. Contre sa face, elle redescend dans le plan de ce bloc dès qu'il y manque des blocs : une plateforme
 * s'agrandit, un trou se bouche, un mur monte, d'où qu'il soit parti.
 *
 * <p>Ce qu'elle sait du monde passe par {@link View} ; le reste n'est que des nombres, {@code eye} l'œil du joueur et {@code look} où il regarde (de longueur 1).
 */
final class WorkZone {

    /** Le nombre de cases au plus. */
    static final int CELLS = 16384;
    /** Un sol devient un mur quand le regard le demande pendant tant de ticks, et un mur redevient un sol. */
    private static final int TO_WALL = 3, TO_FLOOR = 2;
    /** À plus de 3° sous l'horizon (sinus), il regarde le sol, même plus loin que son BuildStick ne porte. */
    private static final double DOWN = 0.054;
    /** Du bord d'un sol, il le prolonge au-dessus du vide jusqu'à 6° au-dessus de l'horizon (sinus) : rien, là, ne lui montre où est l'horizon. */
    private static final double RAISED = 0.105;
    /** À moins de 12° sous l'horizon (sinus), un regard qui monte de plus de 1,7° par tick va dresser un mur : il ne montre pas le bout du monde. */
    private static final double NEAR_HORIZON = -0.21, CLIMBS = 0.03;
    /** Immobile tant de ticks, une ligne au sol est voulue ; s'il lève les yeux dans les tant de ticks qui suivent, le mur se dresse sur elle. */
    private static final int CALM = 4, LATELY = 20;
    /** La part de cases libres qui la fait descendre dans le plan du bloc cliqué, et celle où elle y reste ; si le coin visé est libre, bien moins suffit. */
    private static final double HOLES = 0.12, STILL_HOLES = 0.09, CORNER = 0.03, STILL_CORNER = 0.02;
    /** Cases lues au plus pour en juger. */
    private static final int SAMPLE = 256;
    /** Un bord se prend jusqu'à tant de blocs vers l'intérieur, ou à cet angle près (radians) quand il est loin. */
    private static final double EDGE = 1.5, AIMED = 0.026;
    /** À côté d'elle, c'est encore son bord : toujours à tant de blocs, à tant s'il y a un bloc derrière, et à 4° près (cosinus) au-dessus du vide. */
    private static final double BESIDE = 0.3, OVER_SOLID = 0.5, OVER_VOID = 0.99756;

    /** Ce qu'une zone demande au monde pendant qu'elle se dessine. */
    interface View {
        /** Le premier bloc plein que touche ce regard avant {@code reach} ; null : aucun. L'herbe, les fleurs et les torches n'arrêtent rien. */
        Hit hit(double[] eye, double[] look, double reach);

        /** Cette case est vide, ou pleine d'eau, d'herbe, de neige : un bloc s'y poserait. */
        boolean free(int x, int y, int z);
    }

    /** Où un regard s'arrête : à quelle distance, l'axe de la face touchée, et de quel côté elle regarde (1 ou -1). */
    record Hit(double far, int axis, int sign) {
    }

    /** Où elle se met. */
    enum Place {
        /** À la place du bloc cliqué : remplacer, enlever. */
        IN,
        /** À la place du bloc cliqué, pour le compléter (une dalle sur la même dalle), ou le prolonger s'il manque des blocs dans son plan. */
        ADD,
        /** Contre sa face, ou dans son plan s'il y manque des blocs. */
        FILL,
        /** Contre sa face, toujours : un tapis ou une torche ont besoin de ce qui les porte. */
        ON;

        /** Devant la face cliquée. */
        boolean front() {
            return this == FILL || this == ON;
        }

        /** Dans le plan du bloc cliqué, dès qu'il y a de la place. */
        boolean fills() {
            return this == FILL || this == ADD;
        }
    }

    /** Ce qui l'a arrêtée avant le point regardé. */
    enum Cut {
        ISLAND, FAR
    }

    /**
     * Ce qui borne une zone.
     *
     * @param side  son plus long côté
     * @param reach jusqu'où porte le regard, en blocs
     * @param low   la hauteur du monde, comprise
     * @param high  sa limite haute, comprise
     * @param area  les bords de l'île {minX, minZ, maxX, maxZ}, null si l'on n'en connaît pas
     */
    record Limits(int side, double reach, int low, int high, int[] area) {
    }

    /**
     * Ce qu'il tient d'une zone : une de ses faces, et un bord ({@code a} ou {@code b}) ou un coin (les deux) de cette face, qu'il tire dans son plan. Au milieu,
     * il tire la face elle-même.
     *
     * @param face +x, -x, +y, -y, +z, -z
     * @param a    de quel côté sur le premier des deux autres axes ({@link #first}) : -1, 1, ou 0 s'il n'y tient rien ; {@code b} : sur le second
     */
    record Grip(int face, int a, int b) {
        boolean middle() {
            return a == 0 && b == 0;
        }

        int first() {
            return face / 2 == 0 ? 1 : 0;
        }

        int second() {
            return face / 2 == 2 ? 1 : 2;
        }
    }

    final UUID world;
    private final Limits limits;
    /** Le bloc cliqué, l'axe de sa face (0 : x, 1 : y, 2 : z), et de quel côté elle regarde (1 ou -1). */
    private final int[] clicked;
    private final int axis, sign;
    /** Où est vraiment cette face, le long de son axe : le dessus d'une dalle ou d'un tapis n'est pas celui d'un bloc entier. */
    private final double surface;
    /** La case devant cette face, comptée depuis le bloc cliqué : l'herbe qu'on enlève est elle-même devant le sol qui la porte. */
    private final int ahead;
    private final Place place;
    /** Un mur dressé depuis un sol, et l'axe qu'il coupe ; {@code turning} : depuis combien de ticks le regard demande l'inverse. */
    private boolean wall;
    private int wallAxis = -1, turning;
    /** La dernière ligne ou le dernier rectangle resté immobile au sol, et depuis combien de ticks. Si un mur s'y dresse : son axe et son bout. */
    private int[] rest;
    private int calm, since, line = -1, lineEnd;
    /** Contre un côté, regarder plus bas que la première rangée la couche ; faux quand le mur visé continue dessous : le regard le suit. */
    private final boolean lies;
    /** Couchée devant le côté cliqué. */
    private boolean out;
    /** Contre la face, mais redescendue dans le plan du bloc cliqué. */
    private boolean continues;
    /** Où il regardait au tick d'avant (hauteur), pour savoir s'il lève les yeux. */
    private double seen = Double.NaN;
    private Cut cut;
    /** La première case, et celle d'en face. */
    private final int[] start, end;
    final int[] min = new int[3], max = new int[3];

    /** Ce qu'il tient, où il l'a pris, et la zone d'alors. */
    private Grip held;
    private double[] grip;
    private int[] heldMin, heldMax, heldAt;
    /** La face est bien en face de lui : voir {@link #target}. */
    private boolean facing;

    /**
     * @param surface où est la face cliquée le long de son axe
     * @param plant   la case cliquée est ce qui pousse ou pend devant cette face, pas le bloc plein
     * @param lies    voir {@link #lies}
     */
    WorkZone(UUID world, int[] clicked, int axis, int sign, double surface, boolean plant, boolean lies, Place place, Limits limits) {
        this.world = world;
        this.clicked = clicked;
        this.axis = axis;
        this.sign = sign;
        this.surface = surface;
        this.ahead = plant ? 0 : sign;
        this.lies = lies;
        this.place = place;
        this.limits = limits;
        start = clicked.clone();
        if (place.front()) start[axis] += ahead;
        end = start.clone();
        box();
    }

    /** Une copie qui ne changera plus, pour la montrer depuis un autre fil : ses mesures et ses faces seulement. */
    WorkZone frozen() {
        WorkZone z = new WorkZone(world, clicked.clone(), axis, sign, surface, ahead == 0, lies, place, limits);
        System.arraycopy(start, 0, z.start, 0, 3);
        System.arraycopy(end, 0, z.end, 0, 3);
        System.arraycopy(min, 0, z.min, 0, 3);
        System.arraycopy(max, 0, z.max, 0, 3);
        return z;
    }

    private void box() {
        for (int i = 0; i < 3; i++) {
            min[i] = Math.min(start[i], end[i]);
            max[i] = Math.max(start[i], end[i]);
        }
    }

    // ------------------------------------------------------------------ ses mesures

    int side(int i) {
        return max[i] - min[i] + 1;
    }

    int cells() {
        return side(0) * side(1) * side(2);
    }

    int longest() {
        return Math.max(side(0), Math.max(side(1), side(2)));
    }

    /** « 24 × 16 », « 24 × 16 × 5 » : au sol d'abord, la hauteur à la fin. */
    String sizes() {
        StringBuilder s = new StringBuilder();
        for (int i : new int[] {0, 2, 1}) if (side(i) > 1) s.append(s.isEmpty() ? "" : " × ").append(side(i));
        return s.isEmpty() ? "1" : s.toString();
    }

    /** À quelle distance de la zone se tient ce point ; 0 : dedans. */
    double distance(double[] p) {
        double d = 0;
        for (int i = 0; i < 3; i++) {
            double a = Math.max(0, Math.max(min[i] - p[i], p[i] - max[i] - 1));
            d += a * a;
        }
        return Math.sqrt(d);
    }

    /** D'où part le travail, et jusqu'où il va : deux coins opposés, le premier du côté de la première case. */
    int[] first() {
        int[] c = new int[3];
        for (int i = 0; i < 3; i++) c[i] = Math.abs(start[i] - min[i]) <= Math.abs(start[i] - max[i]) ? min[i] : max[i];
        return c;
    }

    int[] last() {
        int[] c = first();
        for (int i = 0; i < 3; i++) c[i] = c[i] == min[i] ? max[i] : min[i];
        return c;
    }

    /** La case du coin qui suit le regard. */
    int[] end() {
        return end.clone();
    }

    /** Le milieu de la case où regarde celui qui dessine, ou le point qu'il a tiré, ramenés dans la zone. */
    double[] corner() {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) c[i] = Math.clamp(grip == null ? end[i] + 0.5 : grip[i], min[i] + 0.5, max[i] + 0.5);
        return c;
    }

    /** Elle est devant ses yeux : ni derrière lui, ni hors de son écran. */
    boolean seen(double[] eye, double[] look) {
        double[] near = new double[3], c = corner();
        for (int i = 0; i < 3; i++) near[i] = (min[i] + max[i] + 1) / 2.0;
        return toward(eye, look, c) > 0.86 || toward(eye, look, near) > 0.86;
    }

    /** Le cosinus de l'angle entre son regard et ce point. */
    private static double toward(double[] eye, double[] look, double[] p) {
        double dot = 0, n = 0;
        for (int i = 0; i < 3; i++) {
            double d = p[i] - eye[i];
            dot += d * look[i];
            n += d * d;
        }
        return n < 1e-6 ? 1 : dot / Math.sqrt(n);
    }

    /** Elle prolonge le bloc cliqué dans son propre plan, au lieu de se poser contre lui. */
    boolean continues() {
        return continues;
    }

    /** C'est un mur dressé depuis un sol. */
    boolean stands() {
        return wall;
    }

    /** Ce qui l'a arrêtée avant le point qu'il regarde, null : rien. */
    Cut cut() {
        return cut;
    }

    // ------------------------------------------------------------------ dessiner

    static double[] eye(Location l) {
        return new double[] {l.getX(), l.getY(), l.getZ()};
    }

    static double[] look(Location l) {
        Vector v = l.getDirection();
        return new double[] {v.getX(), v.getY(), v.getZ()};
    }

    /** Le coin d'en face suit le regard. À appeler à chaque tick ; rend vrai si la zone a changé. */
    boolean draw(double[] eye, double[] look, View view) {
        int[] a = min.clone(), b = max.clone();
        Hit hit = view.hit(eye, look, limits.reach);
        Cut before = cut;
        cut = null;
        if (!(axis == 1 ? fromFloor(eye, look, hit, view) : fromSide(eye, look, hit))) {
            cut = before;
            return false;
        }
        level(view);
        box();
        return !Arrays.equals(a, min) || !Arrays.equals(b, max);
    }

    /** Partie d'un sol (ou d'un plafond) : couchée, ou dressée en mur. Rend faux tant que le regard ne dit rien de net : elle reste comme elle est. */
    private boolean fromFloor(double[] eye, double[] look, Hit hit, View view) {
        int says = says(eye, look, hit, view);
        boolean climbs = (look[1] - seen) * sign > CLIMBS && look[1] * sign > NEAR_HORIZON;
        seen = look[1];
        since++;
        if (says != 0 && says > 0 != wall) {
            if (++turning < (wall ? TO_FLOOR : TO_WALL)) return false;
            wall = !wall;
            if (wall) stand();
        } else if (!wall && climbs) {
            // il lève les yeux vers un mur : le sol l'attend où il en était, sans filer jusqu'à l'horizon
            turning = 0;
            return false;
        }
        turning = 0;
        return wall ? raise(eye, look, hit) : spread(eye, look, hit);
    }

    /** Ce que demande son regard : 1, un mur ; -1, un sol ; 0, l'un comme l'autre. */
    private int says(double[] eye, double[] look, Hit hit, View view) {
        double high = (eye[1] - surface) * sign, falls = -look[1] * sign;
        if (high <= 0) return 0;
        double far = falls > 0 ? high / falls : Double.POSITIVE_INFINITY;
        if (hit != null && hit.far < far - 0.05) {
            // un bloc se dresse là : à son pied c'est encore le sol, et son dessus en est un aussi ; plus haut, un mur
            double h = high - falls * hit.far;
            return hit.axis == 1 && hit.sign == sign || h < 1 ? -1 : h > 1.1 ? 1 : 0;
        }
        if (far <= limits.reach || falls > DOWN) return -1;
        if (brink(look, view)) return falls > -0.85 * RAISED ? -1 : falls < -RAISED ? 1 : 0;
        return falls > 0.85 * DOWN ? 0 : 1;
    }

    /** Le bloc cliqué est au bord, et il regarde de ce côté du vide. */
    private boolean brink(double[] look, View view) {
        double flat = Math.hypot(look[0], look[2]);
        for (int i = 0; place.fills() && i <= 2; i += 2) {
            if (Math.abs(look[i]) > 0.35 * flat) {
                int[] c = clicked.clone();
                c[i] += look[i] > 0 ? 1 : -1;
                if (view.free(c[0], c[1], c[2])) return true;
            }
        }
        return false;
    }

    /** Couchée sur le sol. */
    private boolean spread(double[] eye, double[] look, Hit hit) {
        begin(place.front());
        int x = end[0], z = end[2];
        double[] p = meet(eye, look, 1, surface, hit);
        end[1] = start[1];
        end[0] = follow(0, p, hit);
        end[2] = follow(2, p, hit);
        calm = x == end[0] && z == end[2] ? calm + 1 : 0;
        if (calm >= CALM) {
            rest = end.clone();
            since = 0;
        }
        return true;
    }

    /** La première case : le bloc cliqué, ou celle devant sa face. */
    private void begin(boolean front) {
        System.arraycopy(clicked, 0, start, 0, 3);
        if (front) start[axis] += ahead;
    }

    /** Il lève les yeux : la ligne qu'il vient de tracer au sol portera le mur. Sinon il fera face au joueur. */
    private void stand() {
        wallAxis = line = -1;
        if (rest == null || since > LATELY) return;
        int dx = Math.abs(rest[0] - clicked[0]), dz = Math.abs(rest[2] - clicked[2]);
        if (Math.min(dx, dz) > 0 || Math.max(dx, dz) < 2) return;
        line = dx > 0 ? 0 : 2;
        lineEnd = rest[line];
    }

    /** Dressée en mur sur le sol. Rend faux s'il regarde là où aucun mur ne passe. */
    private boolean raise(double[] eye, double[] look, Hit hit) {
        int cuts = line >= 0 ? 2 - line : facing(eye, look, hit), along = 2 - cuts;
        if (cuts < 0) return false;
        wallAxis = cuts;
        // il se dresse sur son sol ; la dalle qu'il complète en est la première rangée
        begin(place != Place.ADD);
        end[cuts] = start[cuts];
        double plane = clicked[cuts] + 0.5, t = (plane - eye[cuts]) / look[cuts];
        double[] p;
        if (line >= 0 && (!(t > 0) || t > limits.reach || Math.abs(look[cuts]) < 0.08 * Math.hypot(look[0], look[2]))) {
            // vue par la tranche : sa longueur ne bouge plus, sa hauteur suit au-dessus de son bout
            double far = Math.hypot(plane - eye[cuts], lineEnd + 0.5 - eye[along]) / Math.max(1e-6, Math.hypot(look[0], look[2]));
            p = new double[] {0, eye[1] + look[1] * Math.min(far, hit == null ? limits.reach : hit.far), 0};
            p[along] = lineEnd + 0.5;
        } else {
            p = meet(eye, look, cuts, plane, hit);
        }
        end[along] = follow(along, p, hit);
        end[1] = follow(1, p, hit);
        if ((end[1] - start[1]) * sign < 0) end[1] = start[1];
        return true;
    }

    /** L'axe que coupe le mur : de ceux que son regard traverse devant lui, celui qu'il voit le plus de face. -1 : aucun. */
    private int facing(double[] eye, double[] look, Hit hit) {
        double x = faced(eye, look, 0, hit), z = faced(eye, look, 2, hit);
        // il ne change de sens que nettement
        if (wallAxis == 0) x *= 1.25;
        if (wallAxis == 2) z *= 1.25;
        return x == 0 && z == 0 ? -1 : x > z ? 0 : 2;
    }

    private double faced(double[] eye, double[] look, int i, Hit hit) {
        double t = (clicked[i] + 0.5 - eye[i]) / look[i];
        return !(t > 0) || t > limits.reach ? 0 : hit != null && hit.far < t - 0.6 ? Math.abs(look[i]) / 2 : Math.abs(look[i]);
    }

    /** Partie d'un côté : dans le plan de ce mur, ou couchée devant lui. */
    private boolean fromSide(double[] eye, double[] look, Hit hit) {
        boolean before = out;
        out = place.front() && lies && below(eye, look);
        begin(place.front());
        if (out && !before) System.arraycopy(start, 0, end, 0, 3);
        if (!out) {
            double[] p = meet(eye, look, axis, surface, hit);
            for (int i = 0; i < 3; i++) end[i] = i == axis ? start[i] : follow(i, p, hit);
            return true;
        }
        end[1] = start[1];
        // le regard ne descend plus jusque là : le coin l'attend où il en était
        if (!((clicked[1] - eye[1]) / look[1] > 0)) return true;
        double[] p = meet(eye, look, 1, clicked[1], hit);
        end[0] = follow(0, p, hit);
        end[2] = follow(2, p, hit);
        if ((end[axis] - start[axis]) * sign < 0) end[axis] = start[axis];
        return true;
    }

    /** Vu d'en haut, son regard passe sous la première rangée du côté cliqué, ou ne le croise plus : il regarde devant ce côté. */
    private boolean below(double[] eye, double[] look) {
        if (eye[1] < clicked[1]) return false;
        // il a avancé jusque derrière cette face
        if ((eye[axis] - surface) * sign <= 0) return true;
        double t = (surface - eye[axis]) / look[axis];
        return !(t > 0) || eye[1] + look[1] * t < clicked[1] - 0.05;
    }

    /** Où son regard arrive dans ce plan ; devant le bloc plein qui l'arrête avant ; au plus loin de ce côté s'il n'y arrive pas. */
    private double[] meet(double[] eye, double[] look, int axis, double plane, Hit hit) {
        double t = (plane - eye[axis]) / look[axis];
        boolean beyond = !(t > 0) || t > limits.reach;
        if (beyond) t = limits.reach;
        boolean stopped = hit != null && hit.far < t - 0.02;
        if (stopped) t = hit.far;
        else if (beyond) cut = Cut.FAR;
        double[] p = {eye[0] + look[0] * t, eye[1] + look[1] * t, eye[2] + look[2] * t};
        // du côté libre de la face touchée
        if (stopped) p[hit.axis] += hit.sign * 0.01;
        return p;
    }

    /**
     * Dans le plan du bloc cliqué, combien de cases sont libres ? S'il y en a assez, c'est là que vont les blocs ; sinon, une couche de plus par-dessus. Un mur
     * dressé regarde sa seule rangée du bas : à côté d'un bloc seul, il part du même sol que lui.
     */
    private void level(View view) {
        boolean was = continues;
        continues = false;
        if (!place.fills() || out) return;
        int u = wall ? 2 - wallAxis : axis == 0 ? 1 : 0, v = wall ? wallAxis : axis == 2 ? 1 : 2;
        double free = free(view, u, v);
        int[] c = end.clone();
        c[axis] = clicked[axis];
        boolean corner = view.free(c[0], c[1], c[2]);
        if (free < (corner ? was ? STILL_CORNER : CORNER : was ? STILL_HOLES : HOLES)) return;
        continues = true;
        start[axis] = clicked[axis];
        if (wall) return;
        end[axis] = clicked[axis];
        trim(view, u, v);
        trim(view, v, u);
    }

    /** La part de cases libres du rectangle, au niveau du bloc cliqué : toutes s'il est petit, sinon assez, bien réparties. */
    private double free(View view, int u, int v) {
        int lowU = Math.min(start[u], end[u]), lowV = Math.min(start[v], end[v]), wide = Math.abs(end[u] - start[u]) + 1, deep = wall ? 1 : Math.abs(end[v] - start[v]) + 1;
        int all = wide * deep, read = Math.min(all, SAMPLE), free = 0;
        int[] c = clicked.clone();
        for (int k = 0; k < read; k++) {
            // une suite qui couvre un carré sans motif ni trou
            double a = (0.5 + k * 0.7548776662466927) % 1, b = (0.5 + k * 0.5698402909980532) % 1;
            c[u] = lowU + (all == read ? k % wide : (int) (a * wide));
            if (!wall) c[v] = lowV + (all == read ? k / wide : (int) (b * deep));
            if (view.free(c[0], c[1], c[2])) free++;
        }
        return (double) free / read;
    }

    /** Les rangs déjà pleins du côté du départ n'en font pas partie : ses mesures sont celles de ce qui s'ajoute. */
    private void trim(View view, int k, int other) {
        int from = start[k], way = Integer.signum(end[k] - from), low = Math.min(start[other], end[other]), high = Math.max(start[other], end[other]), read = 0;
        int[] c = clicked.clone();
        for (; start[k] != end[k]; start[k] += way) {
            c[k] = start[k];
            for (c[other] = low; c[other] <= high; c[other]++) {
                if (view.free(c[0], c[1], c[2])) return;
                if (++read > SAMPLE) {
                    start[k] = from;
                    return;
                }
            }
        }
    }

    /** La case où est ce point, le long de cet axe. Une case n'est quittée que lorsque le regard a nettement franchi son bord, ou touche un bloc plein. */
    private int follow(int i, double[] p, Hit hit) {
        int from = Math.clamp(end[i], start[i] - limits.side + 1, start[i] + limits.side - 1);
        boolean stopped = hit != null && hit.axis == i;
        int n = !stopped && p[i] > from - 0.10 && p[i] < from + 1.10 ? from : Math.clamp((int) Math.floor(p[i]), start[i] - limits.side + 1, start[i] + limits.side - 1);
        return bound(i, n, start[i]);
    }

    /** Ni hors du monde, ni hors de l'île ; la case {@code from} reste permise où qu'elle soit. */
    private int bound(int i, int n, int from) {
        if (i == 1) return Math.clamp(n, Math.min(from, limits.low), Math.max(from, limits.high));
        if (limits.area == null) return n;
        int in = Math.clamp(n, Math.min(from, limits.area[i == 0 ? 0 : 1]), Math.max(from, limits.area[i == 0 ? 2 : 3]));
        if (in != n) cut = Cut.ISLAND;
        return in;
    }

    // ------------------------------------------------------------------ l'étirer

    /**
     * Ce qu'il prendrait en la regardant là. À côté d'elle mais tout près, c'est encore son bord.
     *
     * @param before la distance du bloc qu'il vise, infinie s'il n'en vise aucun
     * @return null s'il regarde ailleurs, ou si un bloc la cache
     */
    Grip grip(double[] eye, double[] look, double before) {
        int f = face(eye, look, before);
        if (f >= 0) return on(f, eye, look);
        Grip best = null;
        double closest = -1;
        for (int i = 0; i < 3; i++) {
            boolean high = eye[i] > max[i] + 1;
            double t = ((high ? max[i] + 1 : min[i]) - eye[i]) / look[i];
            if (!high && eye[i] >= min[i] || !(t > 0) || t > before) continue;
            double beside = 0;
            double[] near = new double[3];
            for (int k = 0; k < 3; k++) {
                double p = eye[k] + look[k] * t;
                near[k] = Math.clamp(p, min[k], max[k] + 1);
                if (k != i) beside = Math.max(beside, Math.abs(p - near[k]));
            }
            double angle = toward(eye, look, near);
            if (angle > closest && (beside <= BESIDE || angle > OVER_VOID && (Double.isInfinite(before) || beside <= OVER_SOLID))) {
                closest = angle;
                best = on(i * 2 + (high ? 0 : 1), eye, look);
            }
        }
        return best;
    }

    /** Ce qui compte d'un déplacement le long de cet axe, vu par lui : presque rien quand il regarde dans ce sens. */
    private static double across(double look) {
        return Math.sqrt(Math.max(1e-6, 1 - look * look));
    }

    private Grip on(int face, double[] eye, double[] look) {
        int i = face / 2;
        double t = ((face % 2 == 0 ? max[i] + 1 : min[i]) - eye[i]) / look[i];
        Grip g = new Grip(face, 0, 0);
        return new Grip(face, near(g.first(), eye, look, t), near(g.second(), eye, look, t));
    }

    /** Près de quel bord de cet axe il regarde. Sur une seule rangée, il n'y a pas de bord à prendre, sauf s'il vise à côté. */
    private int near(int k, double[] eye, double[] look, double t) {
        double p = eye[k] + look[k] * t;
        int n = side(k);
        double m = n < 2 ? 0 : n < 5 ? 0.3 * n : Math.clamp(AIMED * t / across(look[k]), EDGE, Math.max(EDGE, n / 3.0));
        return p < min[k] + m ? -1 : p > max[k] + 1 - m ? 1 : 0;
    }

    /** La plus grande des faces tournées vers lui. */
    int front(double[] eye) {
        int best = 2, area = 0;
        for (int i = 0; i < 3; i++) {
            int a = cells() / side(i);
            boolean high = eye[i] > max[i] + 1;
            if (a > area && (high || eye[i] < min[i])) {
                area = a;
                best = i * 2 + (high ? 0 : 1);
            }
        }
        return best;
    }

    /** La face par où entre son regard (par où il sort, s'il est dedans), avant cette distance ; -1 : il regarde à côté. */
    private int face(double[] eye, double[] look, double before) {
        double in = Double.NEGATIVE_INFINITY, out = Double.POSITIVE_INFINITY;
        int enter = -1, leave = -1;
        for (int i = 0; i < 3; i++) {
            double a = min[i] - 0.02 - eye[i], b = max[i] + 1.02 - eye[i];
            if (Math.abs(look[i]) < 1e-9) {
                if (a > 0 || b < 0) return -1;
                continue;
            }
            double near = (look[i] > 0 ? a : b) / look[i], far = (look[i] > 0 ? b : a) / look[i];
            if (near > in) {
                in = near;
                enter = i * 2 + (look[i] > 0 ? 1 : 0);
            }
            if (far < out) {
                out = far;
                leave = i * 2 + (look[i] > 0 ? 0 : 1);
            }
        }
        if (in > out || out < 0 || in > before) return -1;
        return in > 0 ? enter : leave;
    }

    /** Il la prend par là. */
    void take(Grip g, double[] eye, double[] look) {
        held = g;
        int i = g.face / 2;
        double[] p = meet(eye, look, i, g.face % 2 == 0 ? max[i] + 1 : min[i], null);
        for (int k = 0; k < 3; k++) p[k] = Math.clamp(p[k], min[k], max[k] + 1);
        grip = p;
        heldMin = min.clone();
        heldMax = max.clone();
        heldAt = new int[3];
        for (int k = 0; k < 3; k++) heldAt[k] = Math.clamp((int) Math.floor(p[k]), min[k], max[k]);
        at = heldAt.clone();
        facing = i != 1 && Math.abs(look[i]) > 0.9 && eye[1] > min[1] + 0.2;
        cut = null;
    }

    /** La case de la face que montre son regard, pendant qu'il en tire un bord. */
    private int[] at;

    /** Ce qu'il tient suit son regard. À appeler à chaque tick ; rend vrai si la zone a changé. */
    boolean pull(double[] eye, double[] look, View view) {
        cut = null;
        if (held.middle()) return thicken(eye, look);
        int i = held.face / 2;
        double[] p = meet(eye, look, i, held.face % 2 == 0 ? heldMax[i] + 1 : heldMin[i], view.hit(eye, look, limits.reach));
        boolean changed = slide(held.first(), held.a, p) | slide(held.second(), held.b, p);
        grip = p;
        return changed;
    }

    /**
     * Ce bord va où il regarde ; celui d'en face ne bouge pas, et s'il passe de l'autre côté, la zone aussi. Pris un peu en dedans, il ne rentre pas avant que le
     * regard n'ait lui-même reculé.
     */
    private boolean slide(int k, int side, double[] p) {
        if (side == 0) return false;
        if (p[k] <= at[k] - 0.10 || p[k] >= at[k] + 1.10) at[k] = (int) Math.floor(p[k]);
        int edge = side > 0 ? heldMax[k] : heldMin[k], base = side > 0 ? heldMin[k] : heldMax[k], from = heldAt[k];
        int to = (at[k] - edge) * side >= 0 ? at[k] : (at[k] - from) * side >= 0 ? edge : at[k] + edge - from;
        return reach(k, base, to - base);
    }

    /** Cet axe va de {@code base} jusqu'à {@code k} cases plus loin, autant que ses bornes le permettent. */
    private boolean reach(int i, int base, int k) {
        int flat = cells() / side(i), most = Math.max(0, Math.min(limits.side, CELLS / flat) - 1);
        int far = bound(i, base + Math.clamp(k, -most, most), base), a = Math.min(base, far), b = Math.max(base, far);
        if (a == min[i] && b == max[i]) return false;
        min[i] = a;
        max[i] = b;
        return true;
    }

    /** La face tenue suit le regard, le long de son axe. Passée de l'autre côté, elle creuse au lieu de monter : la rangée d'en face reste toujours dans la zone. */
    private boolean thicken(double[] eye, double[] look) {
        int i = held.face / 2;
        boolean high = held.face % 2 == 0;
        double v = target(eye, look, i, high);
        if (Double.isNaN(v)) return false;
        double from = high ? heldMax[i] + 1 : heldMin[i];
        v = Math.clamp(v, Math.min(from, eye[i] - limits.reach), Math.max(from, eye[i] + limits.reach));
        // la rangée qui ne bouge pas, et de combien elle s'épaissit, de quel côté
        int base = high ? heldMin[i] : heldMax[i];
        double up = v - (base + 1), down = base - v;
        int now = max[i] - base > 0 ? max[i] - base : min[i] - base;
        double wants = up > 0 ? up : down > 0 ? -down : 0;
        return reach(i, base, Math.abs(wants - now) < 0.62 ? now : (int) Math.rint(wants));
    }

    /** Où le regard veut cette face, le long de son axe. NaN : il ne le dit pas. */
    private double target(double[] eye, double[] look, int i, boolean high) {
        double from = high ? heldMax[i] + 1 : heldMin[i];
        // de face, un regard ne dit pas de combien un mur s'avance : le joueur montre le sol où il doit venir
        if (facing) {
            if (look[1] > -0.02) return from;
            double p = eye[i] + look[i] * (heldMin[1] - eye[1]) / look[1];
            return high ? Math.max(from, p) : Math.min(from, p);
        }
        // sinon, le point de l'axe qui passe par la prise le plus proche de son regard
        double b = look[i], denom = 1 - b * b;
        if (denom < 0.004) return Double.NaN;
        double dw = 0;
        for (int k = 0; k < 3; k++) dw += look[k] * (grip[k] - eye[k]);
        double s = (b * dw - (grip[i] - eye[i])) / denom;
        // le regard passe derrière lui : au plus loin de ce côté
        if (dw + s * b <= 0) return b > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return grip[i] + s;
    }

    /** Ce qu'il en tient en ce moment : un bord tiré plus loin que celui d'en face est passé de l'autre côté. */
    Grip holds() {
        return new Grip(held.face, side(held.first(), held.a), side(held.second(), held.b));
    }

    private int side(int k, int side) {
        return side == 0 ? 0 : (side > 0 ? heldMin[k] == max[k] : heldMax[k] == min[k]) && min[k] != max[k] ? -side : side;
    }

    /** Il la lâche. */
    void drop() {
        held = null;
    }
}

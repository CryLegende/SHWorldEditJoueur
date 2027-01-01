package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.UUID;

/**
 * Une zone que le joueur dessine du regard : un rectangle, du bloc cliqué jusqu'où il regarde, dont il tire ensuite les bords et les faces.
 *
 * <p>Une seule règle : son coin est sous le viseur. S'il regarde le sol, elle est couchée, même quand il le regarde plus loin qu'elle ne va ; plus haut, elle se
 * dresse en mur, dans le plan qu'il voit le plus de face, ou jusqu'au mur qu'il vise s'il est dans l'alignement. Un bloc plein arrête son regard, et la zone avec :
 * elle ne passe ni derrière un mur, ni hors d'une pièce. Partie d'un côté, elle suit ce mur tant qu'il le regarde ; sinon elle en sort et va jusqu'au bloc qu'il
 * vise, couchée s'il est à la même hauteur, debout sinon : une poutre, une porte, un plafond vu de l'intérieur. Partie du bout d'un mur, elle l'allonge.
 *
 * <p>Vu d'en haut, un regard touche toujours le sol : il ne demande jamais de mur. Une touche le dresse, ou le couche ({@link #flip}).
 *
 * <p>Elle est à la place du bloc cliqué, ou contre sa face. Contre sa face, elle redescend dans le plan de ce bloc dès qu'il y manque des blocs : une plateforme
 * s'agrandit, un trou se bouche, un mur monte, d'où qu'il soit parti.
 *
 * <p>Ce qu'elle sait du monde passe par {@link View} ; le reste n'est que des nombres, {@code eye} l'œil du joueur et {@code look} où il regarde (de longueur 1).
 */
final class WorkZone {

    /** Un sol devient un mur quand le regard le demande pendant tant de ticks, et un mur redevient un sol. */
    private static final int TO_WALL = 3, TO_FLOOR = 2;
    /** À plus de 3° sous l'horizon (sinus), il regarde le sol, même plus loin que son BuildStick ne porte. */
    private static final double DOWN = 0.054;
    /** Du bord d'un sol, il le prolonge au-dessus du vide jusqu'à 6° au-dessus de l'horizon (sinus) : rien, là, ne lui montre où est l'horizon. */
    private static final double RAISED = 0.105;
    /** Jusqu'où l'on cherche ce qu'il regarde au-delà de sa portée, en blocs : un vrai sol, elle reste couchée et s'arrête où elle peut. */
    private static final double SEES = 64;
    /** Arrêté au loin sur un rectangle (à plus de cette part de sa portée), il peut passer jusqu'à 1,5° au-dessus de l'horizon (sinus) sans que rien ne se dresse. */
    private static final double DISTANT = 0.6, PASSES = 0.026;
    /** À moins de 12° sous l'horizon (sinus), un regard qui monte de plus de 1,7° par tick va dresser un mur : il ne montre pas le bout du monde. */
    private static final double NEAR_HORIZON = -0.21, CLIMBS = 0.03;
    /** Immobile tant de ticks, une ligne au sol est voulue ; s'il lève les yeux dans les tant de ticks qui suivent, le mur se dresse sur elle. */
    private static final int CALM = 4, LATELY = 20;
    /** La part de cases libres qui la fait descendre dans le plan du bloc cliqué, et celle où elle y reste ; si le coin visé est libre, bien moins suffit. */
    private static final double HOLES = 0.12, STILL_HOLES = 0.09, CORNER = 0.03, STILL_CORNER = 0.02;
    /** Viser un bloc à une case près de l'alignement compte plus que passer dans le vide : entre 1 et 2. */
    private static final double AIR = 1.2;
    /** De face, lever les yeux enfonce la face tenue : d'une rangée tous les tant de radians, passé les premiers. */
    private static final double DEEPER = Math.toRadians(2.5), LIFTS = Math.toRadians(2);
    /** À moins de 12° de la verticale (sinus), il regarde le ciel ou ses pieds. */
    private static final double STEEP = 0.978;
    /** Cases lues au plus pour en juger. */
    private static final int SAMPLE = 256;
    /** Un bord se prend jusqu'à tant de blocs vers l'intérieur, ou à cet angle près (radians) quand il est loin. */
    private static final double EDGE = 1.5, AIMED = 0.026;
    /** Un mur se regarde souvent un peu sous les yeux, et c'est lui qu'on veut : son pied ne se prend que tout en bas, sur ce tiers de la largeur d'un bord. */
    private static final double FOOT = 1 / 3.0;
    /** Un côté qui lui apparaît sur plus de cinq degrés (cosinus) se vise lui-même. */
    private static final double SEEN = 0.9962;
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

    /** Ce qui l'a arrêtée avant le point regardé : le bord de l'île, la portée du BuildStick, ou elle est déjà aussi grande que possible. */
    enum Cut {
        ISLAND, FAR, FULL
    }

    /**
     * Ce qui borne une zone.
     *
     * @param side  son plus long côté
     * @param cells le nombre de cases au plus
     * @param reach jusqu'où porte le regard devant lui, en blocs ; vers le haut et vers le bas, rien ne l'arrête
     * @param low   la hauteur du monde, comprise
     * @param high  sa limite haute, comprise
     * @param area  les bords de l'île {minX, minZ, maxX, maxZ}, null si l'on n'en connaît pas
     */
    record Limits(int side, int cells, double reach, int low, int high, int[] area) {
    }

    /**
     * Par où il tient une zone : une de ses faces, et un bord ({@code a} ou {@code b}) ou un coin (les deux) de cette face, qu'il tire dans son plan. Au milieu,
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

        /** Les faces qu'il déplace en tirant par là, un bit chacune : celle qu'il vise, ou celles qui touchent ce bord ou ce coin. */
        int moves() {
            return middle() ? 1 << face : side(first(), a) | side(second(), b);
        }

        private static int side(int k, int way) {
            return way == 0 ? 0 : 1 << k * 2 + (way > 0 ? 0 : 1);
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
    /** L'axe que coupe son plan : elle est couchée (1), ou debout. {@code turning} : depuis combien de ticks le regard en demande un autre. */
    private int cuts, turning;
    /** Où est ce plan le long de cet axe : le coin y suit le regard, et ses bords s'y tirent ensuite. */
    private double plane;
    /** La dernière ligne ou le dernier rectangle resté immobile au sol, et depuis combien de ticks. Si un mur s'y dresse : son axe et son bout. */
    private int[] rest;
    private int calm, since, line = -1, lineEnd;
    /** Ce qu'il a demandé d'une touche, quoi que dise son regard : un mur (1), un sol (-1), rien (0). */
    private int forced;
    /** D'un côté, passer sous la première rangée la couche ; faux quand le mur visé continue dessous : le regard le suit. */
    private final boolean lies;
    /** C'est le bout d'un mur qu'il a cliqué : voir {@link #end}. {@code looked} : on l'a déjà regardé. */
    private boolean ends, looked;
    /** Contre la face, mais redescendue dans le plan du bloc cliqué. */
    private boolean continues;
    /** Où il regardait au tick d'avant (hauteur), pour savoir s'il lève les yeux. */
    private double seen = Double.NaN;
    private Cut cut;
    /** L'axe de la face du bloc qui vient d'arrêter le regard, -1 : aucun. */
    private int stoppedBy = -1;
    /** La première case, et celle d'en face. */
    private final int[] start, end;
    final int[] min = new int[3], max = new int[3];

    /** Ce qu'il tient, où il l'a pris, et la zone d'alors. */
    private Grip held;
    private double[] grip;
    private int[] heldMin, heldMax, heldAt;
    /** La face est bien en face de lui : voir {@link #target} ; {@code outside} : et il était devant elle, pas dans la zone. */
    private boolean facing, outside;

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
        cuts = axis;
        plane = surface;
        box();
    }

    /** Une copie qui ne changera plus, pour la montrer depuis un autre fil : ses mesures et ses faces seulement. */
    WorkZone frozen() {
        WorkZone z = new WorkZone(world, clicked.clone(), axis, sign, surface, ahead == 0, lies, place, limits);
        System.arraycopy(start, 0, z.start, 0, 3);
        System.arraycopy(end, 0, z.end, 0, 3);
        System.arraycopy(min, 0, z.min, 0, 3);
        System.arraycopy(max, 0, z.max, 0, 3);
        z.cuts = cuts;
        z.plane = plane;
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
        if (held != null && held.middle()) {
            // l'épaisseur : du côté qui s'éloigne
            int i = held.face / 2;
            c[i] = (away() > 0 ? max[i] : min[i]) + 0.5;
        }
        return c;
    }

    /** De quel côté s'éloigne la face tenue : 1 vers le haut de son axe, -1 vers le bas. */
    private int away() {
        int i = held.face / 2, base = held.face % 2 == 0 ? heldMin[i] : heldMax[i];
        return min[i] == base && (max[i] != base || held.face % 2 == 0) ? 1 : -1;
    }

    /** Il tire sa zone vers le haut (1) ou vers le bas (-1) ; 0 : ni l'un ni l'autre. */
    int climbs() {
        return held != null && held.middle() && held.face / 2 == 1 && side(1) > 1 ? away() : 0;
    }

    /** Où lire l'étiquette quand le coin est trop loin : au bord de la zone le plus proche de lui, ou quelques pas devant lui s'il est contre elle. */
    double[] beside(double[] eye, double[] look) {
        double[] c = new double[3];
        double d = 0, flat = Math.max(1e-6, Math.hypot(look[0], look[2]));
        for (int i = 0; i < 3; i++) {
            c[i] = Math.clamp(eye[i], min[i] + 0.5, max[i] + 0.5);
            d += (c[i] - eye[i]) * (c[i] - eye[i]);
        }
        for (int i = 0; d < 9 && i <= 2; i += 2) c[i] = Math.clamp(eye[i] + look[i] / flat * 6, min[i] + 0.5, max[i] + 0.5);
        c[1] = Math.clamp(eye[1] + 1.2, min[1] + 0.5, max[1] + 1.35);
        return c;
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
        return axis == 1 && cuts != 1;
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

    /** Elle est debout : un mur, posé sur un sol ou parti d'un côté. Sortie d'un côté et d'un seul rang, c'est encore une rangée : sa touche la dressera. */
    boolean upright() {
        return cuts != 1 && (axis == 1 || cuts == axis && !ends || forced > 0 || side(1) > 1);
    }

    /** Il vient de la dresser, et n'a pas encore montré jusqu'où. */
    boolean waitsHeight() {
        return forced > 0 && side(1) == 1;
    }

    /**
     * Il la dresse en mur, ou la couche, où qu'il regarde ; elle le reste tant qu'il ne le redemande pas. Le mur suit le plus long côté de ce qu'il a dessiné, ou
     * celui dont il a cliqué le bout, et son coin d'en haut est là où passe le regard.
     */
    void flip() {
        forced = upright() ? -1 : 1;
        turning = TO_WALL;
        line = -1;
        int dx = Math.abs(end[0] - start[0]), dz = Math.abs(end[2] - start[2]);
        if (forced > 0 && (ends || dx != dz)) {
            line = ends ? axis : dx > dz ? 0 : 2;
            lineEnd = end[line];
        }
    }

    /** Le coin d'en face suit le regard. À appeler à chaque tick ; rend vrai si la zone a changé. */
    boolean draw(double[] eye, double[] look, View view) {
        if (!looked) {
            looked = true;
            ends = end(view);
        }
        int[] a = min.clone(), b = max.clone();
        Hit hit = view.hit(eye, look, limits.reach);
        Cut before = cut;
        cut = null;
        if (!(axis == 1 ? fromFloor(eye, look, hit, view) : fromSide(eye, look, hit))) {
            cut = before;
            return false;
        }
        level(view);
        fit();
        box();
        return !Arrays.equals(a, min) || !Arrays.equals(b, max);
    }

    /** Pas plus de cases qu'il n'en faut : le coin s'arrête avant, sur son plus long côté. */
    private void fit() {
        long all = 1;
        int longest = 0;
        for (int i = 0; i < 3; i++) {
            all *= Math.abs(end[i] - start[i]) + 1;
            if (Math.abs(end[i] - start[i]) > Math.abs(end[longest] - start[longest])) longest = i;
        }
        if (all <= limits.cells) return;
        int side = Math.abs(end[longest] - start[longest]) + 1, most = (int) Math.max(1, limits.cells / (all / side));
        end[longest] = start[longest] + Integer.signum(end[longest] - start[longest]) * (most - 1);
        cut = Cut.FULL;
    }

    /** Partie d'un sol (ou d'un plafond) : couchée, ou dressée en mur. Rend faux tant que le regard ne dit rien de net : elle reste comme elle est. */
    private boolean fromFloor(double[] eye, double[] look, Hit hit, View view) {
        int says = forced != 0 ? forced : says(eye, look, hit, view);
        boolean wall = cuts != 1, climbs = (look[1] - seen) * sign > CLIMBS && look[1] * sign > NEAR_HORIZON;
        seen = look[1];
        since++;
        if (says != 0 && says > 0 != wall) {
            if (++turning < (wall ? TO_FLOOR : TO_WALL)) return false;
            if (!wall && forced == 0) stand();
        } else if (!wall && climbs && forced == 0) {
            // il lève les yeux vers un mur : le sol l'attend où il en était, sans filer jusqu'à l'horizon
            turning = 0;
            return false;
        }
        if (says == 0 ? wall : says > 0) return raise(eye, look, hit, view, !wall);
        turning = 0;
        return spread(eye, look, hit);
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
        // un mur déjà dressé le reste
        if (falls > 0 && !crossing(look) && ground(eye, look, high, view)) return cuts == 1 ? -1 : 0;
        return falls > 0.85 * DOWN || falls > -PASSES && roams(eye) ? 0 : 1;
    }

    /** Plus loin que son BuildStick ne porte, c'est encore le sol qu'il regarde, ou le pied de ce qui s'y dresse. */
    private boolean ground(double[] eye, double[] look, double high, View view) {
        Hit seen = view.hit(eye, look, SEES);
        return seen != null && (seen.axis == 1 && seen.sign == sign || high + look[1] * sign * seen.far < 1);
    }

    /** Il vient de tracer une ligne en travers de son regard : c'est un mur qu'il dresse dessus, pas un sol qui file. */
    private boolean crossing(double[] look) {
        int i = traced();
        return i >= 0 && Math.abs(look[i]) < Math.abs(look[2 - i]);
    }

    /** L'axe de la ligne au sol où il vient de s'arrêter ; -1 : ce n'en était pas une, ou c'est trop vieux. */
    private int traced() {
        if (rest == null || since > LATELY) return -1;
        int dx = Math.abs(rest[0] - clicked[0]), dz = Math.abs(rest[2] - clicked[2]);
        return Math.min(dx, dz) > 0 || Math.max(dx, dz) < 2 ? -1 : dx > 0 ? 0 : 2;
    }

    /** Il vient de s'arrêter au loin sur un vrai rectangle : c'est le bout d'un sol qu'il cherche. */
    private boolean roams(double[] eye) {
        return rest != null && since <= LATELY && rest[0] != clicked[0] && rest[2] != clicked[2]
            && Math.hypot(rest[0] + 0.5 - eye[0], rest[2] + 0.5 - eye[2]) > DISTANT * limits.reach;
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
        cuts = 1;
        plane = surface;
        int x = end[0], z = end[2];
        // la tranche d'une autre plateforme à la même hauteur : le pont va jusqu'à elle
        boolean across = place.fills() && hit != null && hit.axis != 1 && cell(eye, look, hit, 1)[1] == clicked[1];
        double[] p = across ? touched(eye, look, hit, hit.far) : meet(eye, look, 1, surface, hit);
        end[1] = start[1];
        end[0] = follow(0, p);
        end[2] = follow(2, p);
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
        line = traced();
        if (line >= 0) lineEnd = rest[line];
    }

    /** Dressée en mur sur le sol. Rend faux s'il regarde là où aucun mur ne passe. {@code rises} : elle était couchée. */
    private boolean raise(double[] eye, double[] look, Hit hit, View view, boolean rises) {
        int wants = line >= 0 ? 2 - line : facing(eye, look, hit, view);
        if (wants < 0) return false;
        // elle ne se retourne pas pour un regard qui ne fait que passer
        if (!rises && wants != cuts && ++turning < TO_FLOOR) return false;
        turning = 0;
        cuts = wants;
        plane = clicked[cuts] + 0.5;
        int along = 2 - cuts;
        // du haut d'un mur à enlever, elle descend avec son regard
        boolean digs = forced > 0 && place == Place.IN;
        // elle se dresse sur son sol ; la dalle qu'elle complète en est la première rangée
        begin(!digs && place != Place.ADD);
        end[cuts] = start[cuts];
        double[] p = thin(eye, look) ? over(eye, look, hit) : meet(eye, look, cuts, plane, hit);
        // le dessus qu'il touche est celui d'un bloc à enlever, pas la case d'au-dessus
        if (digs && stoppedBy == 1) p[1] -= hit.sign * 0.02;
        end[along] = follow(along, p);
        end[1] = follow(1, p);
        if (!digs && (end[1] - start[1]) * sign < 0) end[1] = start[1];
        return true;
    }

    /** Il voit par la tranche le mur dont il a déjà tracé la longueur. */
    private boolean thin(double[] eye, double[] look) {
        double t = (plane - eye[cuts]) / look[cuts], flat = Math.hypot(look[0], look[2]);
        return line >= 0 && (!(t > 0) || t * flat > limits.reach || Math.abs(look[cuts]) < 0.08 * flat);
    }

    /** Sa longueur ne bouge plus, et sa hauteur suit le regard au-dessus de son bout. */
    private double[] over(double[] eye, double[] look, Hit hit) {
        double far = Math.hypot(plane - eye[cuts], lineEnd + 0.5 - eye[2 - cuts]) / Math.max(1e-6, Math.hypot(look[0], look[2]));
        stoppedBy = -1;
        double[] p = {0, eye[1] + look[1] * Math.min(far, hit == null ? limits.side : hit.far), 0};
        p[2 - cuts] = lineEnd + 0.5;
        return p;
    }

    /** L'axe que coupe le mur : de ceux que son regard traverse devant lui, celui qu'il voit le plus de face. -1 : aucun. */
    private int facing(double[] eye, double[] look, Hit hit, View view) {
        int joined = joined(eye, look, hit, view);
        return joined >= 0 ? joined : facing(eye, look, hit);
    }

    private int facing(double[] eye, double[] look, Hit hit) {
        double x = faced(eye, look, 0, hit), z = faced(eye, look, 2, hit);
        // elle ne change de sens que nettement
        if (cuts == 0) x *= 1.25;
        if (cuts == 2) z *= 1.25;
        return x == 0 && z == 0 ? -1 : x > z ? 0 : 2;
    }

    /**
     * Il vise le haut ou le bout d'un mur qui est dans l'alignement du bloc cliqué : le sien va le rejoindre, même s'il s'éloigne de lui. Au milieu d'un mur, rien
     * ne le dit : il monte peut-être un pilier devant.
     *
     * @return l'axe que coupe ce mur, -1 : il ne vise rien de tel
     */
    private int joined(double[] eye, double[] look, Hit hit, View view) {
        if (hit == null || hit.axis == 1) return -1;
        int[] near = cell(eye, look, hit, 1), wall = cell(eye, look, hit, -1);
        int i = 2 - hit.axis;
        if (near[i] != clicked[i] || Math.abs(near[hit.axis] - clicked[hit.axis]) < 2) return -1;
        return free(view, wall, 1, sign) || !free(view, near, 1, sign) || free(view, wall, i, 1) || free(view, wall, i, -1) ? i : -1;
    }

    private static boolean free(View view, int[] c, int i, int by) {
        return view.free(c[0] + (i == 0 ? by : 0), c[1] + (i == 1 ? by : 0), c[2] + (i == 2 ? by : 0));
    }

    /** La case libre devant la face que touche ce regard (1), ou le bloc touché (-1). */
    static int[] cell(double[] eye, double[] look, Hit hit, int side) {
        int[] c = new int[3];
        for (int i = 0; i < 3; i++) c[i] = (int) Math.floor(eye[i] + look[i] * hit.far + (i == hit.axis ? side * hit.sign * 0.01 : 0));
        return c;
    }

    private double faced(double[] eye, double[] look, int i, Hit hit) {
        double t = (clicked[i] + 0.5 - eye[i]) / look[i];
        return !(t > 0) || t * Math.hypot(look[0], look[2]) > limits.reach ? 0 : hit != null && hit.far < t - 0.6 ? Math.abs(look[i]) / 2 : Math.abs(look[i]);
    }

    /** Partie d'un côté : dans le plan de ce mur, ou sortie de lui. Rend faux tant que le regard ne dit rien de net. */
    private boolean fromSide(double[] eye, double[] look, Hit hit) {
        begin(place.front());
        int wants = forced == 0 ? leaves(eye, look, hit) : forced < 0 ? 1 : line >= 0 ? 2 - line : facing(eye, look, hit);
        if (wants < 0) return false;
        if (wants != cuts) {
            // elle ne se retourne pas pour un regard qui ne fait que passer
            if (++turning < TO_FLOOR) return false;
            cuts = wants;
            System.arraycopy(start, 0, end, 0, 3);
        }
        turning = 0;
        boolean above = eye[1] > start[1] + 0.5;
        plane = cuts == axis ? surface : cuts == 1 ? start[1] + (above ? 1 : 0) : start[cuts] + 0.5;
        double[] p;
        if (forced > 0 && thin(eye, look)) {
            p = over(eye, look, hit);
        } else if (cuts != axis && hit != null && (off(eye, look, hit, cuts) <= 1 && !(ends && cuts != 1 && hit.axis == 1) || !crosses(eye, look, cuts, start[cuts] + 0.5, hit.far))) {
            // jusqu'au bloc qu'il vise ; vu de haut, le sol juste derrière le mur qu'il allonge n'est pas ce qu'il vise
            p = touched(eye, look, hit, hit.far);
            if (cuts == 1 && hit.axis == 1) plane = Math.round(p[1]);
        } else {
            p = meet(eye, look, cuts, plane, hit);
        }
        for (int i = 0; i < 3; i++) end[i] = i == cuts ? start[i] : follow(i, p);
        // sortie de cette face, elle ne passe pas derrière ; à la place des blocs, si
        if (place.front() && cuts != axis && (end[axis] - start[axis]) * sign < 0) end[axis] = start[axis];
        return true;
    }

    /**
     * L'axe que coupe une zone partie d'un côté. Tant qu'il regarde vers ce mur, le sien : une épaisseur contre lui, ses rangs manquants. S'il regarde ailleurs, la
     * zone sort de la face jusqu'au bloc qu'il vise, ou là où son regard passe : couchée si c'est à la même hauteur, debout sinon.
     *
     * @return -1 : son regard ne dit rien
     */
    private int leaves(double[] eye, double[] look, Hit hit) {
        int beside = 2 - axis;
        boolean toward = (eye[axis] - surface) * sign > 0 && look[axis] * sign < -1e-6;
        double t = toward ? (surface - eye[axis]) / look[axis] : Double.POSITIVE_INFINITY;
        if (!place.front() && hit != null) {
            // à la place des blocs : ceux du même mur, du même sol que le bloc cliqué
            int[] block = cell(eye, look, hit, -1);
            if (hit.axis != axis && block[hit.axis] == start[hit.axis]) return hit.axis;
            if (toward) return axis;
        }
        if (lengthens(eye, look, hit, t)) return beside;
        if (hit == null || hit.far > t - 0.05) {
            if (!toward) return drifts(eye, look, beside);
            return lies && place.front() && eye[1] >= clicked[1] && eye[1] + look[1] * t < clicked[1] - 0.05 ? 1 : axis;
        }
        double up = off(eye, look, hit, 1), aside = off(eye, look, hit, beside);
        if (hit.axis == 1 && toward) return up == 0 ? 1 : axis;
        boolean over = crosses(eye, look, 1, start[1] + 0.5, hit.far), past = crosses(eye, look, beside, start[beside] + 0.5, hit.far);
        if (toward) {
            double along = Math.max(0, off(eye, look, hit, axis) - 1);
            if (along <= up && along <= aside) return axis;
        }
        // penché au-dessus du vide, il voit un sol bien plus bas : c'est un pont qu'il lance
        if (over && up > 1 && eye[1] > start[1] + 0.5) return 1;
        // il vise plus loin que ces deux plans, à travers le vide
        if (over && past && up > 1 && aside > 1) return drifts(eye, look, beside);
        up = over ? Math.min(up, AIR) : up;
        aside = past ? Math.min(aside, AIR) : aside;
        return up <= aside ? 1 : beside;
    }

    /**
     * Le bloc cliqué est le bout d'un mur mince, d'au moins deux blocs de long et de haut : rien contre ses deux côtés, un bloc derrière lui, un autre au-dessus ou
     * au-dessous. Ni un pilier, ni une rangée posée au sol, ni l'angle d'une maison.
     */
    private boolean end(View view) {
        int beside = 2 - axis;
        if (axis == 1 || !place.front() || free(view, clicked, axis, -sign) || !bare(view, clicked, beside)) return false;
        int[] under = {clicked[0], clicked[1] - 1, clicked[2]};
        return !free(view, clicked, 1, 1) || !free(view, clicked, 1, -1) && bare(view, under, beside);
    }

    /** Rien de plein contre ce bloc, ni d'un côté ni de l'autre. */
    private static boolean bare(View view, int[] c, int i) {
        return free(view, c, i, 1) && free(view, c, i, -1);
    }

    /**
     * Du bout d'un mur, son regard passe par là où ce mur continuerait, ou s'arrête au sol à son pied : c'est lui qu'il allonge. Debout dessus, il le voit par la
     * tranche, et regarde seulement devant lui. Derrière, un bloc à la même hauteur se rejoint à plat, comme de partout.
     *
     * @param t où son regard traverse la face cliquée
     */
    private boolean lengthens(double[] eye, double[] look, Hit hit, double t) {
        int beside = 2 - axis;
        if (!ends || Math.abs(eye[beside] - start[beside] - 0.5) < 1) return false;
        boolean stopped = hit != null && hit.far < t - 0.05;
        // déjà dressée, elle attend au bout de la portée plutôt que de se coucher
        if (crosses(eye, look, beside, start[beside] + 0.5, stopped ? hit.far : cuts == beside ? t : Math.min(t, limits.reach))) {
            return !stopped || hit.axis == 1 || off(eye, look, hit, 1) > 0;
        }
        return stopped && off(eye, look, hit, 1) > 0 && off(eye, look, hit, beside) <= 1;
    }

    /** Dans le vide : couchée s'il regarde plus bas qu'elle, sinon dans le plan qu'il voit le plus de face. */
    private int drifts(double[] eye, double[] look, int beside) {
        boolean flat = crosses(eye, look, 1, start[1] + 0.5, limits.reach), across = crosses(eye, look, beside, start[beside] + 0.5, limits.reach);
        if (eye[1] > start[1] + 0.5 && (flat || look[1] < -DOWN)) return 1;
        if (flat && across) return Math.abs(look[1]) > Math.abs(look[beside]) ? 1 : beside;
        return flat ? 1 : across ? beside : -1;
    }

    /** De combien de cases ce qu'il vise s'écarte de la première, le long de cet axe. Un sol à la même hauteur que le bloc cliqué est dans son plan. */
    private int off(double[] eye, double[] look, Hit hit, int i) {
        int near = Math.abs(cell(eye, look, hit, 1)[i] - start[i]);
        return i == 1 && hit.axis == 1 || !place.front() ? Math.min(near, Math.abs(cell(eye, look, hit, -1)[i] - start[i])) : near;
    }

    /** Son regard traverse ce plan devant lui, avant cette distance. */
    private static boolean crosses(double[] eye, double[] look, int i, double plane, double before) {
        double t = (plane - eye[i]) / look[i];
        return t > 0 && t < before;
    }

    /**
     * Où son regard arrive dans ce plan ; devant le bloc plein qui l'arrête avant ; au plus loin de ce côté s'il n'y arrive pas. Debout, un plan n'a de limite que
     * devant lui : il monte aussi haut, et descend aussi bas, qu'il regarde.
     */
    private double[] meet(double[] eye, double[] look, int axis, double plane, Hit hit) {
        double t = (plane - eye[axis]) / look[axis], flat = Math.hypot(look[0], look[2]);
        double most = axis == 1 ? limits.reach : Math.max(limits.reach, Math.min(limits.reach / Math.max(flat, 1e-6), limits.side));
        // presque à la verticale, il a pu passer de l'autre côté de ce plan : c'est toujours le ciel qu'il montre, ou le fond
        boolean across = t > 0, beyond = !across || t > most;
        if (beyond) t = across || axis != 1 && Math.abs(look[1]) > STEEP ? most : limits.reach;
        if (hit != null && hit.far < t + 0.02) return touched(eye, look, hit, Math.min(t, hit.far));
        if (beyond) cut = Cut.FAR;
        stoppedBy = -1;
        return new double[] {eye[0] + look[0] * t, eye[1] + look[1] * t, eye[2] + look[2] * t};
    }

    /** Là où un bloc l'arrête, du côté libre de la face touchée. */
    private double[] touched(double[] eye, double[] look, Hit hit, double far) {
        stoppedBy = hit.axis;
        double[] p = {eye[0] + look[0] * far, eye[1] + look[1] * far, eye[2] + look[2] * far};
        p[hit.axis] += hit.sign * 0.01;
        return p;
    }

    /**
     * Dans le plan du bloc cliqué, combien de cases sont libres ? S'il y en a assez, c'est là que vont les blocs ; sinon, une couche de plus par-dessus. Un mur
     * dressé regarde sa seule rangée du bas : à côté d'un bloc seul, il part du même sol que lui.
     */
    private void level(View view) {
        boolean was = continues;
        continues = false;
        boolean wall = stands();
        if (!place.fills() || cuts != axis && !wall) return;
        int u = wall ? 2 - cuts : axis == 0 ? 1 : 0, v = wall ? cuts : axis == 2 ? 1 : 2;
        double free = share(view, u, v, wall);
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
    private double share(View view, int u, int v, boolean wall) {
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
    private int follow(int i, double[] p) {
        int from = Math.clamp(end[i], start[i] - limits.side + 1, start[i] + limits.side - 1);
        int n = stoppedBy != i && p[i] > from - 0.10 && p[i] < from + 1.10 ? from : Math.clamp((int) Math.floor(p[i]), start[i] - limits.side + 1, start[i] + limits.side - 1);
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
        // une seule rangée posée devant lui se tient par la face qu'il voit ; plus large, par la ligne où il l'a dessinée
        if (side(cuts) == 1 && !(f >= 0 && cuts == 1 && f / 2 != 1 && side(f / 2) == 1)) {
            Grip g = around(cuts, plane, eye, look, before, f >= 0);
            if (g != null) return g;
        }
        if (f >= 0) return on(f, eye, look);
        Grip best = null;
        double closest = -1;
        for (int i = 0; i < 3; i++) {
            if (eye[i] >= min[i] && eye[i] <= max[i] + 1) continue;
            Grip g = around(i, eye[i] > max[i] + 1 ? max[i] + 1 : min[i], eye, look, before, false);
            double angle = g == null ? -1 : toward(eye, look, nearest(i, eye[i] > max[i] + 1 ? max[i] + 1 : min[i], eye, look));
            if (angle > closest) {
                closest = angle;
                best = g;
            }
        }
        return best;
    }

    /** Le point de la zone, dans ce plan, le plus proche de là où son regard le traverse. */
    private double[] nearest(int i, double plane, double[] eye, double[] look) {
        double t = (plane - eye[i]) / look[i];
        double[] p = new double[3];
        for (int k = 0; k < 3; k++) p[k] = k == i ? plane : Math.clamp(eye[k] + look[k] * t, min[k], max[k] + 1);
        return p;
    }

    /** Ce qu'il prend de la zone dans ce plan ; null : son regard ne le traverse pas, ou trop loin d'elle. {@code touches} : il passe par la zone elle-même. */
    private Grip around(int i, double plane, double[] eye, double[] look, double before, boolean touches) {
        double t = (plane - eye[i]) / look[i];
        if (!(t > 0) || t > before && !touches) return null;
        double[] near = nearest(i, plane, eye, look);
        double beside = 0;
        for (int k = 0; k < 3; k++) if (k != i) beside = Math.max(beside, Math.abs(eye[k] + look[k] * t - near[k]));
        if (!touches && beside > BESIDE && (toward(eye, look, near) < OVER_VOID || !Double.isInfinite(before) && beside > OVER_SOLID)) return null;
        Grip g = new Grip(i * 2 + (eye[i] > plane ? 0 : 1), 0, 0);
        int a = near(g.first(), eye, look, t), b = near(g.second(), eye, look, t);
        // il passe par la zone : une seule rangée n'a pas de bord sur sa largeur
        if (touches && side(g.first()) == 1) a = 0;
        if (touches && side(g.second()) == 1) b = 0;
        return new Grip(a == 0 && b == 0 ? g.face : edgeFace(i, plane, g.face), a, b);
    }

    /** La face de la zone qui est dans ce plan : c'est là que le bord tenu se voit. */
    private int edgeFace(int i, double plane, int face) {
        return plane >= max[i] + 0.99 ? i * 2 : plane <= min[i] + 0.01 ? i * 2 + 1 : face;
    }

    /** Ce qui compte d'un déplacement le long de cet axe, vu par lui : presque rien quand il regarde dans ce sens. */
    private static double across(double look) {
        return Math.sqrt(Math.max(1e-6, 1 - look * look));
    }

    /** Il vise cette face. Près d'un bord, il ne prend le côté voisin que s'il ne peut pas le viser lui-même : ce qu'il regarde est ce qui bouge. */
    private Grip on(int face, double[] eye, double[] look) {
        int i = face / 2;
        double t = ((face % 2 == 0 ? max[i] + 1 : min[i]) - eye[i]) / look[i];
        Grip g = new Grip(face, 0, 0);
        int a = near(g.first(), eye, look, t), b = near(g.second(), eye, look, t);
        return new Grip(face, sees(face, g.first(), a, eye, look, t) ? 0 : a, sees(face, g.second(), b, eye, look, t) ? 0 : b);
    }

    /** Le côté voisin de cette face, de ce côté de l'axe {@code k}, lui montre assez de lui pour se viser. Une seule épaisseur n'en montre jamais assez. */
    private boolean sees(int face, int k, int side, double[] eye, double[] look, double t) {
        int i = face / 2;
        if (side == 0 || side(i) == 1) return false;
        boolean inside = true;
        for (int j = 0; j < 3; j++) inside &= eye[j] >= min[j] && eye[j] <= max[j] + 1;
        double edge = side > 0 ? max[k] + 1 : min[k];
        if (!inside && (eye[k] - edge) * side <= 0) return false;
        // l'arête commune en face de ce qu'il vise, et celle d'en face
        double[] near = new double[3], far;
        for (int j = 0; j < 3; j++) near[j] = eye[j] + look[j] * t;
        near[k] = edge;
        far = near.clone();
        far[i] = face % 2 == 0 ? min[i] : max[i] + 1;
        double dot = 0, n = 0, m = 0;
        for (int j = 0; j < 3; j++) {
            double p = near[j] - eye[j], q = far[j] - eye[j];
            dot += p * q;
            n += p * p;
            m += q * q;
        }
        return dot < SEEN * Math.sqrt(n * m);
    }

    /** Près de quel bord de cet axe il regarde. Sur une seule rangée, il n'y a pas de bord à prendre, sauf s'il vise à côté. */
    private int near(int k, double[] eye, double[] look, double t) {
        double p = eye[k] + look[k] * t;
        int n = side(k);
        double m = n < 2 ? 0 : n < 5 ? 0.3 * n : Math.clamp(AIMED * t / across(look[k]), EDGE, Math.max(EDGE, n / 3.0));
        return p < min[k] + (k == 1 ? m * FOOT : m) ? -1 : p > max[k] + 1 - m ? 1 : 0;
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
        // une seule épaisseur se prend là où elle a été dessinée : le sol qu'il voit à travers elle
        pullAt = i == cuts && side(i) == 1 ? plane : g.face % 2 == 0 ? max[i] + 1 : min[i];
        double[] p = meet(eye, look, i, pullAt, null);
        for (int k = 0; k < 3; k++) p[k] = Math.clamp(p[k], min[k], max[k] + 1);
        grip = p;
        heldLook = look[1];
        heldMin = min.clone();
        heldMax = max.clone();
        heldAt = new int[3];
        for (int k = 0; k < 3; k++) heldAt[k] = Math.clamp((int) Math.floor(p[k]), min[k], max[k]);
        at = heldAt.clone();
        facing = i != 1 && Math.abs(look[i]) > 0.9 && eye[1] > min[1] + 0.2;
        outside = before(eye);
        cut = null;
    }

    /** La case de la face que montre son regard, pendant qu'il en tire un bord ; le plan où il le tire ; la hauteur de son regard quand il l'a prise. */
    private int[] at;
    private double pullAt, heldLook;

    /** Ce qu'il tient suit son regard. À appeler à chaque tick ; rend vrai si la zone a changé. */
    boolean pull(double[] eye, double[] look, View view) {
        cut = null;
        if (held.middle()) return thicken(eye, look, view);
        double[] p = meet(eye, look, held.face / 2, pullAt, view.hit(eye, look, limits.reach));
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
        int flat = cells() / side(i), room = limits.cells / flat, most = Math.max(0, Math.min(limits.side, room) - 1);
        if (Math.abs(k) >= room) cut = Cut.FULL;
        int far = bound(i, base + Math.clamp(k, -most, most), base), a = Math.min(base, far), b = Math.max(base, far);
        if (a == min[i] && b == max[i]) return false;
        min[i] = a;
        max[i] = b;
        return true;
    }

    /** La face tenue suit le regard, le long de son axe. Passée de l'autre côté, elle creuse au lieu de monter : la rangée d'en face reste toujours dans la zone. */
    private boolean thicken(double[] eye, double[] look, View view) {
        int i = held.face / 2;
        boolean high = held.face % 2 == 0;
        // passé de l'autre côté de ce mur, à pied ou en vol, il en voit la profondeur
        boolean front = facing && (!outside || before(eye));
        double lifted = front ? Math.asin(Math.clamp(look[1], -1, 1)) - Math.asin(Math.clamp(heldLook, -1, 1)) - LIFTS : 0;
        if (lifted > 0) {
            // un mur bien en face de lui ne dit pas jusqu'où aller derrière : lever les yeux l'enfonce, rangée par rangée
            int far = high ? heldMin[i] : heldMax[i], way = high ? -1 : 1, more = (int) Math.ceil(lifted / DEEPER);
            for (int k = 1; !place.front() && k <= more; k++) if (empty(view, i, far + way * k)) more = k - 1;
            return reach(i, high ? heldMax[i] : heldMin[i], way * (heldMax[i] - heldMin[i] + more));
        }
        double v = target(eye, look, view, i, high, front);
        if (Double.isNaN(v)) return false;
        double from = high ? heldMax[i] + 1 : heldMin[i];
        // vers le ciel ou sous ses pieds, une hauteur n'a de limite que la sienne
        double most = i == 1 ? limits.side : limits.reach;
        v = Math.clamp(v, Math.min(from, eye[i] - most), Math.max(from, eye[i] + most));
        // la rangée qui ne bouge pas, et de combien elle s'épaissit, de quel côté
        int base = high ? heldMin[i] : heldMax[i];
        double up = v - (base + 1), down = base - v;
        int now = max[i] - base > 0 ? max[i] - base : min[i] - base;
        double wants = up > 0 ? up : down > 0 ? -down : 0;
        return reach(i, base, Math.abs(wants - now) < 0.62 ? now : (int) Math.rint(wants));
    }

    /** Il est devant la face qu'il tient, telle qu'il l'a prise. */
    private boolean before(double[] eye) {
        int i = held.face / 2;
        return held.face % 2 == 0 ? eye[i] > heldMax[i] + 1 : eye[i] < heldMin[i];
    }

    /** Il n'y a rien à enlever dans cette rangée-là. */
    private boolean empty(View view, int i, int at) {
        int u = i == 0 ? 1 : 0, v = i == 2 ? 1 : 2, read = 0;
        int[] c = new int[3];
        c[i] = at;
        for (c[u] = min[u]; c[u] <= max[u]; c[u]++) {
            for (c[v] = min[v]; c[v] <= max[v]; c[v]++) {
                if (!view.free(c[0], c[1], c[2]) || ++read > SAMPLE) return false;
            }
        }
        return true;
    }

    /** Où le regard veut cette face, le long de son axe. NaN : il ne le dit pas. */
    private double target(double[] eye, double[] look, View view, int i, boolean high, boolean front) {
        double from = high ? heldMax[i] + 1 : heldMin[i];
        // de face, un regard ne dit pas de combien un mur s'avance : le joueur montre le sol où il doit venir ; vers le fond, voir {@link #thicken}
        if (front) {
            if (look[1] > -0.02) return from;
            double p = eye[i] + look[i] * (heldMin[1] - eye[1]) / look[1];
            return high ? Math.max(from, p) : Math.min(from, p);
        }
        double[] grip = this.grip;
        if (facing) {
            // il a contourné ce mur, ou le survole : le long du bord qu'il a sous les yeux ; juste derrière lui, jusqu'à ce qu'il vise
            grip = grip.clone();
            double off = 0;
            for (int k = 0; k < 3; k++) {
                if (k != i) off += Math.abs((grip[k] = Math.clamp(eye[k], heldMin[k], heldMax[k] + 1)) - eye[k]);
            }
            if (off < 0.5) {
                Hit h = view.hit(eye, look, limits.reach);
                return h == null ? Double.NaN : eye[i] + look[i] * h.far();
            }
        }
        // le point de l'axe qui passe par la prise le plus proche de son regard
        double b = look[i], denom = 1 - b * b;
        // droit au-dessus de lui ou sous ses pieds : jusqu'au ciel, ou jusqu'au fond, s'il a levé ou baissé les yeux pour le demander
        if (denom < 0.004) return i != 1 || Math.abs(heldLook) > 0.99 ? Double.NaN : b > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        double dw = 0;
        for (int k = 0; k < 3; k++) dw += look[k] * (grip[k] - eye[k]);
        double s = (b * dw - (grip[i] - eye[i])) / denom;
        // le regard passe derrière lui : au plus loin de ce côté
        if (dw + s * b <= 0) return b > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return grip[i] + s;
    }

    /** De quel côté est ce qu'il en tient le long de cet axe (1 ou -1), 0 : rien n'y bouge. */
    int pulls(int i) {
        return i == held.face / 2 ? held.middle() ? held.face % 2 == 0 ? 1 : -1 : 0 : i == held.first() ? held.a : held.b;
    }

    /** Ce qu'il tient avance d'une case le long de cet axe, ou recule, sans que son regard compte. Rend vrai si la zone a changé. */
    boolean nudge(int i, int way) {
        int side = pulls(i);
        if (side == 0) return false;
        cut = null;
        // la rangée qui ne bouge pas, et celle qu'il pousse : elle a pu passer de l'autre côté
        int base = side > 0 ? heldMin[i] : heldMax[i], now = max[i] > base ? max[i] : min[i];
        if (!reach(i, base, now + way - base)) return false;
        grip[i] = now + way + 0.5;
        return true;
    }

    /** Ce qu'il en tient en ce moment : un bord tiré plus loin que celui d'en face est passé de l'autre côté, et la face poussée vers le fond est celle du fond. */
    Grip holds() {
        int i = held.face / 2;
        boolean through = held.middle() && (held.face % 2 == 0 ? min[i] < heldMin[i] : max[i] > heldMax[i]);
        return new Grip(through ? held.face ^ 1 : held.face, side(held.first(), held.a), side(held.second(), held.b));
    }

    private int side(int k, int side) {
        return side == 0 ? 0 : (side > 0 ? heldMin[k] == max[k] : heldMax[k] == min[k]) && min[k] != max[k] ? -side : side;
    }

    /** Il la lâche. Son étiquette reste du côté qu'il a tiré. */
    void drop() {
        if (held != null && held.middle()) grip = corner();
        held = null;
    }
}

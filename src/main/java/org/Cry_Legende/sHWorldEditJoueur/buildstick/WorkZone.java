package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.UUID;

/**
 * Une zone que le joueur dessine du regard : un rectangle, du bloc cliqué jusqu'où il regarde, dont il tire ensuite les faces.
 *
 * <p>Le rectangle suit le plan de la face cliquée, sur des blocs comme au-dessus du vide : un sol en regardant le sol, un mur en regardant le mur. Parti
 * d'un sol, le regard qui monte plus haut que l'horizon dresse un mur sur ce sol, face au joueur (d'un plafond, le mur en descend). Parti d'un côté, le
 * regard qui passe sous la première rangée couche le rectangle : il sort de la face, vers le joueur ou au-dessus du vide. Il est à la place du bloc cliqué,
 * ou contre sa face.
 *
 * <p>Parti d'un bloc du bord, le regard qui passe au-delà du bord prolonge ce bloc dans son propre plan ({@link #edges}) : une plateforme s'agrandit au-dessus
 * du vide, un mur monte ou s'allonge, un bloc seul devient une rangée. Rien ne se poserait devant lui, là où rien ne le tiendrait.
 *
 * <p>Rien ici ne touche au monde : des nombres seulement, {@code eye} l'œil du joueur et {@code look} où il regarde (de longueur 1).
 */
final class WorkZone {

    /** Le nombre de cases au plus. */
    static final int CELLS = 16384;
    /** Au-dessus de l'horizon de tant (sinus de 6°), pendant tant de ticks, un sol devient un mur ; il en redescend quand le regard passe sous sa première rangée. */
    private static final double RAISED = 0.105;
    private static final int TO_WALL = 3, TO_FLOOR = 2;
    /** À moins de 12° sous l'horizon (sinus), un regard qui monte de plus de 1,7° par tick va dresser un mur : il ne montre pas le bout du monde. */
    private static final double NEAR_HORIZON = -0.21, CLIMBS = 0.03;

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

    final UUID world;
    private final Limits limits;
    /** Le bloc cliqué, l'axe de sa face (0 : x, 1 : y, 2 : z), et de quel côté elle regarde (1 ou -1). */
    private final int[] clicked;
    private final int axis, sign;
    /** Où est vraiment cette face, le long de son axe : le dessus d'une dalle ou d'un tapis n'est pas celui d'un bloc entier. */
    private double surface;
    /** Contre la face plutôt qu'à la place du bloc. */
    private boolean against;
    /** Un mur dressé depuis un sol : l'axe qu'il coupe, et le côté du joueur. */
    private boolean wall;
    private int wallAxis, wallSign, turning;
    /** Contre un côté, regarder plus bas que la première rangée la couche ; faux quand le mur visé continue dessous : le regard le suit. */
    private boolean lies;
    /** Couché : il sort du côté cliqué, à l'horizontale. */
    private boolean out;
    /** De quels côtés du bloc cliqué la case voisine est libre, dans l'ordre des faces ({@link #face}) ; et s'il se prolonge en ce moment dans son plan. */
    private final boolean[] edges = new boolean[6];
    private boolean continues;
    /** Où il regardait au tick d'avant (hauteur), pour savoir s'il lève les yeux. */
    private double seen = Double.NaN;
    /** La première case, et celle d'en face. */
    private final int[] start, end;
    final int[] min = new int[3], max = new int[3];

    /** La face qu'il tient (voir {@link #face}), où il l'a prise, et la zone d'alors. */
    private int held = -1;
    private double[] grip;
    private int[] heldMin, heldMax;
    /** Il la regarde bien en face : voir {@link #target}. */
    private boolean facing;

    WorkZone(UUID world, Block clicked, BlockFace face, boolean against, Limits limits) {
        this(world, new int[] {clicked.getX(), clicked.getY(), clicked.getZ()}, face.getModX() != 0 ? 0 : face.getModY() != 0 ? 1 : 2, face.getModX() + face.getModY() + face.getModZ(), against, limits);
    }

    WorkZone(UUID world, int[] clicked, int axis, int sign, boolean against, Limits limits) {
        this.world = world;
        this.clicked = clicked;
        this.axis = axis;
        this.sign = sign;
        this.against = against;
        this.limits = limits;
        surface = sign > 0 ? clicked[axis] + 1 : clicked[axis];
        start = clicked.clone();
        if (against) start[axis] += sign;
        end = start.clone();
        box();
    }

    /** Une copie qui ne changera plus, pour la montrer depuis un autre fil : ses mesures et ses faces seulement. */
    WorkZone frozen() {
        WorkZone z = new WorkZone(world, clicked.clone(), axis, sign, against, limits);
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

    /** Le milieu de la case où regarde celui qui dessine, ou le point qu'il a tiré, ramenés dans la zone. */
    double[] corner() {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) c[i] = Math.clamp(grip == null ? end[i] + 0.5 : grip[i], min[i] + 0.5, max[i] + 0.5);
        return c;
    }

    // ------------------------------------------------------------------ dessiner

    static double[] eye(Location l) {
        return new double[] {l.getX(), l.getY(), l.getZ()};
    }

    static double[] look(Location l) {
        Vector v = l.getDirection();
        return new double[] {v.getX(), v.getY(), v.getZ()};
    }

    /** Où le regard traverse ce plan ; au plus loin de ce côté s'il passe à côté. */
    private double[] cross(double[] eye, double[] look, int axis, double plane) {
        double t = (plane - eye[axis]) / look[axis];
        if (!(t > 0) || t > limits.reach) t = limits.reach;
        return new double[] {eye[0] + look[0] * t, eye[1] + look[1] * t, eye[2] + look[2] * t};
    }

    /** Là où il a touché la face cliquée : le regard se suit dans ce plan. */
    void surface(Vector point) {
        surface = axis == 0 ? point.getX() : axis == 1 ? point.getY() : point.getZ();
    }

    /** La case qu'il regarde sur le plan de la face, dans l'épaisseur du bloc cliqué : tant que c'est la même, il n'a fait que cliquer. */
    int[] aimed(double[] eye, double[] look) {
        double[] p = cross(eye, look, axis, surface);
        int[] c = new int[3];
        for (int i = 0; i < 3; i++) c[i] = i == axis ? clicked[i] : (int) Math.floor(p[i]);
        return c;
    }

    /** Son regard passe au-dessus de l'horizon d'un sol (en dessous, pour un plafond) : il ne touchera plus ce plan. */
    boolean raised(double[] look) {
        return axis == 1 && look[1] * sign > RAISED;
    }

    /** Autour du bloc cliqué, là où la case voisine est libre (+x, -x, +y, -y, +z, -z) : il peut se prolonger par là. Rien de dit : il ne se prolonge pas. */
    void edges(boolean... free) {
        System.arraycopy(free, 0, edges, 0, edges.length);
    }

    /** Elle prolonge le bloc cliqué dans son propre plan, au lieu de se poser contre lui. */
    boolean continues() {
        return continues;
    }

    /** Elle est couchée devant le côté cliqué. */
    boolean out() {
        return out;
    }

    private boolean free(int i, int cell) {
        return cell != clicked[i] && edges[i * 2 + (cell > clicked[i] ? 0 : 1)];
    }

    /** Rien ne prolonge vers le bas le côté cliqué : regarder dessous, c'est vouloir en sortir. */
    void lies(boolean yes) {
        lies = yes;
    }

    /**
     * Le coin d'en face suit le regard. Rend vrai si la zone a changé. À appeler à chaque tick.
     *
     * @param leaves elle sort de la face cliquée, où qu'il regarde : couchée depuis un côté, dressée depuis un sol
     */
    boolean draw(double[] eye, double[] look, boolean against, boolean leaves) {
        int[] a = min.clone(), b = max.clone();
        if (axis != 1) {
            boolean before = out;
            out = leaves || against && lies && below(eye, look);
            if (out) {
                this.against = against;
                continues = false;
                lay(eye, look, before);
                box();
                return !Arrays.equals(a, min) || !Arrays.equals(b, max);
            }
        }
        boolean climbs = (look[1] - seen) * sign > CLIMBS && look[1] * sign > NEAR_HORIZON, same = this.against == against;
        seen = look[1];
        this.against = against;
        turn(eye, look, leaves);
        // il lève les yeux vers un mur : le sol l'attend où il en était, sans filer jusqu'à l'horizon
        if (axis == 1 && !wall && same && (climbs || raised(look))) return false;
        int normal = wall ? wallAxis : axis;
        System.arraycopy(clicked, 0, start, 0, 3);
        // un mur se dresse sur son sol
        if (against || wall) start[axis] += sign;
        end[normal] = start[normal];
        double[] p = cross(eye, look, normal, wall ? start[wallAxis] + (wallSign > 0 ? 1 : 0) : surface);
        for (int i = 0; i < 3; i++) if (i != normal) end[i] = follow(i, p[i]);
        extend(normal);
        if (wall && (end[1] - start[1]) * sign < 0) end[1] = start[1];
        box();
        return !Arrays.equals(a, min) || !Arrays.equals(b, max);
    }

    /** Au bord, le regard passé de l'autre côté : le rectangle redescend dans le plan du bloc cliqué. Un mur dressé à côté de ce bloc part du même sol que lui. */
    private void extend(int normal) {
        continues = false;
        int beyond = 0, along = -1;
        for (int i = 0; i < 3; i++) {
            if (i != normal && i != (wall ? 1 : normal) && free(i, end[i])) {
                beyond++;
                along = i;
            }
        }
        if (beyond == 0) return;
        continues = true;
        start[axis] = clicked[axis];
        if (wall) return;
        end[axis] = clicked[axis];
        // d'un seul côté, le bloc cliqué n'en fait pas partie : ses mesures sont celles de ce qui s'ajoute
        if (beyond == 1) start[along] += end[along] > clicked[along] ? 1 : -1;
    }

    /** Vu d'en haut, son regard passe sous la première rangée du côté cliqué, ou ne le croise plus : il regarde devant ce côté. */
    private boolean below(double[] eye, double[] look) {
        if (eye[1] < clicked[1]) return false;
        // il a avancé jusque derrière cette face
        if ((eye[axis] - surface) * sign <= 0) return true;
        double t = (surface - eye[axis]) / look[axis];
        return !(t > 0) || eye[1] + look[1] * t < clicked[1] - 0.05;
    }

    /** Le rectangle est couché : son coin est où le regard touche le dessous de la première rangée (le dessus du bloc, s'il est à sa place). */
    private void lay(double[] eye, double[] look, boolean before) {
        System.arraycopy(clicked, 0, start, 0, 3);
        if (against) start[axis] += sign;
        if (!before) System.arraycopy(start, 0, end, 0, 3);
        end[1] = start[1];
        double plane = against || eye[1] < clicked[1] + 1 ? clicked[1] : clicked[1] + 1;
        // le regard ne descend plus jusque là : le coin l'attend où il en était
        if (!((plane - eye[1]) / look[1] > 0)) return;
        double[] p = cross(eye, look, 1, plane);
        end[0] = follow(0, p[0]);
        end[2] = follow(2, p[2]);
        // de l'autre côté de la face, c'est le bloc cliqué et ce qu'il y a derrière
        if (against && (end[axis] - start[axis]) * sign < 0) end[axis] = start[axis];
    }

    /** Un sol devient un mur quand le regard s'élève, et le redevient quand il redescend. {@code leaves} : c'est un mur, tout de suite. */
    private void turn(double[] eye, double[] look, boolean leaves) {
        if (axis != 1 || leaves && wall) return;
        if (!wall) {
            turning = raised(look) ? turning + 1 : 0;
            if (turning < TO_WALL && !leaves) return;
            double dx = clicked[0] + 0.5 - eye[0], dz = clicked[2] + 0.5 - eye[2];
            // le bloc est sous ses pieds : il regarde devant lui
            if (Math.hypot(dx, dz) < 1) {
                dx = look[0];
                dz = look[2];
            }
            wallAxis = Math.abs(dx) > Math.abs(dz) ? 0 : 2;
            wallSign = (wallAxis == 0 ? dx : dz) > 0 ? -1 : 1;
        } else {
            double[] p = cross(eye, look, wallAxis, clicked[wallAxis] + (wallSign > 0 ? 1 : 0));
            turning = (p[1] - surface) * sign < 1 ? turning + 1 : 0;
            if (turning < TO_FLOOR) return;
        }
        turning = 0;
        wall = !wall;
    }

    /** Une case n'est quittée que lorsque le regard a nettement franchi son bord. */
    private int follow(int i, double p) {
        int from = Math.clamp(end[i], start[i] - limits.side + 1, start[i] + limits.side - 1);
        int n = p > from - 0.10 && p < from + 1.10 ? from : Math.clamp((int) Math.floor(p), start[i] - limits.side + 1, start[i] + limits.side - 1);
        return bound(i, n);
    }

    /** Ni hors du monde, ni hors de l'île ; la première case reste où elle est. */
    private int bound(int i, int n) {
        if (i == 1) return Math.clamp(n, Math.min(start[1], limits.low), Math.max(start[1], limits.high));
        return limits.area == null ? n : Math.clamp(n, Math.min(start[i], limits.area[i == 0 ? 0 : 1]), Math.max(start[i], limits.area[i == 0 ? 2 : 3]));
    }

    // ------------------------------------------------------------------ tirer une face

    /** Les faces : +x, -x, +y, -y, +z, -z. Celle par où entre son regard (par où il sort, s'il est dedans), avant cette distance ; -1 : il regarde à côté. */
    int face(double[] eye, double[] look, double before) {
        int f = face(eye, look, before, 0.02);
        // un regard qui frôle le bord compte encore
        return f >= 0 ? f : face(eye, look, before, 0.30);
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

    private int face(double[] eye, double[] look, double before, double margin) {
        double in = Double.NEGATIVE_INFINITY, out = Double.POSITIVE_INFINITY;
        int enter = -1, leave = -1;
        for (int i = 0; i < 3; i++) {
            double a = min[i] - margin - eye[i], b = max[i] + 1 + margin - eye[i];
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

    /** Il prend cette face. */
    void grab(int face, double[] eye, double[] look) {
        held = face;
        int i = face / 2;
        double[] p = cross(eye, look, i, face % 2 == 0 ? max[i] + 1 : min[i]);
        for (int k = 0; k < 3; k++) p[k] = Math.clamp(p[k], min[k], max[k] + 1);
        grip = p;
        heldMin = min.clone();
        heldMax = max.clone();
        facing = i != 1 && Math.abs(look[i]) > 0.9 && eye[1] > min[1] + 0.2;
    }

    /**
     * La face tenue suit le regard, le long de son axe. Passée de l'autre côté, elle creuse au lieu de monter : la rangée d'en face reste toujours dans la
     * zone. Rend vrai si la zone a changé.
     */
    boolean pull(double[] eye, double[] look) {
        int i = held / 2;
        boolean high = held % 2 == 0;
        double v = target(eye, look, i, high);
        if (Double.isNaN(v)) return false;
        double from = high ? heldMax[i] + 1 : heldMin[i];
        v = Math.clamp(v, Math.min(from, eye[i] - limits.reach), Math.max(from, eye[i] + limits.reach));
        // la rangée qui ne bouge pas, et de combien elle s'épaissit, de quel côté
        int base = high ? heldMin[i] : heldMax[i];
        double up = v - (base + 1), down = base - v;
        int now = max[i] - base > 0 ? max[i] - base : min[i] - base;
        double wants = up > 0 ? up : down > 0 ? -down : 0;
        int k = Math.abs(wants - now) < 0.62 ? now : (int) Math.rint(wants);
        int flat = cells() / side(i), most = Math.max(0, Math.min(limits.side, CELLS / flat) - 1);
        k = Math.clamp(k, -most, most);
        int far = i == 1 ? Math.clamp(base + k, Math.min(base, limits.low), Math.max(base, limits.high))
            : limits.area == null ? base + k : Math.clamp(base + k, Math.min(base, limits.area[i == 0 ? 0 : 1]), Math.max(base, limits.area[i == 0 ? 2 : 3]));
        int a = Math.min(base, far), b = Math.max(base, far);
        if (a == min[i] && b == max[i]) return false;
        min[i] = a;
        max[i] = b;
        return true;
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

    /** Il lâche la face. */
    void drop() {
        held = -1;
    }
}

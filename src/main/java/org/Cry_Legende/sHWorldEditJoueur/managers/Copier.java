package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager.Area;
import org.Cry_Legende.sHWorldEditJoueur.utils.Batches;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.data.type.Piston;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Copier ou déplacer tout un morceau d'île. Les blocs d'une sélection deviennent un {@link Model} ; il se pose ailleurs d'un coup ({@link Paste}), payé avec les
 * objets du joueur s'il est copié, sans rien coûter s'il est déplacé. Ce qui garde quelque chose ou que le BuildStick n'a pas le droit de toucher reste où il est.
 *
 * <p>Il lui faut les lots de notre serveur ({@link #PRESENT}).
 */
public final class Copier {

    public static final boolean PRESENT = Batches.PRESENT;

    /**
     * Ce qu'une sélection contient.
     *
     * @param model les blocs qui se prennent ; vide s'il y en a plus que permis
     * @param at    où est son coin dans le monde
     * @param cells leurs cases
     * @param total combien il y en a
     * @param left  ceux qui restent là, par sorte
     * @param apart une partie est trop loin de tout joueur pour se lire
     * @param hung  pour un déplacement, cadres et tableaux accrochés à ces blocs : ils ne partiraient pas avec eux
     */
    public record Taken(Model model, int[] at, long[] cells, int total, Map<Material, Integer> left, boolean apart, int hung) {
        static final Taken NOTHING = new Taken(new Model(0, 0, 0, new Positions(0)), new int[3], ZoneManager.NO_CELLS, 0, Map.of(), false, 0);
    }

    /**
     * D'où viennent des blocs qui se déplacent : la sélection, relue au dernier moment.
     *
     * @param first un coin de la sélection, {@code last} : celui d'en face
     * @param taken ce qu'elle contenait
     */
    public record From(int[] first, int[] last, Taken taken) {
        LongSet cells() {
            return set(taken.cells);
        }
    }

    /**
     * Ce que poser un modèle là ferait.
     *
     * @param places  blocs qui s'y poseraient, {@code here} : déjà là, {@code blocked} : la case a un autre bloc, {@code outside} : hors de l'île ou du monde
     * @param needs   les objets qu'il faut pour ceux qui s'y poseraient
     */
    public record Fit(int places, int here, int blocked, int outside, Map<Material, Integer> needs) {
    }

    /** Un bloc du monde ou d'un lot, null là où rien ne se lit. */
    interface Look {
        Kind at(int x, int y, int z);
    }

    enum Room {
        FREE, HERE, BLOCKED, OUT
    }

    private final ZoneManager zones;

    Copier(ZoneManager zones) {
        this.zones = zones;
    }

    // ------------------------------------------------------------------ prendre

    /**
     * Lit une sélection sur un autre fil.
     *
     * @param moves pour les déplacer, sinon pour les copier
     * @param most  blocs qu'un modèle peut avoir
     * @param then  reçoit ce qu'elle contient, sur le fil principal
     */
    public void take(Player player, World world, int[] first, int[] last, boolean moves, int most, Consumer<Taken> then) {
        int[] area = zones.area(player, world);
        if (area == null) {
            zones.later(() -> then.accept(Taken.NOTHING));
            return;
        }
        List<long[]> hung = moves ? hung(world, first, last) : List.of();
        zones.aside(() -> {
            try {
                Taken taken = taken(read(Reader.of(world)::at, world, new Area(area[0], area[1], area[2], area[3]), first, last, moves, most), hung);
                zones.later(() -> then.accept(taken));
            } catch (RuntimeException | LinkageError e) {
                zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : une sélection n'a pas pu être lue", e);
            }
        });
    }

    /** Pour chaque cadre et chaque tableau autour de cette sélection, les cases où il s'accroche. Fil principal. */
    private static List<long[]> hung(World world, int[] a, int[] b) {
        List<long[]> hung = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(ZoneManager.box(a, b).expand(1), e -> e instanceof ItemFrame || e instanceof Painting)) {
            // il est plat contre son mur : un demi-bloc plus loin, on y est
            BoundingBox wall = e.getBoundingBox().expand(-0.05).shift(((Hanging) e).getAttachedFace().getDirection().multiply(0.5));
            List<Long> found = new ArrayList<>();
            for (int x = (int) Math.floor(wall.getMinX()); x <= wall.getMaxX(); x++) {
                for (int y = (int) Math.floor(wall.getMinY()); y <= wall.getMaxY(); y++) {
                    for (int z = (int) Math.floor(wall.getMinZ()); z <= wall.getMaxZ(); z++) {
                        found.add(ZoneEditor.pack(x, y, z));
                    }
                }
            }
            hung.add(found.stream().mapToLong(Long::longValue).toArray());
        }
        return hung;
    }

    /** Les blocs d'une sélection, à leur place dans le monde et dans l'état où ils se poseront ailleurs. */
    record Read(Positions blocks, int total, Map<Material, Integer> left, boolean apart) {
    }

    Read read(Look look, World world, Area area, int[] a, int[] b, boolean moves, int most) {
        int minX = Math.max(Math.min(a[0], b[0]), area.minX()), maxX = Math.min(Math.max(a[0], b[0]), area.maxX());
        int minY = Math.max(Math.min(a[1], b[1]), world.getMinHeight()), maxY = Math.min(Math.max(a[1], b[1]), world.getMaxHeight() - 1);
        int minZ = Math.max(Math.min(a[2], b[2]), area.minZ()), maxZ = Math.min(Math.max(a[2], b[2]), area.maxZ());
        Set<Material> banned = zones.config().getBannedCut();
        Map<Kind, Kind> known = new IdentityHashMap<>();
        Positions blocks = new Positions(256);
        Map<Material, Integer> left = new EnumMap<>(Material.class);
        int total = 0;
        boolean apart = false;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    Kind kind = look.at(x, y, z);
                    if (kind == null) {
                        apart = true;
                        continue;
                    }
                    if (kind.replaceable) {
                        continue;
                    }
                    Kind put = known.get(kind);
                    if (put == null) {
                        known.put(kind, put = moves ? moved(kind, banned) : copied(kind));
                    }
                    if (put != STAYS && zones.config().isProtected(world, x, y, z)) {
                        put = STAYS;
                    }
                    if (put != STAYS && kind.twoPart) {
                        // une moitié de porte ne part pas sans l'autre
                        int px = x + kind.partnerDx, py = y + kind.partnerDy, pz = z + kind.partnerDz;
                        boolean inside = px >= minX && px <= maxX && py >= minY && py <= maxY && pz >= minZ && pz <= maxZ;
                        Kind other = inside ? look.at(px, py, pz) : null;
                        if (other == null || !kind.twins(other) || zones.config().isProtected(world, px, py, pz)) {
                            put = STAYS;
                        }
                    }
                    if (put == STAYS) {
                        if (kind.cutItems > 0) {
                            left.merge(kind.item == null ? kind.material : kind.item, 1, Integer::sum);
                        }
                    } else if (++total <= most) {
                        blocks.add(x, y, z, put);
                    }
                }
            }
        }
        return new Read(blocks, total, left, apart);
    }

    /** Il ne se prend pas. */
    private static final Kind STAYS = Kind.of(Material.VOID_AIR);

    /** L'état qu'il aurait ailleurs, posé neuf avec un objet du joueur. */
    private Kind copied(Kind kind) {
        // un pot garni, un chaudron plein, une culture : l'objet qui les pose ne les remplirait pas
        boolean itself = kind.material == kind.item || kind.item != null && kind.material.name().replace("WALL_", "").equals(kind.item.name());
        if (!itself || kind.neverCut || !zones.isPlain(kind) || zones.blocks.copyRefusal(new ItemStack(kind.item)) != null) {
            return STAYS;
        }
        Kind placed = kind.placed();
        return placed == null ? STAYS : placed;
    }

    /** L'état posé pour ce bloc, null s'il ne se copie pas. */
    public Kind copies(Kind kind) {
        Kind put = copied(kind);
        return put == STAYS ? null : put;
    }

    /** Lui-même, s'il peut partir. */
    private Kind moved(Kind kind, Set<Material> banned) {
        boolean whole = kind.item != null || Tag.FLOWER_POTS.isTagged(kind.material) || Tag.CANDLE_CAKES.isTagged(kind.material);
        // un piston sorti laisserait sa tête derrière lui
        return !whole || kind.data instanceof Piston p && p.isExtended() || !zones.isPlain(kind) || !Blocks.removable(kind, banned) ? STAYS : kind;
    }

    /** L'objet qui paie ce bloc : de la terre pour une terre labourée ou un chemin, que personne n'a en main. */
    static Material paidWith(Kind kind) {
        return kind.material == Material.FARMLAND || kind.material == Material.DIRT_PATH ? Material.DIRT : kind.item;
    }

    static Taken taken(Read read, List<long[]> hung) {
        Positions b = read.blocks;
        if (b.size == 0 || read.total > b.size) {
            return new Taken(Taken.NOTHING.model, new int[3], ZoneManager.NO_CELLS, read.total, read.left, read.apart, 0);
        }
        int[] min = {least(b.x, b.size), least(b.y, b.size), least(b.z, b.size)};
        Positions blocks = new Positions(b.size);
        int sx = 0, sy = 0, sz = 0;
        for (int i = 0; i < b.size; i++) {
            int x = b.x[i] - min[0], y = b.y[i] - min[1], z = b.z[i] - min[2];
            blocks.add(x, y, z, b.kind[i]);
            sx = Math.max(sx, x + 1);
            sy = Math.max(sy, y + 1);
            sz = Math.max(sz, z + 1);
        }
        long[] cells = b.keys();
        return new Taken(new Model(sx, sy, sz, blocks), min, cells, read.total, Model.sorted(read.left), read.apart, hung.isEmpty() ? 0 : falls(cells, hung));
    }

    /** Combien d'entre eux s'accrochent à l'une de ces cases. */
    private static int falls(long[] cells, List<long[]> hung) {
        LongSet leaving = set(cells);
        return (int) hung.stream().filter(on -> Arrays.stream(on).anyMatch(leaving::contains)).count();
    }

    private static LongSet set(long[] cells) {
        LongSet set = new LongSet(cells.length);
        for (long cell : cells) {
            set.add(cell);
        }
        return set;
    }

    private static int least(int[] values, int size) {
        return Arrays.stream(values, 0, size).min().orElse(0);
    }

    /** Ce qui manque à ce joueur, toutes pages comprises, pour avoir tous ces objets : du plus au moins. Fil principal. */
    public Map<Material, Integer> lacks(Player player, Map<Material, Integer> needs) {
        Stock worn = Stock.of(player, null);
        Map<Material, Integer> lacks = new EnumMap<>(Material.class);
        needs.forEach((item, n) -> {
            ItemStack one = new ItemStack(item);
            int has = worn.owned(one);
            if (has < n && (has = zones.pockets.count(player, one)) < n) {
                lacks.put(item, n - has);
            }
        });
        return Model.sorted(lacks);
    }

    /** Ce qu'on voit de ce modèle ({@link Model#outside}), calculé sur un autre fil. */
    public void outside(Model model, Turn turn, int most, Consumer<List<Model.Piece>> then) {
        zones.aside(() -> {
            List<Model.Piece> pieces = model.turned(turn).outside(most);
            zones.later(() -> then.accept(pieces));
        });
    }

    // ------------------------------------------------------------------ poser

    /** Ce qui arriverait à ce bloc dans cette case. */
    Room room(Look look, World world, Area area, Set<Material> banned, int x, int y, int z, Kind put, boolean moves) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !area.contains(x, z)) {
            return Room.OUT;
        }
        Kind there = look.at(x, y, z);
        if (there == null) {
            return Room.OUT;
        }
        if (there.stillAsPlaced(put)) {
            return Room.HERE;
        }
        return gives(there, put, banned, moves) && !zones.config().isProtected(world, x, y, z) ? Room.FREE : Room.BLOCKED;
    }

    /** Comme à la main : le vide, l'eau, l'herbe et la neige laissent leur place, et une dalle copiée en complète une autre. */
    private boolean gives(Kind there, Kind put, Set<Material> banned, boolean moves) {
        return there.replaceable || !moves && put.addsTo(there) || there.open && !there.twoPart && zones.isPlain(there) && Blocks.removable(there, banned);
    }

    /**
     * Regarde, sur un autre fil, ce que ce modèle ferait là.
     *
     * @param corner où va son coin
     * @param from   d'où viennent ses blocs s'ils se déplacent, null s'il est copié
     */
    public void fit(Player player, World world, Model model, Turn turn, int[] corner, From from, Consumer<Fit> then) {
        int[] a = zones.area(player, world);
        if (a == null) {
            zones.later(() -> then.accept(new Fit(0, 0, 0, model.size(), Map.of())));
            return;
        }
        Area area = new Area(a[0], a[1], a[2], a[3]);
        Set<Material> banned = zones.config().getBannedCut();
        zones.aside(() -> {
            try {
                Look look = Reader.of(world)::at;
                LongSet leaving = from == null ? null : from.cells();
                Positions blocks = model.turned(turn).blocks;
                Map<Material, Integer> needs = new EnumMap<>(Material.class);
                int[] n = new int[Room.values().length];
                for (int i = 0; i < blocks.size; i++) {
                    int x = corner[0] + blocks.x[i], y = corner[1] + blocks.y[i], z = corner[2] + blocks.z[i];
                    Kind put = blocks.kind[i];
                    boolean leaves = leaving != null && leaving.contains(ZoneEditor.pack(x, y, z));
                    Room room = leaves ? Room.FREE : room(look, world, area, banned, x, y, z, put, from != null);
                    // déplacé, un bloc a besoin de sa case même si le même y est déjà
                    room = from != null && room == Room.HERE ? Room.BLOCKED : room;
                    n[room.ordinal()]++;
                    if (from == null && room == Room.FREE && put.cutItems > 0) {
                        needs.merge(paidWith(put), put.cost(look.at(x, y, z)), Integer::sum);
                    }
                }
                Fit fit = new Fit(n[0], n[1], n[2], n[3], Model.sorted(needs));
                zones.later(() -> then.accept(fit));
            } catch (RuntimeException | LinkageError e) {
                zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : la place d'un modèle n'a pas pu être lue", e);
            }
        });
    }

    /**
     * Pose une copie de ce modèle.
     *
     * @param most blocs que l'outil peut encore changer
     * @param more la suite de la dernière pose, à laquelle il manquait des objets
     */
    public Paste copy(Player player, World world, Model model, Turn turn, int[] corner, int most, boolean more) {
        return new Paste(zones, player, world, model, turn, corner, null, most, more);
    }

    /** Déplace ces blocs : tous, ou aucun. */
    public Paste move(Player player, World world, From from, Turn turn, int[] corner, int most) {
        return new Paste(zones, player, world, from.taken.model, turn, corner, from, most, false);
    }
}

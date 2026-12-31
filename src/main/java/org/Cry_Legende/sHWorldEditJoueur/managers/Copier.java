package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager.Area;
import org.Cry_Legende.sHWorldEditJoueur.utils.Batches;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bxteam.divinemc.block.BlockBatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.IntStream;

/**
 * Copier ou déplacer tout un morceau d'île. Les blocs d'une sélection deviennent un {@link Model} ; il se pose ailleurs d'un coup ({@link Paste}), payé avec les
 * objets du joueur s'il est copié, sans rien coûter s'il est déplacé.
 *
 * <p>Un bloc copié est neuf et vide. Un bloc déplacé garde tout ce qu'on y voit : le texte d'un panneau, les motifs d'une bannière, le délai d'un répéteur. Ce qui
 * garde des objets, ce que les réglages interdisent et ce qu'un autre plugin retient à sa place restent là, sauf si ce plugin sait les faire suivre ({@link Followers}).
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
     * @param left  ceux qui restent là, du plus nombreux au moins nombreux
     * @param apart une partie est trop loin de tout joueur pour se lire
     * @param hung  pour un déplacement, cadres et tableaux accrochés à ces blocs : ils ne partiraient pas avec eux
     * @param clear il y a dans la sélection du verre, de la glace ou de l'eau ({@link Kind#clear})
     */
    public record Taken(Model model, int[] at, long[] cells, int total, Map<Left, Integer> left, boolean apart, int hung, boolean clear) {
        static final Taken NOTHING = new Taken(new Model(0, 0, 0, new Positions(0)), new int[3], ZoneManager.NO_CELLS, 0, Map.of(), false, 0, false);
    }

    /**
     * Une sorte de bloc qui ne se prend pas.
     *
     * @param name son nom dans le jeu ({@link Kind#name}), vide si messages.yml lui en donne un autre ({@code stick-kept-…}) ; {@code mark} : la métadonnée qui le
     *             retient, null si ce sont les réglages ou ce qu'il garde
     */
    public record Left(String name, String mark) {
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

        /** Celles dont le bloc peut garder quelque chose. */
        long[] tiles() {
            return IntStream.range(0, taken.cells.length).filter(i -> taken.model.blocks.kind[i].tile).mapToLong(i -> taken.cells[i]).toArray();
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

    /**
     * Ce qu'il reste à poser d'une copie commencée.
     *
     * @param cells   les cases libres qui attendent leur bloc ; {@code model} : ces blocs, comptés depuis le coin de la copie
     * @param blocked ceux qui n'ont plus leur place : la case a un autre bloc, ou sort de l'île ou du monde
     * @param needs   les objets qu'il faut pour ceux qui l'ont
     * @param apart   une partie est trop loin de tout joueur pour se lire
     */
    public record Rest(long[] cells, Model model, int blocked, Map<Material, Integer> needs, boolean apart) {
    }

    /** Un bloc du monde ou d'un lot, null là où rien ne se lit. */
    interface Look {
        Kind at(int x, int y, int z);
    }

    /** Dans un lot : le monde comme il sera une fois changé. */
    static Look look(BlockBatch batch) {
        return (x, y, z) -> {
            int state = batch.peek(x, y, z);
            return state == BlockBatch.UNKNOWN ? null : Kind.of(state);
        };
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
        Followers followers = moves ? Followers.of(zones, player, world, ZoneManager.box(first, last)) : Followers.NONE;
        aside("une sélection n'a pas pu être lue", () -> {
            Read read = read(Reader.of(world)::at, world, new Area(area[0], area[1], area[2], area[3]), first, last, moves, most, followers, null);
            long[] tiles = read.total > read.blocks.size ? ZoneManager.NO_CELLS : read.tiles();
            if (tiles.length == 0) {
                Taken taken = taken(read, hung);
                zones.later(() -> then.accept(taken));
                return;
            }
            // ce que gardent ces blocs-là ne se lit que sur le fil du serveur
            zones.later(() -> zones.look(world, tiles, s -> (moves ? zones.tied(s) : Contents.unlike(s, zones.config().getWorthlessData())) ? null : true, free -> aside("une sélection n'a pas pu être lue", () -> {
                Taken taken = taken(read.only(free.keySet()), hung);
                zones.later(() -> then.accept(taken));
            })));
        });
    }

    private void aside(String failure, Runnable work) {
        zones.aside(() -> {
            try {
                work.run();
            } catch (RuntimeException | LinkageError e) {
                zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : " + failure, e);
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
    record Read(Positions blocks, int total, Map<Left, Integer> left, boolean apart, boolean clear) {

        /** Les cases dont le bloc peut garder quelque chose. */
        long[] tiles() {
            return IntStream.range(0, blocks.size).filter(i -> blocks.kind[i].tile).mapToLong(blocks::key).toArray();
        }

        /** Parmi les blocs à contenu, ceux de ces cases seulement : ce que gardent les autres les retient. */
        Read only(Set<Long> free) {
            Positions kept = new Positions(blocks.size);
            Map<Left, Integer> more = new HashMap<>(left);
            for (int i = 0; i < blocks.size; i++) {
                Kind kind = blocks.kind[i];
                // les deux moitiés d'un lit ensemble
                if (!kind.tile || free.contains(blocks.key(i)) && free.contains(Positions.pack(blocks.x[i] + kind.partnerDx, blocks.y[i] + kind.partnerDy, blocks.z[i] + kind.partnerDz))) {
                    kept.add(blocks.x[i], blocks.y[i], blocks.z[i], kind);
                } else if (kind.cutItems > 0) {
                    more.merge(new Left(kind.name(), null), 1, Integer::sum);
                }
            }
            return new Read(kept, kept.size, more, apart, clear);
        }
    }

    /**
     * @param followers ceux que d'autres plugins font suivre
     * @param free      les cases dont le bloc à contenu peut partir, null si personne ne les a encore regardées
     */
    Read read(Look look, World world, Area area, int[] a, int[] b, boolean moves, int most, Followers followers, Set<Long> free) {
        int minX = Math.max(Math.min(a[0], b[0]), area.minX()), maxX = Math.min(Math.max(a[0], b[0]), area.maxX());
        int minY = Math.max(Math.min(a[1], b[1]), world.getMinHeight()), maxY = Math.min(Math.max(a[1], b[1]), world.getMaxHeight() - 1);
        int minZ = Math.max(Math.min(a[2], b[2]), area.minZ()), maxZ = Math.min(Math.max(a[2], b[2]), area.maxZ());
        Map<Kind, Kind> known = new IdentityHashMap<>();
        Positions blocks = new Positions(256);
        Map<Left, Integer> left = new HashMap<>();
        int total = 0;
        boolean apart = false, clear = false;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    Kind kind = look.at(x, y, z);
                    if (kind == null) {
                        apart = true;
                        continue;
                    }
                    clear |= kind.clear;
                    long cell = ZoneEditor.pack(x, y, z);
                    // un générateur en recharge : sa case est vide, il part quand même
                    boolean follows = followers.has(cell);
                    if (kind.replaceable && !follows) {
                        continue;
                    }
                    Kind put = follows ? kind : known.get(kind);
                    if (put == null) {
                        known.put(kind, put = moves ? moved(kind, followers) : copied(kind));
                    }
                    String mark = follows ? null : zones.config().protectedBy(world, x, y, z);
                    if (mark != null || free != null && kind.tile && !free.contains(cell)) {
                        put = STAYS;
                    }
                    if (put != STAYS && put.twoPart) {
                        // une moitié de porte ne part pas sans l'autre
                        int px = x + kind.partnerDx, py = y + kind.partnerDy, pz = z + kind.partnerDz;
                        boolean inside = px >= minX && px <= maxX && py >= minY && py <= maxY && pz >= minZ && pz <= maxZ;
                        Kind other = inside ? look.at(px, py, pz) : null;
                        if (other == null || !kind.twins(other) || zones.config().isProtected(world, px, py, pz)) {
                            put = STAYS;
                        }
                    }
                    if (put == STAYS) {
                        if (kind.cutItems > 0 && !UNSEEN.contains(kind.material)) {
                            // les générateurs portent un seul nom, quel que soit leur bloc du moment
                            left.merge(new Left(zones.config().names(mark) ? "" : kind.name(), mark), 1, Integer::sum);
                        }
                    } else if (++total <= most) {
                        blocks.add(x, y, z, put);
                    }
                }
            }
        }
        return new Read(blocks, total, left, apart, clear);
    }

    /** Il ne se prend pas. */
    private static final Kind STAYS = Kind.of(Material.VOID_AIR);
    /** Personne ne les voit : ce qui reste là ne se compte pas avec eux. */
    private static final Set<Material> UNSEEN = Set.of(Material.BARRIER, Material.LIGHT, Material.BUBBLE_COLUMN);

    /** L'état qu'il aurait ailleurs, posé neuf avec les objets du joueur. */
    private Kind copied(Kind kind) {
        Kind placed = zones.blocks.copyable(kind) ? kind.placed() : null;
        return placed == null ? STAYS : placed;
    }

    /** L'état posé pour ce bloc, null s'il ne se copie pas. */
    public Kind copies(Kind kind) {
        Kind put = copied(kind);
        return put == STAYS ? null : put;
    }

    /** Lui-même, s'il peut partir. Rien ne se gagne ni ne se perd : ce que le BuildStick n'a pas le droit d'enlever peut quand même changer de place. */
    private Kind moved(Kind kind, Followers followers) {
        // le feu, un portail : rien ne les pose
        boolean whole = kind.item != null || kind.twoPart || Tag.FLOWER_POTS.isTagged(kind.material) || Tag.CANDLE_CAKES.isTagged(kind.material);
        boolean unknown = zones.config().getDataBlocks().contains(kind.material) && !followers.answersFor(kind.material);
        return !whole || unknown || kind.neverCut || Blocks.isIn(kind, zones.config().getBannedMove()) ? STAYS : kind.released();
    }

    /**
     * Met ce bloc dans cette case du lot.
     *
     * @param old   celui qui y est, {@code put} : celui qui y vient
     * @param whole ce qu'il garde, null pour un bloc neuf
     */
    static void change(BlockBatch batch, int x, int y, int z, Kind old, Kind put, BlockState whole) {
        if (whole != null) {
            whole.setBlockData(put.data);
        }
        if (!(old.plain && put.plain ? batch.set(x, y, z, put.state) : batch.place(x, y, z, whole != null ? whole : put.data.createBlockState()))) {
            throw new IllegalStateException(old + " ne se change pas en " + put);
        }
    }

    static Taken taken(Read read, List<long[]> hung) {
        Positions b = read.blocks;
        if (b.size == 0 || read.total > b.size) {
            return new Taken(Taken.NOTHING.model, new int[3], ZoneManager.NO_CELLS, read.total, read.left, read.apart, 0, read.clear);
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
        return new Taken(new Model(sx, sy, sz, blocks), min, cells, read.total, Model.sorted(read.left), read.apart, hung.isEmpty() ? 0 : falls(cells, hung), read.clear);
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
        return lacks(needs, owned(player, needs));
    }

    /**
     * Combien ce joueur a de chacun de ces objets. Ses autres pages ne s'ouvrent que pour ceux dont ce qu'il porte ne suffit pas. Fil principal.
     *
     * @param needs les objets, et combien il en faut : au-delà, le compte peut s'arrêter à ce qu'il porte
     */
    public Map<Material, Integer> owned(Player player, Map<Material, Integer> needs) {
        Map<Material, Integer> owned = new HashMap<>();
        if (needs.isEmpty()) {
            return owned;
        }
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot != null && needs.containsKey(slot.getType()) && Stock.isPlain(slot)) {
                owned.merge(slot.getType(), slot.getAmount(), Integer::sum);
            }
        }
        needs.forEach((item, n) -> {
            if (owned.getOrDefault(item, 0) < n) {
                owned.put(item, zones.pockets.count(player, new ItemStack(item)));
            }
        });
        return owned;
    }

    /** Ce qui manque pour avoir tout ça, avec ce qu'on a : du plus au moins. */
    public static Map<Material, Integer> lacks(Map<Material, Integer> needs, Map<Material, Integer> owned) {
        Map<Material, Integer> lacks = new HashMap<>();
        needs.forEach((item, n) -> {
            int has = owned.getOrDefault(item, 0);
            if (has < n) {
                lacks.put(item, n - has);
            }
        });
        return Model.sorted(lacks);
    }

    /** Calcule cela sur un autre fil ; {@code then} le reçoit sur le fil principal, au tick suivant. */
    public <T> void aside(Supplier<T> what, Consumer<T> then) {
        aside("un calcul s'est arrêté", () -> {
            T found = what.get();
            zones.later(() -> then.accept(found));
        });
    }

    /** Ce qu'on voit de ce modèle ({@link Model#outside}), calculé sur un autre fil. */
    public void outside(Model model, Turn turn, int most, Consumer<List<Model.Piece>> then) {
        aside(() -> model.turned(turn).outside(most), then);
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
        if (!there.replaceable && there.stillAsPlaced(put)) {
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
        aside("la place d'un modèle n'a pas pu être lue", () -> {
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
                    int price = put.cost(look.at(x, y, z));
                    Blocks.paidWith(put).forEach(item -> needs.merge(item, price, Integer::sum));
                }
            }
            Fit fit = new Fit(n[0], n[1], n[2], n[3], Model.sorted(needs));
            zones.later(() -> then.accept(fit));
        });
    }

    /** Lit, sur un autre fil, ce qu'il reste à poser de cette copie. {@code then} reçoit null si l'île du joueur n'est pas connue. */
    public void rest(Player player, World world, Model model, Turn turn, int[] corner, Consumer<Rest> then) {
        int[] a = zones.area(player, world);
        if (a == null) {
            zones.later(() -> then.accept(null));
            return;
        }
        Area area = new Area(a[0], a[1], a[2], a[3]);
        Set<Material> banned = zones.config().getBannedCut();
        aside("la suite d'une copie n'a pas pu être lue", () -> {
            Look look = Reader.of(world)::at;
            Model whole = model.turned(turn);
            Positions left = new Positions(256);
            Map<Material, Integer> needs = new EnumMap<>(Material.class);
            int blocked = 0;
            boolean apart = false;
            for (int i = 0; i < whole.blocks.size; i++) {
                int x = corner[0] + whole.blocks.x[i], y = corner[1] + whole.blocks.y[i], z = corner[2] + whole.blocks.z[i];
                Kind put = whole.blocks.kind[i];
                boolean inside = y >= world.getMinHeight() && y < world.getMaxHeight() && area.contains(x, z);
                Kind there = inside ? look.at(x, y, z) : null;
                if (inside && there == null) {
                    apart = true;
                    continue;
                }
                switch (room(look, world, area, banned, x, y, z, put, false)) {
                    case FREE -> {
                        left.add(whole.blocks.x[i], whole.blocks.y[i], whole.blocks.z[i], put);
                        if (put.cutItems > 0) {
                            int price = put.cost(there);
                            Blocks.paidWith(put).forEach(item -> needs.merge(item, price, Integer::sum));
                        }
                    }
                    case HERE -> {
                    }
                    default -> blocked++;
                }
            }
            long[] cells = new long[left.size];
            for (int i = 0; i < cells.length; i++) {
                cells[i] = ZoneEditor.pack(corner[0] + left.x[i], corner[1] + left.y[i], corner[2] + left.z[i]);
            }
            Rest rest = new Rest(cells, new Model(whole.sx, whole.sy, whole.sz, left), blocked, Model.sorted(needs), apart);
            zones.later(() -> then.accept(rest));
        });
    }

    /** Ce qu'on voit de ces cases, qui ont toutes ce bloc, comptées depuis ce coin ({@link Model#outside}). Calculé sur un autre fil. */
    public void outside(long[] cells, BlockData block, int[] corner, int most, Consumer<List<Model.Piece>> then) {
        aside(() -> {
            Kind kind = Kind.of(block);
            Positions blocks = new Positions(cells.length);
            for (long c : cells) {
                blocks.add(ZoneEditor.x(c) - corner[0], ZoneEditor.y(c) - corner[1], ZoneEditor.z(c) - corner[2], kind);
            }
            return new Model(0, 0, 0, blocks).outside(most);
        }, then);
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

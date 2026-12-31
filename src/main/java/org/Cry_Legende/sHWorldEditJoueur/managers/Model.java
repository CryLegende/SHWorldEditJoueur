package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Des blocs pris ensemble, prêts à se poser ailleurs. Rien n'y change une fois pris. Tout fil. */
public final class Model {

    /** Un morceau de ce qu'on en voit : un bloc, ou un pavé du même bloc. */
    public record Piece(int x, int y, int z, int lx, int ly, int lz, BlockData block) {
    }

    private static final int[][] AROUND = {{0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    /** Largeur, hauteur, profondeur. */
    public final int sx, sy, sz;
    /** Ses blocs, comptés depuis son coin, du bas vers le haut. */
    final Positions blocks;
    /** Le même, dans le dernier sens demandé. */
    private volatile Turned last;
    private volatile BlockData main;

    private record Turned(Turn turn, Model model) {
    }

    Model(int sx, int sy, int sz, Positions blocks) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.blocks = blocks;
    }

    public int size() {
        return blocks.size;
    }

    /** Le même, tourné. */
    public Model turned(Turn turn) {
        if (turn.equals(Turn.NONE)) {
            return this;
        }
        Turned known = last;
        if (known != null && known.turn.equals(turn)) {
            return known.model;
        }
        Map<Kind, Kind> kinds = new IdentityHashMap<>();
        Positions turned = new Positions(blocks.size);
        for (int i = 0; i < blocks.size; i++) {
            int x = blocks.x[i], z = blocks.z[i];
            turned.add(turn.x(x, z, sx, sz), blocks.y[i], turn.z(x, z, sx, sz), kinds.computeIfAbsent(blocks.kind[i], turn::of));
        }
        Model model = new Model(turn.across() ? sz : sx, sy, turn.across() ? sx : sz, turned);
        last = new Turned(turn, model);
        return model;
    }

    /** Les objets qu'il faut pour le poser en entier, du plus demandé au moins demandé. */
    public Map<Material, Integer> needs() {
        Map<Material, Integer> needs = new EnumMap<>(Material.class);
        blocks.kinds().forEach((kind, n) -> {
            if (kind.cutItems > 0) {
                Blocks.paidWith(kind).forEach(item -> needs.merge(item, n * kind.cutItems, Integer::sum));
            }
        });
        return sorted(needs);
    }

    /** Son bloc le plus présent. */
    public BlockData main() {
        BlockData known = main;
        if (known == null) {
            main = known = blocks.kinds().entrySet().stream().filter(e -> !e.getKey().replaceable).max(Map.Entry.comparingByValue()).map(e -> e.getKey().data).orElseGet(Material.STONE::createBlockData);
        }
        return known;
    }

    /** Le même, où chaque bloc devient ce que {@code put} en fait. Null : il n'en est plus. */
    public Model kept(UnaryOperator<Kind> put) {
        Map<Kind, Optional<Kind>> known = new IdentityHashMap<>();
        Positions kept = new Positions(blocks.size);
        for (int i = 0; i < blocks.size; i++) {
            Kind kind = known.computeIfAbsent(blocks.kind[i], k -> Optional.ofNullable(put.apply(k))).orElse(null);
            if (kind != null) {
                kept.add(blocks.x[i], blocks.y[i], blocks.z[i], kind);
            }
        }
        return new Model(sx, sy, sz, kept);
    }

    /** Du plus nombreux au moins nombreux. */
    static <K> Map<K, Integer> sorted(Map<K, Integer> amounts) {
        Map<K, Integer> sorted = new LinkedHashMap<>();
        amounts.entrySet().stream().sorted(Map.Entry.<K, Integer>comparingByValue().reversed()).forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    /**
     * Ce qu'on en voit du dehors, en {@code most} morceaux au plus. Un par bloc s'il y en a assez peu ; sinon les blocs pareils qui se touchent n'en font qu'un, et
     * les plus gros passent d'abord.
     */
    public List<Piece> outside(int most) {
        Map<Long, Kind> at = new HashMap<>(blocks.size * 2);
        for (int i = 0; i < blocks.size; i++) {
            at.put(blocks.key(i), blocks.kind[i]);
        }
        Map<Kind, Boolean> full = new IdentityHashMap<>();
        List<Integer> seen = new ArrayList<>();
        for (int i = 0; i < blocks.size; i++) {
            // la case vide d'un générateur en recharge
            if (blocks.kind[i].replaceable) {
                continue;
            }
            for (int[] d : AROUND) {
                Kind beside = at.get(Positions.pack(blocks.x[i] + d[0], blocks.y[i] + d[1], blocks.z[i] + d[2]));
                if (beside == null || !full.computeIfAbsent(beside, k -> k.data.isOccluding())) {
                    seen.add(i);
                    break;
                }
            }
        }
        List<Piece> pieces = new ArrayList<>();
        if (seen.size() <= most) {
            for (int i : seen) {
                pieces.add(new Piece(blocks.x[i], blocks.y[i], blocks.z[i], 1, 1, 1, blocks.kind[i].data));
            }
            return pieces;
        }
        // des pavés de plus en plus longs : l'image d'un bloc étirée dix fois ne lui ressemble plus
        Map<Kind, Boolean> cubes = new IdentityHashMap<>();
        for (int longest = 2; ; longest *= 2) {
            pieces = joined(at, cubes, seen, longest);
            if (pieces.size() <= most || longest >= 64) {
                break;
            }
        }
        pieces.sort(Comparator.comparingInt((Piece p) -> p.lx * p.ly * p.lz).reversed());
        return pieces.size() > most ? List.copyOf(pieces.subList(0, most)) : pieces;
    }

    /** Il remplit toute sa case, le verre et les feuilles aussi : un pavé de ce bloc lui ressemble encore. */
    private static boolean cube(Kind kind) {
        if (kind.data.isOccluding()) {
            return true;
        }
        Collection<BoundingBox> shape = kind.data.getCollisionShape(new Location(Bukkit.getWorlds().getFirst(), 0, 0, 0)).getBoundingBoxes();
        return shape.size() == 1 && shape.iterator().next().getVolume() > 0.999;
    }

    private List<Piece> joined(Map<Long, Kind> at, Map<Kind, Boolean> cubes, List<Integer> seen, int longest) {
        List<Piece> pieces = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        for (int i : seen) {
            int x = blocks.x[i], y = blocks.y[i], z = blocks.z[i];
            Kind kind = blocks.kind[i];
            if (used.contains(blocks.key(i))) {
                continue;
            }
            int lx = 1, ly = 1, lz = 1;
            if (cubes.computeIfAbsent(kind, Model::cube)) {
                while (lx < longest && same(at, used, kind, x + lx, y, z, 1, 1, 1)) {
                    lx++;
                }
                while (lz < longest && same(at, used, kind, x, y, z + lz, lx, 1, 1)) {
                    lz++;
                }
                while (ly < longest && same(at, used, kind, x, y + ly, z, lx, 1, lz)) {
                    ly++;
                }
            }
            for (int a = 0; a < lx; a++) {
                for (int b = 0; b < ly; b++) {
                    for (int c = 0; c < lz; c++) {
                        used.add(Positions.pack(x + a, y + b, z + c));
                    }
                }
            }
            pieces.add(new Piece(x, y, z, lx, ly, lz, kind.data));
        }
        return pieces;
    }

    /** Ce pavé n'a que ce bloc-là, et aucun n'est déjà pris. */
    private static boolean same(Map<Long, Kind> at, Set<Long> used, Kind kind, int x, int y, int z, int lx, int ly, int lz) {
        for (int a = 0; a < lx; a++) {
            for (int b = 0; b < ly; b++) {
                for (int c = 0; c < lz; c++) {
                    long key = Positions.pack(x + a, y + b, z + c);
                    if (at.get(key) != kind || used.contains(key)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}

package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Slab;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Les blocs montrés d'avance, un par case. Ils n'existent que chez le porteur du BuildStick. */
final class GhostBlocks {

    /** Un bloc qui viendra dans le vide se montre plus petit, et entier dès que le bouton s'enfonce ; celui qui en remplacera un autre le recouvre tout juste. */
    static final double NEW = 0.5, WHOLE = 1, OVER = 1.014;
    /** Celui qui suit le regard glisse d'une case à l'autre en tant de ticks, et saute au-delà de tant de blocs. */
    private static final int GLIDE = 2, JUMP = 4;

    static final class Ghost {
        final int id = SpigotReflectionUtil.generateEntityId();
        final BlockData block;
        double size;
        private int light;

        private Ghost(BlockData block, int light) {
            this.block = block;
            this.light = light;
        }
    }

    final Map<Cell, Ghost> cells = new LinkedHashMap<>();
    private final List<PacketWrapper<?>> batch;

    /** {@code batch} : où il écrit ce qu'il faut dire au client. */
    GhostBlocks(List<PacketWrapper<?>> batch) {
        this.batch = batch;
    }

    /** Montre ces cases, chacune à sa taille, et retire les autres. */
    void show(Map<Cell, Double> wanted, BlockData block, World world) {
        List<Integer> gone = new ArrayList<>();
        cells.entrySet().removeIf(e -> {
            if (wanted.containsKey(e.getKey()) && e.getValue().block.equals(block)) return false;
            gone.add(e.getValue().id);
            return true;
        });
        remove(gone);
        wanted.forEach((c, size) -> {
            Ghost g = cells.get(c);
            if (g == null) {
                cells.put(c, spawn(c, block, light(c, world, size > 1), size));
            } else if (g.size != size) {
                grow(g, size, 2);
            }
        });
    }

    /** Un seul bloc, qui suit le regard : le même glisse jusqu'à sa nouvelle case, au lieu de s'éteindre ici pour renaître là. */
    void follow(Cell c, double size, BlockData block, World world) {
        Map.Entry<Cell, Ghost> now = cells.size() == 1 ? cells.entrySet().iterator().next() : null;
        Cell from = now == null ? null : now.getKey();
        if (now == null || from.equals(c) || !now.getValue().block.equals(block)
            || Math.abs(from.x() - c.x()) + Math.abs(from.y() - c.y()) + Math.abs(from.z() - c.z()) > JUMP) {
            show(Map.of(c, size), block, world);
            return;
        }
        Ghost g = now.getValue();
        cells.clear();
        cells.put(c, g);
        batch.add(new WrapperPlayServerEntityTeleport(g.id, new Vector3d(c.x(), c.y(), c.z()), 0, 0, false));
        int light = light(c, world, size > 1);
        if (light != g.light) {
            g.light = light;
            batch.add(new WrapperPlayServerEntityMetadata(g.id, List.of(new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, light))));
        }
        if (g.size != size) {
            grow(g, size, GLIDE);
        }
    }

    void clear() {
        List<Integer> gone = cells.values().stream().map(g -> g.id).toList();
        cells.clear();
        remove(gone);
    }

    /** Ils s'en vont : leurs numéros, à retirer dans un instant. {@code shrink} : ils se referment d'ici là. */
    List<Integer> leave(boolean shrink) {
        List<Integer> gone = new ArrayList<>();
        cells.values().forEach(g -> {
            if (shrink) grow(g, 0.01, 2);
            gone.add(g.id);
        });
        cells.clear();
        return gone;
    }

    void remove(Collection<Integer> ids) {
        if (!ids.isEmpty()) batch.add(new WrapperPlayServerDestroyEntities(ids.stream().mapToInt(i -> i).toArray()));
    }

    private Ghost spawn(Cell c, BlockData block, int light, double size) {
        Ghost g = new Ghost(block, light);
        g.size = size;
        batch.add(new WrapperPlayServerSpawnEntity(g.id, Optional.of(UUID.randomUUID()), EntityTypes.BLOCK_DISPLAY, new Vector3d(c.x(), c.y(), c.z()), 0f, 0f, 0f, 0, Optional.empty()));
        batch.add(new WrapperPlayServerEntityMetadata(g.id, List.of(new EntityData<>(Numeros.BLOC, EntityDataTypes.BLOCK_STATE, state(block)), new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, light),
            new EntityData<>(Numeros.DUREE_DEPLACEMENT, EntityDataTypes.INT, GLIDE), new EntityData<>(Numeros.DECALAGE, EntityDataTypes.VECTOR3F, offset(block, size)),
            new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f((float) size, (float) size, (float) size)))));
        return g;
    }

    void grow(Ghost g, double s, int ticks) {
        g.size = s;
        batch.add(new WrapperPlayServerEntityMetadata(g.id, List.of(new EntityData<>(Numeros.DELAI_FONDU, EntityDataTypes.INT, 0), new EntityData<>(Numeros.DUREE_FONDU, EntityDataTypes.INT, ticks),
            new EntityData<>(Numeros.DECALAGE, EntityDataTypes.VECTOR3F, offset(g.block, s)), new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f((float) s, (float) s, (float) s)))));
    }

    /** Il grandit depuis son milieu ; une dalle, depuis son milieu à elle. */
    private static Vector3f offset(BlockData block, double s) {
        double y = block instanceof Slab d && d.getType() != Slab.Type.DOUBLE ? d.getType() == Slab.Type.TOP ? 0.75 : 0.25 : 0.5;
        return new Vector3f((float) (0.5 * (1 - s)), (float) (y * (1 - s)), (float) (0.5 * (1 - s)));
    }

    static int state(BlockData d) {
        return SpigotConversionUtil.fromBukkitBlockData(d).getGlobalId();
    }

    /** La lumière d'une case, comme le jeu l'écrit. Dans un bloc plein il fait noir : la plus claire de ses voisines. */
    private static int light(Cell c, World w, boolean solid) {
        Block b = c.in(w);
        int block = b.getLightFromBlocks(), sky = b.getLightFromSky();
        if (solid) for (int[] d : new int[][] {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) {
            Block v = b.getRelative(d[0], d[1], d[2]);
            block = Math.max(block, v.getLightFromBlocks());
            sky = Math.max(sky, v.getLightFromSky());
        }
        return block << 4 | sky << 20;
    }
}

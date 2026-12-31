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
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model.Piece;
import org.Cry_Legende.socle.Numeros;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Les blocs d'un modèle, un peu plus petits que des vrais, à la place où il se poserait. Un seul affichage porte tous les autres : le modèle glisse d'une case à
 * l'autre avec un seul message.
 */
final class ModelDisplay {

    /** Combien de morceaux au plus : un petit PC les dessine sans peine. */
    static final int MOST = 500;
    /**
     * Celui qui porte les autres est à tant de blocs au-dessus, plus haut que le monde : un affichage dont la place sort de l'écran ne se dessine plus, même s'il se
     * montre ailleurs, sauf là-haut.
     */
    private static final int ABOVE = 400;
    private static final float SEEN_FROM = 16, GAP = 0.035f;
    private static final int GLIDE = 2;

    private final int carrier = SpigotReflectionUtil.generateEntityId();
    private final List<Integer> ids = new ArrayList<>();
    private boolean shown;

    boolean shown() {
        return shown;
    }

    /** Montre ces morceaux, comptés depuis ce coin, à la place de ceux d'avant. */
    void show(List<Piece> pieces, int[] corner, List<PacketWrapper<?>> batch) {
        Vector3d at = place(corner);
        if (!shown) {
            shown = true;
            spawn(carrier, at, batch);
            batch.add(new WrapperPlayServerEntityMetadata(carrier, List.of(new EntityData<>(Numeros.DUREE_DEPLACEMENT, EntityDataTypes.INT, GLIDE))));
        } else {
            move(corner, batch);
        }
        int before = ids.size();
        for (int i = 0; i < pieces.size(); i++) {
            Piece p = pieces.get(i);
            boolean fresh = i >= ids.size();
            if (fresh) {
                ids.add(SpigotReflectionUtil.generateEntityId());
                spawn(ids.get(i), at, batch);
            }
            List<EntityData<?>> d = new ArrayList<>(5);
            d.add(new EntityData<>(Numeros.BLOC, EntityDataTypes.BLOCK_STATE, GhostBlocks.state(p.block())));
            d.add(new EntityData<>(Numeros.DECALAGE, EntityDataTypes.VECTOR3F, new Vector3f(p.x() + GAP, p.y() + GAP - ABOVE, p.z() + GAP)));
            d.add(new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f(p.lx() - 2 * GAP, p.ly() - 2 * GAP, p.lz() - 2 * GAP)));
            if (fresh) {
                d.add(new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, 15 << 4 | 15 << 20));
                d.add(new EntityData<>(Numeros.PORTEE, EntityDataTypes.FLOAT, SEEN_FROM));
            }
            batch.add(new WrapperPlayServerEntityMetadata(ids.get(i), d));
        }
        if (ids.size() > pieces.size()) {
            List<Integer> extra = ids.subList(pieces.size(), ids.size());
            batch.add(new WrapperPlayServerDestroyEntities(extra.stream().mapToInt(i -> i).toArray()));
            extra.clear();
        }
        if (ids.size() != before) {
            batch.add(new WrapperPlayServerSetPassengers(carrier, ids.stream().mapToInt(i -> i).toArray()));
        }
    }

    void move(int[] corner, List<PacketWrapper<?>> batch) {
        if (shown) {
            batch.add(new WrapperPlayServerEntityTeleport(carrier, place(corner), 0, 0, false));
        }
    }

    void hide(List<PacketWrapper<?>> batch) {
        if (shown) {
            shown = false;
            ids.add(carrier);
            batch.add(new WrapperPlayServerDestroyEntities(ids.stream().mapToInt(i -> i).toArray()));
            ids.clear();
        }
    }

    private static Vector3d place(int[] corner) {
        return new Vector3d(corner[0], corner[1] + ABOVE, corner[2]);
    }

    private static void spawn(int id, Vector3d at, List<PacketWrapper<?>> batch) {
        batch.add(new WrapperPlayServerSpawnEntity(id, Optional.of(UUID.randomUUID()), EntityTypes.BLOCK_DISPLAY, at, 0f, 0f, 0f, 0, Optional.empty()));
    }
}

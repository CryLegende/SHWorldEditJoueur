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
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.Location;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Les touches qui bougent ce qu'un joueur tient, écrites autour, chacune du côté où elle pousse. Elles ont la même taille à l'écran où qu'elles soient, et se lisent
 * à travers les blocs. Au fil des aperçus seulement, comme {@link StickSight}.
 */
final class KeysDisplay {

    /** Celles de son jeu, dans l'ordre de {@link Steps} : il les lit telles qu'il les a réglées. */
    private static final String[] KEYS = {"key.forward", "key.back", "key.left", "key.right", "key.jump", "key.sneak"};
    private static final int BACKGROUND = 0xD0101014, GLIDE = 2;
    /** La taille d'un texte à un bloc de distance. */
    private static final double SIZE = 0.19;

    private final int[] ids = new int[Steps.KEYS];
    private final double[][] places = new double[Steps.KEYS][];
    private final float[] sizes = new float[Steps.KEYS];

    KeysDisplay() {
        Arrays.setAll(ids, i -> SpigotReflectionUtil.generateEntityId());
    }

    /** Chacune à ce point, null : elle ne se montre pas. */
    void show(double[][] at, Location eyes, ConfigManager config, List<PacketWrapper<?>> batch) {
        List<Integer> gone = new ArrayList<>();
        for (int k = 0; k < Steps.KEYS; k++) {
            double[] p = at[k];
            if (p == null) {
                if (places[k] != null) {
                    gone.add(ids[k]);
                    places[k] = null;
                }
                continue;
            }
            Vector3d place = new Vector3d(p[0], p[1], p[2]);
            float size = (float) Math.clamp(Math.sqrt(Math.pow(p[0] - eyes.getX(), 2) + Math.pow(p[1] - eyes.getY(), 2) + Math.pow(p[2] - eyes.getZ(), 2)) * SIZE, 0.5, 60);
            boolean fresh = places[k] == null;
            if (fresh) {
                batch.add(new WrapperPlayServerSpawnEntity(ids[k], Optional.of(UUID.randomUUID()), EntityTypes.TEXT_DISPLAY, place, 0f, 0f, 0f, 0, Optional.empty()));
            } else if (!Arrays.equals(p, places[k])) {
                batch.add(new WrapperPlayServerEntityTeleport(ids[k], place, 0, 0, false));
            }
            if (fresh || size != sizes[k]) {
                List<EntityData<?>> d = new ArrayList<>();
                d.add(new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f(size, size, size)));
                if (fresh) {
                    Component text = Message.icon(config, k == Steps.UP ? "stick-key-up" : k == Steps.DOWN ? "stick-key-down" : "stick-key").part("key", Component.keybind(KEYS[k])).text();
                    d.add(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, text));
                    d.add(new EntityData<>(Numeros.FOND, EntityDataTypes.INT, BACKGROUND));
                    // se lit à travers les blocs
                    d.add(new EntityData<>(Numeros.STYLE_TEXTE, EntityDataTypes.BYTE, (byte) 2));
                    d.add(new EntityData<>(Numeros.FACE_AU_JOUEUR, EntityDataTypes.BYTE, (byte) 3));
                    d.add(new EntityData<>(Numeros.DUREE_DEPLACEMENT, EntityDataTypes.INT, GLIDE));
                    d.add(new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, 15 << 4 | 15 << 20));
                    d.add(new EntityData<>(Numeros.PORTEE, EntityDataTypes.FLOAT, 10f));
                }
                batch.add(new WrapperPlayServerEntityMetadata(ids[k], d));
            }
            places[k] = p;
            sizes[k] = size;
        }
        if (!gone.isEmpty()) {
            batch.add(new WrapperPlayServerDestroyEntities(gone.stream().mapToInt(i -> i).toArray()));
        }
    }

    void hide(List<PacketWrapper<?>> batch) {
        show(new double[Steps.KEYS][], null, null, batch);
    }
}

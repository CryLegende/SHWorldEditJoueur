package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Dans quel état un bloc se pose à la main, là où un joueur clique : contre ce mur, sous ce plafond, tourné vers lui, ajouté à la dalle qui y est. Le calcul est
 * celui du jeu, pour tous ses blocs et ceux à venir. S'il change de nom un jour, {@link BlockShapes} en devine l'essentiel.
 */
final class Placement {

    /**
     * @param block son état
     * @param into  il prend la case du bloc cliqué (herbe, ou le même bloc auquel il s'ajoute), pas celle d'à côté
     */
    record Placed(BlockData block, boolean into) {
    }

    /** Les blocs que le jeu pose toujours dans le même état, où que le joueur clique : la plupart. */
    private final Map<Material, Boolean> alike = new ConcurrentHashMap<>();
    /** Le bloc mural d'un objet qui en a un : torche, bannière, tête, panneau. */
    private static final Map<Material, Optional<Material>> ON_WALLS = new ConcurrentHashMap<>();

    private final Logger logger;
    private Method player, stack, direction, state, ofState, choose, into, toBukkit;
    private Constructor<?> point, position, hit, context;
    private Object hand;
    private volatile boolean working;

    Placement(Logger logger) {
        this.logger = logger;
        try {
            String cb = Bukkit.getServer().getClass().getPackage().getName(), mc = "net.minecraft.";
            player = Class.forName(cb + ".entity.CraftPlayer").getMethod("getHandle");
            stack = Class.forName(cb + ".inventory.CraftItemStack").getMethod("asNMSCopy", ItemStack.class);
            direction = Class.forName(cb + ".block.CraftBlock").getMethod("blockFaceToNotch", BlockFace.class);
            state = Class.forName(cb + ".block.data.CraftBlockData").getMethod("getState");
            Class<?> base = Class.forName(mc + "world.level.block.state.BlockBehaviour$BlockStateBase");
            ofState = base.getMethod("getBlock");
            toBukkit = base.getMethod("asBlockData");
            Class<?> vec = Class.forName(mc + "world.phys.Vec3"), side = Class.forName(mc + "core.Direction"), at = Class.forName(mc + "core.BlockPos"),
                clicked = Class.forName(mc + "world.phys.BlockHitResult"), hands = Class.forName(mc + "world.InteractionHand"), where = Class.forName(mc + "world.item.context.BlockPlaceContext");
            point = vec.getConstructor(double.class, double.class, double.class);
            position = at.getConstructor(int.class, int.class, int.class);
            hit = clicked.getConstructor(vec, side, at, boolean.class);
            context = where.getConstructor(Class.forName(mc + "world.entity.player.Player"), hands, Class.forName(mc + "world.item.ItemStack"), clicked);
            hand = hands.getEnumConstants()[0];
            choose = Class.forName(mc + "world.level.block.Block").getMethod("getStateForPlacement", where);
            into = where.getMethod("replacingClickedOnBlock");
            working = true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken(String.valueOf(e));
        }
    }

    private void broken(String why) {
        working = false;
        logger.warning("BuildStick : le jeu ne dit plus dans quel sens un bloc se pose, le plugin le devine (" + why + ").");
    }

    boolean working() {
        return working;
    }

    /** Null si ce bloc ne peut pas se poser là. À ne demander que si {@link #working}. */
    Placed of(Player who, Block clicked, BlockFace face, Vector at, Material item) {
        // un bloc plein garde sa place : la réponse est connue d'avance
        if (alike.computeIfAbsent(item, this::alike) && Kind.of(clicked).cube) {
            return new Placed(item.createBlockData(), false);
        }
        try {
            Object where = context.newInstance(player.invoke(who), hand, stack.invoke(null, new ItemStack(item)),
                hit.newInstance(point.newInstance(at.getX(), at.getY(), at.getZ()), direction.invoke(null, face), position.newInstance(clicked.getX(), clicked.getY(), clicked.getZ()), false));
            Object chosen = null;
            Material wall = face.getModY() == 0 ? onWalls(item) : null;
            if (wall != null) {
                chosen = state(wall, where);
            }
            if (chosen == null) {
                chosen = state(item, where);
            }
            return chosen == null ? null : new Placed((BlockData) toBukkit.invoke(chosen), (boolean) into.invoke(where));
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken(String.valueOf(e));
            return null;
        }
    }

    /** Ce bloc n'a pas de règle à lui pour choisir son état, ni de bloc mural. */
    private boolean alike(Material item) {
        try {
            Object block = ofState.invoke(state.invoke(item.createBlockData()));
            return onWalls(item) == null && block.getClass().getMethod(choose.getName(), choose.getParameterTypes()).getDeclaringClass() == choose.getDeclaringClass();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private Object state(Material block, Object where) throws ReflectiveOperationException {
        return choose.invoke(ofState.invoke(state.invoke(block.createBlockData())), where);
    }

    private static Material onWalls(Material item) {
        return ON_WALLS.computeIfAbsent(item, i -> {
            for (Material m : Material.values()) {
                if (m != i && !m.isLegacy() && m.isBlock() && !m.isItem() && m.createBlockData() instanceof Directional d && d.getPlacementMaterial() == i) {
                    return Optional.of(m);
                }
            }
            return Optional.empty();
        }).orElse(null);
    }
}

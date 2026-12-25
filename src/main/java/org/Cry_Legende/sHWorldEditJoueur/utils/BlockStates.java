package org.Cry_Legende.sHWorldEditJoueur.utils;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.registry.state.Property;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockType;
import com.sk89q.worldedit.world.block.BlockTypes;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import org.bukkit.Material;
import org.bukkit.Tag;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Tables indexées par numéro d'état de bloc FAWE (celui des tableaux de {@link SectionReader}), construites une fois
 * au démarrage. Les parcours hors du thread principal n'y font que des lectures de tableau.
 */
public final class BlockStates {

    /** Taille des tables : tout numéro d'état tient dans un char, aucune lecture ne peut sortir du tableau. */
    private static final int SIZE = 1 << 16;

    /** Air, eau ou lave (tous niveaux) : /place peut y poser. */
    public final boolean[] replaceable = new boolean[SIZE];
    /** Matériau Bukkit de l'état (null : état inconnu). */
    public final Material[] material = new Material[SIZE];
    /**
     * Objet qui pose ce bloc (torche murale : torche, carottes : carotte, varech : varech...), null s'il n'y en a pas.
     * Sert aux objets rendus par /cut et aux interdictions de banned-blocks.cut, écrites avec des noms d'objets.
     */
    public final Material[] item = new Material[SIZE];
    /** Air, ou bloc qu'un joueur ne peut pas casser en survie (bedrock, barrière, cadre de portail de l'End...). */
    public final boolean[] neverCut = new boolean[SIZE];
    /** Le bloc porte une entité de bloc : contenu éventuel à vérifier avant /cut. */
    public final boolean[] tile = new boolean[SIZE];
    /**
     * Objets rendus par /cut pour ce bloc : 0 pour la moitié haute d'une porte ou d'une grande plante et la tête
     * d'un lit (l'autre moitié rend l'objet), 2 pour une dalle double, le nombre de bougies, cornichons de mer, œufs,
     * pétales ou couches de neige, 1 sinon.
     */
    public final byte[] cutItems = new byte[SIZE];
    /** Blocs retirés du compte de l'île par SuperiorSkyblock2 : 2 pour une dalle double, 1 sinon (comme son calcul). */
    public final byte[] islandAmount = new byte[SIZE];
    /**
     * Bloc en deux parties (porte, grande plante, lit) : décalage vers l'autre moitié. {@link #twoPart} faux sinon.
     */
    public final boolean[] twoPart = new boolean[SIZE];
    public final byte[] partnerDx = new byte[SIZE];
    public final byte[] partnerDy = new byte[SIZE];
    public final byte[] partnerDz = new byte[SIZE];

    /**
     * Propriétés qu'un voisin, la redstone, l'eau ou le temps changent sans que le bloc soit rempli, entamé ou empilé
     * (barrière raccordée, lampe allumée, cactus qui pousse...). Une propriété absente d'ici, même nouvelle, compte.
     */
    private static final Set<String> NEUTRAL = Set.of("north", "south", "east", "west", "up", "down", "shape", "snowy",
        "distance", "bottom", "in_wall", "attached", "thickness", "tilt", "waterlogged", "age", "stage",
        "powered", "power", "lit", "signal_fire", "triggered", "enabled", "extended", "locked", "open", "occupied",
        "delay", "mode", "inverted", "note", "instrument");

    /** Propriétés dont le nombre est celui des objets posés : bougies, cornichons de mer, œufs, pétales, feuilles mortes. */
    private static final Set<String> COUNTED = Set.of("candles", "pickles", "eggs", "flower_amount", "segment_amount");

    /**
     * Ce qu'un joueur choisit en posant un bloc, en plus du nombre : son sens, sa moitié, ses raccords. Un bloc demandé
     * dans un état garde ces propriétés-là et elles seules ({@link #placed}). Une propriété absente d'ici, même nouvelle,
     * revient à celle d'un bloc neuf : une verrue du Nether posée mûre, une ruche ou un composteur posés pleins
     * rendraient plus que ce qu'ils ont coûté.
     */
    private static final Set<String> CHOSEN = Set.of("axis", "facing", "rotation", "half", "shape", "face", "attachment",
        "orientation", "hanging", "vertical_direction", "open", "north", "south", "east", "west", "up", "down");

    /** Les six faces d'un bloc qui s'accroche à ses voisins. */
    private static final Set<String> FACES = Set.of("north", "south", "east", "west", "up", "down");

    /** Objet qui pose chaque bloc, par matériau de bloc. */
    private final Map<Material, Material> itemOfBlock = new EnumMap<>(Material.class);

    public BlockStates(Logger logger) {
        BlockState[] states = BlockTypesCache.states;
        Set<BlockType> replaceableTypes = Set.of(BlockTypes.AIR, BlockTypes.CAVE_AIR, BlockTypes.VOID_AIR,
            BlockTypes.WATER, BlockTypes.LAVA);
        Map<BlockType, Material> materials = new HashMap<>();
        Map<BlockType, Material> items = new HashMap<>();
        int unknown = 0;
        for (int i = 0; i < Math.min(states.length, SIZE); i++) {
            BlockState state = states[i];
            // État réservé de FAWE (numéro 0, hors du monde) : aucun matériau, jamais coupé ni rempli
            if (state == null || state.getBlockType() == BlockTypes.__RESERVED__) {
                neverCut[i] = true;
                continue;
            }
            BlockType type = state.getBlockType();
            Material m = materials.computeIfAbsent(type, BlockStates::toMaterial);
            material[i] = m;
            replaceable[i] = replaceableTypes.contains(type);
            if (m == null) {
                neverCut[i] = true;
                unknown++;
                continue;
            }
            Material placing = items.computeIfAbsent(type, t -> itemOf(t, m));
            item[i] = placing;
            if (placing != null) {
                itemOfBlock.put(m, placing);
            }
            neverCut[i] = m.isAir() || hardness(m) < 0;
            tile[i] = type.getMaterial().isTile();
            cutItems[i] = (byte) cutItems(type, state);
            islandAmount[i] = (byte) (isDoubleSlab(type, state) ? 2 : 1);
            partner(i, type, state);
        }
        if (unknown > 0) {
            logger.warning(unknown + " états de bloc FAWE sans matériau Bukkit : /cut ne les coupera pas.");
        }
    }

    /**
     * Le bloc est-il encore celui qui a été posé ? Même type, et rien d'ajouté ni d'enlevé : une dalle doublée, un gâteau
     * entamé, une deuxième bougie ou un composteur rempli sont devenus autre chose.
     */
    public boolean sameAsPlaced(char now, char placed) {
        if (now == placed) return true;
        BlockState current = BlockTypesCache.states[now];
        BlockState original = BlockTypesCache.states[placed];
        if (current == null || original == null || current.getBlockType() != original.getBlockType()) return false;
        BlockType type = current.getBlockType();
        for (String property : type.getPropertyMap().keySet()) {
            if (!NEUTRAL.contains(property) && !Objects.equals(value(type, current, property), value(type, original, property))) {
                return false;
            }
        }
        return true;
    }

    /** Objet qui pose ce bloc (le bloc lui-même s'il est un objet), null s'il n'y en a pas. */
    public Material itemOf(Material block) {
        return itemOfBlock.get(block);
    }

    /**
     * État posé pour un bloc demandé dans l'état {@code wanted} : ce que le joueur choisit ({@link #CHOSEN} et le nombre)
     * est gardé, le reste est celui d'un bloc neuf. Sans eau, et des feuilles qui ne tombent pas. Un bloc fait d'une
     * plaque par face (lichen, veine de sculk, résine) n'en garde qu'une : à la main, chacune rend un objet.
     *
     * @return null si ce bloc ne tient pas dans cet état (lichen sans aucune face)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static BlockState placed(BlockState wanted) {
        BlockType type = wanted.getBlockType();
        Map<String, ? extends Property<?>> properties = type.getPropertyMap();
        boolean onePerFace = properties.containsKey("waterlogged") && properties.keySet().containsAll(FACES);
        boolean attached = false;
        BlockState placed = type.getDefaultState();
        for (Map.Entry<String, ? extends Property<?>> entry : properties.entrySet()) {
            String name = entry.getKey();
            Property property = entry.getValue();
            Object value;
            if (name.equals("waterlogged")) {
                value = false;
            } else if (name.equals("persistent")) {
                value = true;
            } else if (onePerFace && FACES.contains(name)) {
                value = !attached && Boolean.TRUE.equals(wanted.getState(property));
                attached |= (boolean) value;
            } else if (CHOSEN.contains(name) || isCount(type, name) || (name.equals("type") && isSlab(type))) {
                value = wanted.getState(property);
            } else {
                continue;
            }
            placed = placed.with(property, value);
        }
        return onePerFace && !attached ? null : placed;
    }

    /**
     * État posé à la place de {@code replaced} : {@code placed}, tourné comme le bloc qu'il remplace. Un toit d'escaliers garde
     * ses quatre pentes, des bûches leur axe, des dalles leur moitié : les propriétés {@link #CHOSEN} que les deux blocs ont,
     * et le type entre deux dalles, viennent de l'ancien quand le nouveau connaît leur valeur.
     *
     * <p>Le nombre d'objets, lui, ne change jamais : un état qui en demanderait un autre (dalle double à la place d'une simple)
     * est laissé pour {@code placed}.
     *
     * @param placed état rendu par {@link #placed}
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public BlockState placedOver(BlockState placed, BlockState replaced) {
        BlockType type = placed.getBlockType();
        BlockType before = replaced.getBlockType();
        boolean slabs = isSlab(type) && isSlab(before);
        BlockState turned = placed;
        for (Map.Entry<String, ? extends Property<?>> entry : type.getPropertyMap().entrySet()) {
            String name = entry.getKey();
            Property property = entry.getValue();
            Property same = before.getPropertyMap().get(name);
            if (same == null || !(CHOSEN.contains(name) || (slabs && name.equals("type")))) {
                continue;
            }
            Object value = replaced.getState(same);
            if (property.getValues().contains(value)) {
                turned = turned.with(property, value);
            }
        }
        turned = placed(turned);
        return turned != null && cutItems[turned.getOrdinalChar()] == cutItems[placed.getOrdinalChar()] ? turned : placed;
    }

    /**
     * Ces deux blocs sont-ils de la même famille : deux escaliers, deux bûches, deux vitres ? Avoir la même propriété ne suffit
     * pas, le sol en ardoise des abîmes a un axe comme les bûches couchées qu'on pose à sa place.
     */
    public static boolean sameFamily(Material block, Material other) {
        return family(block).equals(family(other));
    }

    /** Le dernier mot du nom, que les blocs d'une famille partagent. Bûches, bois et tiges, qui en ont plusieurs, n'en font qu'une. */
    private static String family(Material block) {
        String name = block.name();
        return Tag.LOGS.isTagged(block) ? "LOG" : name.substring(name.lastIndexOf('_') + 1);
    }

    /** Ces deux états sont-ils les deux moitiés d'une même porte, grande plante ou lit ? */
    public boolean twins(char half, char other) {
        return twoPart[half] && twoPart[other] && material[half] == material[other]
            && partnerDx[other] == -partnerDx[half]
            && partnerDy[other] == -partnerDy[half]
            && partnerDz[other] == -partnerDz[half];
    }

    private static Material toMaterial(BlockType type) {
        try {
            return BukkitAdapter.adapt(type);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Material itemOf(BlockType type, Material block) {
        if (block.isItem()) {
            return block;
        }
        try {
            Material placing = BukkitAdapter.adapt(type.getDefaultState()).getPlacementMaterial();
            return placing != null && placing.isItem() && !placing.isAir() ? placing : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static float hardness(Material m) {
        return m.isBlock() ? m.getHardness() : -1;
    }

    private static int cutItems(BlockType type, BlockState state) {
        // Portes, grandes fleurs, hautes herbes, plante carnivore, petite feuille tombante : la moitié haute ne rend rien.
        // Les escaliers et trappes ont aussi « half », mais avec top/bottom : jamais « upper ».
        if ("upper".equals(value(type, state, "half"))) return 0;
        if ("head".equals(value(type, state, "part"))) return 0;
        if (isDoubleSlab(type, state)) return 2;
        for (String property : type.getPropertyMap().keySet()) {
            if (isCount(type, property) && value(type, state, property) instanceof Integer amount) return amount;
        }
        return 1;
    }

    /** Cette propriété compte-t-elle les objets posés dans le bloc ? */
    private static boolean isCount(BlockType type, String property) {
        return COUNTED.contains(property) || (type == BlockTypes.SNOW && property.equals("layers"));
    }

    /** Moitié haute ou basse (« half » upper/lower), pied ou tête de lit (« part » foot/head, selon « facing »). */
    private void partner(int i, BlockType type, BlockState state) {
        Object half = value(type, state, "half");
        if ("upper".equals(half) || "lower".equals(half)) {
            twoPart[i] = true;
            partnerDy[i] = (byte) ("upper".equals(half) ? -1 : 1);
            return;
        }
        Object part = value(type, state, "part");
        Object facing = value(type, state, "facing");
        if (("foot".equals(part) || "head".equals(part)) && facing instanceof String f) {
            int dx = switch (f) { case "east" -> 1; case "west" -> -1; default -> 0; };
            int dz = switch (f) { case "south" -> 1; case "north" -> -1; default -> 0; };
            if (dx == 0 && dz == 0) return;
            int sign = "foot".equals(part) ? 1 : -1;   // la tête est devant le pied, dans le sens de facing
            twoPart[i] = true;
            partnerDx[i] = (byte) (dx * sign);
            partnerDz[i] = (byte) (dz * sign);
        }
    }

    private static boolean isDoubleSlab(BlockType type, BlockState state) {
        return isSlab(type) && "double".equals(value(type, state, "type"));
    }

    private static boolean isSlab(BlockType type) {
        return type.id().endsWith("_slab");
    }

    private static Object value(BlockType type, BlockState state, String property) {
        Property<?> p = type.getPropertyMap().get(property);
        if (p == null) return null;
        Object v = state.getState(p);
        return v instanceof String s ? s.toLowerCase() : v;
    }
}

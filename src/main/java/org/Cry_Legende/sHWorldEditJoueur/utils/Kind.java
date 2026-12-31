package org.Cry_Legende.sHWorldEditJoueur.utils;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Fence;
import org.bukkit.block.data.type.GlassPane;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Wall;
import org.bukkit.util.BoundingBox;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.stream.Collectors;

/**
 * Ce qu'il faut savoir d'un bloc dans un état donné. Il n'y en a qu'un par état, calculé la première fois qu'on le voit : deux états se comparent avec
 * {@code ==}, et regarder un bloc revient à lire des champs. Tout fil.
 *
 * <p>Les propriétés d'un bloc sont lues par leur nom, dans le texte que le jeu en donne : celles d'une prochaine version comptent sans rien changer ici.
 */
public final class Kind {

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
    private static final Set<String> CHOSEN = Set.of("axis", "facing", "rotation", "half", "hinge", "shape", "face", "attachment",
        "orientation", "hanging", "vertical_direction", "open", "north", "south", "east", "west", "up", "down");

    /** Les six faces d'un bloc qui s'accroche à ses voisins. */
    private static final Set<String> FACES = Set.of("north", "south", "east", "west", "up", "down");

    /** Air, eau, lave : on peut y poser. */
    private static final Set<Material> FREE = EnumSet.of(Material.AIR, Material.CAVE_AIR, Material.VOID_AIR, Material.WATER, Material.LAVA);

    private static final Map<BlockData, Kind> KNOWN = new ConcurrentHashMap<>(1024);
    /** Les blocs qui n'ont qu'un état, par numéro de matériau : le matériau les dit, et il se lit plus vite. */
    private static final AtomicReferenceArray<Kind> SINGLE = new AtomicReferenceArray<>(Material.values().length);
    /** Par numéro d'état, avec {@link Batches}. */
    private static final AtomicReferenceArray<Kind> STATES = new AtomicReferenceArray<>(Batches.states());
    private static final Map<Material, Facts> MATERIALS = new ConcurrentHashMap<>();
    /** L'état posé pour un bloc demandé ; lui-même : il ne tient pas dans cet état. */
    private static final Map<Kind, Kind> PLACED = new ConcurrentHashMap<>();

    /** Ce qui ne change pas d'un état à l'autre d'un même bloc. */
    private record Facts(Material item, boolean neverCut, boolean tile) {
        static Facts of(Material m) {
            return MATERIALS.computeIfAbsent(m, Facts::read);
        }

        private static Facts read(Material m) {
            BlockData data = m.createBlockData();
            Material item = m.isItem() ? m : data.getPlacementMaterial();
            return new Facts(item == null || item.isAir() || !item.isItem() ? null : item, m.isAir() || m.getHardness() < 0, data.createBlockState() instanceof TileState);
        }
    }

    /** L'état lui-même : ni modifié, ni donné à un autre plugin sans copie. */
    public final BlockData data;
    public final Material material;
    /**
     * Objet qui pose ce bloc (torche murale : torche, carottes : carotte, varech : varech...), null s'il n'y en a pas.
     * Sert aux objets rendus et aux interdictions de banned-blocks.cut, écrites avec des noms d'objets.
     */
    public final Material item;
    /** Air, eau ou lave (tous niveaux) : on peut y poser. */
    public final boolean replaceable;
    /** Herbe, neige, liane... : à la main, un bloc posé là prend sa place. */
    public final boolean open;
    /** Air, ou bloc qu'un joueur ne peut pas casser en survie (bedrock, barrière, cadre de portail de l'End...). */
    public final boolean neverCut;
    /** Le bloc porte une entité de bloc : contenu éventuel à vérifier avant de l'enlever. */
    public final boolean tile;
    /** Son numéro pour {@link Batches}, -1 sans eux ; {@link #plain} : il n'a rien de plus que son état, un lot peut le poser et l'enlever. */
    public final int state;
    public final boolean plain;
    /** Clôture, muret, vitre, escalier : il se relie à ses voisins. */
    public final boolean joins;
    /**
     * Objets rendus quand on enlève ce bloc : 0 pour la moitié haute d'une porte ou d'une grande plante et la tête
     * d'un lit (l'autre moitié rend l'objet), 2 pour une dalle double, le nombre de bougies, cornichons de mer, œufs,
     * pétales ou couches de neige, 1 sinon.
     */
    public final int cutItems;
    /** Blocs retirés du compte de l'île par SuperiorSkyblock2 : 2 pour une dalle double, 1 sinon (comme son calcul). */
    public final int islandAmount;
    /** Bloc en deux parties (porte, grande plante, lit) : décalage vers l'autre moitié. */
    public final boolean twoPart;
    public final int partnerDx, partnerDy, partnerDz;

    private final Map<String, String> properties;
    /** {@link #tall}, -1 tant que personne ne l'a demandé. */
    private volatile double tall = -1;

    private Kind(BlockData data) {
        this.data = data;
        state = Batches.stateOf(data);
        plain = Batches.isPlain(state);
        material = data.getMaterial();
        properties = properties(data);
        Facts facts = Facts.of(material);
        item = facts.item;
        neverCut = facts.neverCut;
        tile = facts.tile;
        replaceable = FREE.contains(material);
        open = data.isReplaceable();
        joins = data instanceof Fence || data instanceof Wall || data instanceof GlassPane || data instanceof Stairs;
        boolean doubled = data instanceof Slab s && s.getType() == Slab.Type.DOUBLE;
        islandAmount = doubled ? 2 : 1;
        cutItems = doubled ? 2 : cutItems();

        int dx = 0, dy = 0, dz = 0;
        String half = properties.get("half"), part = properties.get("part"), facing = properties.get("facing");
        // Les escaliers et trappes ont aussi « half », mais avec top et bottom
        if ("upper".equals(half) || "lower".equals(half)) {
            dy = "upper".equals(half) ? -1 : 1;
        } else if (facing != null && ("foot".equals(part) || "head".equals(part))) {
            int sign = "foot".equals(part) ? 1 : -1;   // la tête est devant le pied, dans le sens de facing
            dx = sign * switch (facing) { case "east" -> 1; case "west" -> -1; default -> 0; };
            dz = sign * switch (facing) { case "south" -> 1; case "north" -> -1; default -> 0; };
        }
        partnerDx = dx;
        partnerDy = dy;
        partnerDz = dz;
        twoPart = dx != 0 || dy != 0 || dz != 0;
    }

    /** L'état de ce bloc. Il n'est pas gardé tel quel : l'appelant peut continuer à le changer. */
    public static Kind of(BlockData data) {
        Kind known = KNOWN.get(data);
        if (known == null) {
            known = KNOWN.computeIfAbsent(data.clone(), Kind::new);
            if (known.properties.isEmpty()) {
                SINGLE.set(known.material.ordinal(), known);
            }
        }
        return known;
    }

    /** L'état qui porte ce numéro ({@link #state}). */
    public static Kind of(int state) {
        Kind known = STATES.get(state);
        if (known == null) {
            STATES.set(state, known = of(Batches.dataOf(state)));
        }
        return known;
    }

    /** Ce bloc du monde. */
    public static Kind of(Block block) {
        Kind single = SINGLE.get(block.getType().ordinal());
        return single != null ? single : of(block.getBlockData());
    }

    /** L'état d'un bloc neuf. */
    public static Kind of(Material block) {
        return of(block.createBlockData());
    }

    /** Objet qui pose ce bloc (le bloc lui-même s'il est un objet), null s'il n'y en a pas. */
    public static Material itemOf(Material block) {
        return block.isBlock() ? Facts.of(block).item : null;
    }

    /**
     * Le bloc est-il encore celui qui a été posé ? Même type, et rien d'ajouté ni d'enlevé : une dalle doublée, un gâteau
     * entamé, une deuxième bougie ou un composteur rempli sont devenus autre chose.
     */
    public boolean stillAsPlaced(Kind placed) {
        return this == placed || material == placed.material
            && properties.entrySet().stream().allMatch(p -> NEUTRAL.contains(p.getKey()) || Objects.equals(p.getValue(), placed.properties.get(p.getKey())));
    }

    /**
     * État posé pour un bloc demandé dans cet état : ce que le joueur choisit ({@link #CHOSEN} et le nombre)
     * est gardé, le reste est celui d'un bloc neuf. Sans eau, et des feuilles qui ne tombent pas. Un bloc fait d'une
     * plaque par face (lichen, veine de sculk, résine) n'en garde qu'une : à la main, chacune rend un objet.
     *
     * @return null si ce bloc ne tient pas dans cet état (lichen sans aucune face)
     */
    public Kind placed() {
        Kind placed = PLACED.get(this);
        if (placed == null) {
            Kind made = made();
            PLACED.put(this, placed = made == null ? NONE : made);
        }
        return placed == NONE ? null : placed;
    }

    private Kind made() {
        boolean onePerFace = properties.containsKey("waterlogged") && properties.keySet().containsAll(FACES);
        boolean attached = false;
        Map<String, String> kept = new LinkedHashMap<>(of(material).properties);
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String name = entry.getKey(), value = entry.getValue();
            if (name.equals("waterlogged")) {
                value = "false";
            } else if (name.equals("persistent")) {
                value = "true";
            } else if (onePerFace && FACES.contains(name)) {
                boolean here = !attached && value.equals("true");
                attached |= here;
                value = String.valueOf(here);
            } else if (!CHOSEN.contains(name) && !isCount(name) && !(name.equals("type") && data instanceof Slab)) {
                continue;
            }
            kept.put(name, value);
        }
        return onePerFace && !attached ? null : with(kept);
    }

    /**
     * État posé à la place de {@code replaced} : celui-ci, tourné comme le bloc qu'il remplace. Un toit d'escaliers garde
     * ses quatre pentes, des bûches leur axe, des dalles leur moitié : les propriétés {@link #CHOSEN} que les deux blocs ont,
     * et le type entre deux dalles, viennent de l'ancien quand le nouveau connaît leur valeur.
     *
     * <p>Une dalle double se remplace par une dalle double, une simple par une simple. Pour le reste, le nombre d'objets ne change jamais : un état qui en
     * demanderait un autre est laissé pour celui-ci, qui est un état rendu par {@link #placed}.
     */
    public Kind placedOver(Kind replaced) {
        boolean slabs = data instanceof Slab && replaced.data instanceof Slab;
        Kind turned = this;
        for (String name : properties.keySet()) {
            String value = replaced.properties.get(name);
            if (value == null || value.equals(turned.properties.get(name)) || !(CHOSEN.contains(name) || slabs && name.equals("type"))) {
                continue;
            }
            Map<String, String> other = new LinkedHashMap<>(turned.properties);
            other.put(name, value);
            try {
                turned = with(other);
            } catch (IllegalArgumentException e) {
                // cette valeur-là n'existe pas pour lui
            }
        }
        turned = turned.placed();
        return turned != null && (slabs || turned.cutItems == cutItems) ? turned : this;
    }

    /**
     * Posé là, ce bloc s'ajoute-t-il à celui qui y est au lieu de prendre sa place ? Une dalle complète la même dalle, une bougie se met à côté d'une autre.
     * L'ancien reste, seul ce qui s'ajoute se paie ({@link #cost}).
     */
    public boolean addsTo(Kind before) {
        return material == before.material && before.cutItems > 0 && cutItems > before.cutItems;
    }

    /** Jusqu'où monte ce qu'on y heurte : 1 pour un bloc entier, la moitié pour une dalle basse, 1,5 pour une clôture, 0 si l'on passe au travers. */
    public double tall() {
        double t = tall;
        if (t < 0) {
            // la forme d'un bloc à contenu peut dépendre de ce qu'il garde : entier
            t = tile ? 1 : 0;
            if (!tile && !material.isAir()) {
                for (BoundingBox b : data.getCollisionShape(new Location(Bukkit.getWorlds().getFirst(), 0, 0, 0)).getBoundingBoxes()) {
                    t = Math.max(t, b.getMaxY());
                }
            }
            tall = t;
        }
        return t;
    }

    /** Objets qu'il faut pour que cet état prenne la place de celui-là. */
    public int cost(Kind before) {
        return addsTo(before) ? cutItems - before.cutItems : cutItems;
    }

    /**
     * Ces deux blocs sont-ils de la même famille : deux escaliers, deux bûches, deux vitres ? Avoir la même propriété ne suffit
     * pas, le sol en ardoise des abîmes a un axe comme les bûches couchées qu'on pose à sa place.
     */
    public boolean sameFamily(Kind other) {
        return family(material).equals(family(other.material));
    }

    /** Ces deux états sont-ils les deux moitiés d'une même porte, grande plante ou lit ? */
    public boolean twins(Kind other) {
        return twoPart && other.twoPart && material == other.material
            && other.partnerDx == -partnerDx && other.partnerDy == -partnerDy && other.partnerDz == -partnerDz;
    }

    @Override
    public String toString() {
        return data.getAsString();
    }

    // ------------------------------------------------------------------

    /** Le dernier mot du nom, que les blocs d'une famille partagent. Bûches, bois et tiges, qui en ont plusieurs, n'en font qu'une. */
    private static String family(Material block) {
        String name = block.name();
        return Tag.LOGS.isTagged(block) ? "LOG" : name.substring(name.lastIndexOf('_') + 1);
    }

    private int cutItems() {
        // Portes, grandes fleurs, hautes herbes, plante carnivore, petite feuille tombante : la moitié haute ne rend rien
        if ("upper".equals(properties.get("half")) || "head".equals(properties.get("part"))) return 0;
        for (Map.Entry<String, String> p : properties.entrySet()) {
            if (isCount(p.getKey())) return Integer.parseInt(p.getValue());
        }
        return 1;
    }

    /** Cette propriété compte-t-elle les objets posés dans le bloc ? */
    private boolean isCount(String property) {
        return COUNTED.contains(property) || material == Material.SNOW && property.equals("layers");
    }

    private Kind with(Map<String, String> other) {
        if (other.isEmpty()) return of(material);
        return of(Bukkit.createBlockData(material, other.entrySet().stream().map(p -> p.getKey() + '=' + p.getValue()).collect(Collectors.joining(",", "[", "]"))));
    }

    /** « minecraft:oak_stairs[facing=north,half=top] » : chaque propriété et sa valeur. */
    private static Map<String, String> properties(BlockData data) {
        String text = data.getAsString();
        int open = text.indexOf('[');
        Map<String, String> read = new LinkedHashMap<>();
        if (open >= 0) {
            for (String pair : text.substring(open + 1, text.length() - 1).split(",")) {
                int equal = pair.indexOf('=');
                read.put(pair.substring(0, equal), pair.substring(equal + 1));
            }
        }
        return read;
    }

    /** « Ne se pose pas », dans {@link #PLACED}. */
    private static final Kind NONE = of(Material.VOID_AIR);
}

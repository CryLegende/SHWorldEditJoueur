package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

/** Les réglages de buildsticks.yml, relus d'un bloc. */
public final class StickSettings {

    /**
     * Une sorte de BuildStick.
     *
     * @param id     sa clé dans le fichier, écrite sur les objets donnés
     * @param blocks blocs que change un BuildStick neuf
     * @param image  l'outil qu'on voit dans la barre
     * @param look   l'empreinte de son apparence : quand elle change, ceux qui circulent sont refaits
     */
    record Kind(String id, int blocks, String name, List<String> description, Material image, int look) {
    }

    /**
     * La recharge contre des SHCoins.
     *
     * @param price   SHCoins par bloc, 0 : pas de recharge
     * @param groups  le prix d'un bloc pour les groupes qui paient moins
     * @param amounts quantités proposées, de la plus petite à la plus grande
     */
    record Refill(double price, Map<String, Double> groups, List<Integer> amounts) {

        /** Un joueur est d'un groupe s'il a cette permission, suivie de son nom. */
        static final String GROUP = "shworldeditjoueur.group.";

        /** Ce que la fenêtre a de place. */
        static final int MOST_AMOUNTS = 7;

        boolean on() {
            return price > 0 && !amounts.isEmpty();
        }

        /** Ce que lui coûte un bloc : le plus bas des prix auxquels il a droit. */
        double unit(Predicate<String> allowed) {
            double best = price;
            for (Map.Entry<String, Double> e : groups.entrySet()) {
                if (e.getValue() < best && allowed.test(GROUP + e.getKey())) {
                    best = e.getValue();
                }
            }
            return best;
        }

        /** Le prix de tant de blocs à ce prix-là, en SHCoins entiers. */
        static double total(double unit, int blocks) {
            return Math.ceil(unit * blocks);
        }

        /** Le prix d'un bloc, comme on l'écrit : 25 ou 2,5. */
        static String text(double unit) {
            return java.math.BigDecimal.valueOf(unit).stripTrailingZeros().toPlainString().replace('.', ',');
        }

        /** Un grade ferait payer moins que ce prix. */
        boolean cheaper(double unit) {
            return groups.values().stream().anyMatch(p -> p < unit);
        }

        static Refill read(YamlConfiguration yaml, Logger logger) {
            double price = yaml.getDouble("refill.price");
            if (!Double.isFinite(price) || price < 0) {
                logger.warning("buildsticks.yml, refill.price : un prix de 0 ou plus est attendu, la recharge est fermée.");
                price = 0;
            }
            List<Integer> amounts = yaml.getIntegerList("refill.amounts").stream().filter(n -> n > 0 && n <= StickItems.MOST).distinct().sorted().toList();
            if (amounts.size() > MOST_AMOUNTS) {
                logger.warning("buildsticks.yml, refill.amounts : " + MOST_AMOUNTS + " quantités au plus, les plus grandes sont ignorées.");
                amounts = amounts.subList(0, MOST_AMOUNTS);
            }
            Map<String, Double> groups = new LinkedHashMap<>();
            ConfigurationSection section = yaml.getConfigurationSection("refill.group-prices");
            for (String group : section == null ? List.<String>of() : section.getKeys(false)) {
                if (section.get(group) instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() > 0) {
                    groups.put(group, n.doubleValue());
                } else {
                    // jamais de blocs gratuits pour une faute de frappe
                    logger.warning("buildsticks.yml, refill.group-prices." + group + " : un prix plus grand que 0 est attendu, ce groupe paie comme les autres.");
                }
            }
            return new Refill(price, groups, List.copyOf(amounts));
        }
    }

    /**
     * Copier et déplacer.
     *
     * @param open  tous les joueurs y ont droit ; sinon, seulement ceux qui ont {@link StickManager#ADVANCED}
     * @param most  blocs d'un modèle au plus
     * @param saved modèles gardés par joueur, 0 : aucun
     */
    record Advanced(boolean open, int most, int saved) {

        /** Ce que la fenêtre a de place. */
        static final int MOST_SAVED = 14;

        static Advanced read(YamlConfiguration yaml) {
            return new Advanced(yaml.getBoolean("advanced.open"), Math.clamp(yaml.getInt("advanced.max-blocks"), 1, 200_000), Math.clamp(yaml.getInt("advanced.saved"), 0, MOST_SAVED));
        }
    }

    /**
     * Les chantiers d'un joueur.
     *
     * @param most   combien il peut en avoir à la fois
     * @param kept   combien de temps reste celui auquel il ne touche plus (ms), 0 : sans fin
     * @param forget et le reste d'une copie dont il n'a aucun bloc (ms)
     * @param pieces morceaux qu'il en voit, tous ensemble
     */
    record Sites(int most, long kept, long forget, int pieces) {

        /** Ce que la fenêtre a de place. */
        static final int MOST = 14;

        static Sites read(YamlConfiguration yaml) {
            return new Sites(Math.clamp(yaml.getInt("sites.max"), 1, MOST), Math.max(0, yaml.getLong("sites.keep-days")) * 86_400_000L,
                Math.max(0, yaml.getLong("sites.forget-minutes")) * 60_000L, Math.clamp(yaml.getInt("sites.pieces"), 0, 2000));
        }
    }

    /**
     * Les couleurs d'un geste.
     *
     * @param zone  celles de la zone qu'il dessine
     * @param site  celles de son chantier, ou du modèle qu'il tient
     * @param glass le verre qui couvre un bloc qu'un clic enlèverait ou changerait
     */
    record Colours(Look zone, Look site, Material glass) {
    }

    /** Un son : « NOM [volume] [hauteur] ». */
    record Tone(Sound sound, float volume, float pitch) {

        /** Null s'il est muet, ou inconnu : la console le dit alors. */
        static Tone read(String text, Logger logger, String where) {
            if (text == null || text.isBlank() || text.strip().equalsIgnoreCase("none")) {
                return null;
            }
            String[] parts = text.strip().split("\\s+");
            Sound sound = NomsJeu.son(parts[0], logger, where);
            return sound == null ? null : new Tone(sound, number(parts, 1, logger, where), number(parts, 2, logger, where));
        }

        private static float number(String[] parts, int at, Logger logger, String where) {
            try {
                return parts.length > at ? Math.clamp(Float.parseFloat(parts[at]), 0, 2) : 1;
            } catch (NumberFormatException e) {
                logger.warning(where + " : « " + parts[at] + " » n'est pas un nombre, 1 à la place.");
                return 1;
            }
        }
    }

    /** Jusqu'où porte un BuildStick, en blocs : au-delà, le jeu lui-même n'accepte plus de clic. */
    private static final double LONGEST_REACH = 60;

    final Map<String, Kind> kinds;
    final double reach;
    final int side, cells;
    final double visible;
    /** Combien de temps une zone attend un joueur parti (ms). */
    final long kept;
    /** Le temps que les blocs changés un par un, pour tous les joueurs, prennent ensemble au serveur, par tick (ns). */
    final long budget;
    final Refill refill;
    /** Vide, un BuildStick se casse ; sinon il reste, à recharger ou à réunir avec un autre. */
    final boolean breaks;
    final Advanced advanced;
    final Sites sites;
    /** Les couleurs de chaque geste, et celles d'un modèle qui ne tient pas là où il regarde. */
    final Map<StickSession.Mode, Colours> colours;
    final Look blocked;
    private final Map<Cue, Tone> sounds;
    private final Map<String, Material> icons;
    /** Les icônes de la fenêtre déjà faites : elles ne changent qu'avec les réglages et les textes, relus ensemble. */
    final Map<String, ItemStack> ready = new ConcurrentHashMap<>();

    private StickSettings(Map<String, Kind> kinds, double reach, int side, int cells, double visible, long kept, long budget, Refill refill, boolean breaks, Advanced advanced, Sites sites,
                          Map<StickSession.Mode, Colours> colours, Look blocked, Map<Cue, Tone> sounds, Map<String, Material> icons) {
        this.kinds = kinds;
        this.reach = reach;
        this.side = side;
        this.cells = cells;
        this.visible = visible;
        this.kept = kept;
        this.budget = budget;
        this.refill = refill;
        this.breaks = breaks;
        this.advanced = advanced;
        this.sites = sites;
        this.colours = colours;
        this.blocked = blocked;
        this.sounds = sounds;
        this.icons = icons;
    }

    public static StickSettings read(YamlConfiguration yaml, Logger logger) {
        double reach = Math.clamp(yaml.getDouble("zone.reach"), 5, LONGEST_REACH);
        Map<String, Kind> kinds = new LinkedHashMap<>();
        ConfigurationSection sticks = yaml.getConfigurationSection("sticks");
        for (String id : sticks == null ? List.<String>of() : sticks.getKeys(false)) {
            ConfigurationSection s = sticks.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            int blocks = Math.clamp(s.getInt("blocks"), 0, StickItems.MOST);
            if (blocks == 0) {
                logger.warning("buildsticks.yml, sticks." + id + ".blocks : un nombre de blocs plus grand que 0 est attendu, ce BuildStick est ignoré.");
                continue;
            }
            Material image = s.isSet("image") ? NomsJeu.materiau(s.getString("image"), logger, "buildsticks.yml, sticks." + id + ".image") : null;
            if (image == null || !image.isItem() || image.isAir()) {
                image = Material.GOLDEN_SHOVEL;
            }
            String name = s.getString("name", id);
            List<String> description = List.copyOf(s.getStringList("description"));
            kinds.put(id, new Kind(id, blocks, name, description, image, Objects.hash(name, description, image.name(), reach, StickItems.VERSION)));
        }
        Map<String, Material> icons = new HashMap<>();
        for (String key : List.of("set", "replace", "remove", "zone", "none", "refill", "undo", "copy", "move", "models", "mirror", "save", "drop", "back", "all", "erase", "rename", "frame", "inside")) {
            Material icon = NomsJeu.materiau(yaml.getString("icons." + key), logger, "buildsticks.yml, icons." + key);
            icons.put(key, icon == null || !icon.isItem() || icon.isAir() ? Material.PAPER : icon);
        }
        Material drawn = block(yaml, "colors.drawn", Material.WHITE_CONCRETE, logger), lit = block(yaml, "colors.aimed", Material.YELLOW_CONCRETE, logger);
        Map<StickSession.Mode, Colours> colours = new EnumMap<>(StickSession.Mode.class);
        for (StickSession.Mode mode : StickSession.Mode.values()) {
            String at = "colors." + mode.key;
            colours.put(mode, new Colours(new Look(veil(yaml, at + ".veil", logger), drawn, lit), new Look(0, block(yaml, at + ".edges", Material.WHITE_CONCRETE, logger), lit),
                block(yaml, at + ".glass", Material.WHITE_STAINED_GLASS, logger)));
        }
        Map<Cue, Tone> sounds = new EnumMap<>(Cue.class);
        for (Cue cue : Cue.values()) {
            Tone tone = Tone.read(yaml.getString("sounds." + cue.key), logger, "buildsticks.yml, sounds." + cue.key);
            if (tone != null) {
                sounds.put(cue, tone);
            }
        }
        return new StickSettings(kinds, reach, Math.clamp(yaml.getInt("zone.max-side"), 1, 512), Math.clamp(yaml.getInt("zone.max-cells"), 1, 1_000_000), Math.clamp(yaml.getDouble("zone.visible-distance"), 8, 128),
            Math.max(0, yaml.getLong("zone.keep-minutes")) * 60_000, (long) (Math.clamp(yaml.getDouble("zone.work-ms"), 0.05, 20) * 1_000_000), Refill.read(yaml, logger), yaml.getBoolean("break-when-empty"), Advanced.read(yaml), Sites.read(yaml),
            colours, new Look(veil(yaml, "colors.blocked.veil", logger), drawn, lit), sounds, icons);
    }

    private static int veil(YamlConfiguration yaml, String at, Logger logger) {
        Integer veil = Look.veil(yaml.getString(at));
        if (veil == null) {
            logger.warning("buildsticks.yml, " + at + " : une couleur puis un pourcentage sont attendus, comme \"#60E07C 28\". Cette zone n'a pas de voile.");
            return 0;
        }
        return veil;
    }

    /** Le bloc écrit là ; {@code otherwise} s'il n'y en a pas. */
    private static Material block(YamlConfiguration yaml, String at, Material otherwise, Logger logger) {
        Material found = NomsJeu.materiau(yaml.getString(at), logger, "buildsticks.yml, " + at);
        if (found != null && (!found.isBlock() || found.isAir())) {
            logger.warning("buildsticks.yml, " + at + " : « " + yaml.getString(at) + " » n'est pas un bloc, " + otherwise.name() + " à la place.");
            return otherwise;
        }
        return found == null ? otherwise : found;
    }

    /** Ce son, chez ce joueur seul. {@code volume} et {@code pitch} : de combien ils changent ceux du fichier. Tout fil. */
    void play(Player player, Cue cue, float volume, float pitch) {
        Tone tone = sounds.get(cue);
        if (tone != null) {
            player.playSound(player, tone.sound, SoundCategory.PLAYERS, tone.volume * volume, tone.pitch * pitch);
        }
    }

    Material icon(String key) {
        return icons.getOrDefault(key, Material.PAPER);
    }
}

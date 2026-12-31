package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.socle.NomsJeu;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final Map<String, Material> icons;

    private StickSettings(Map<String, Kind> kinds, double reach, int side, int cells, double visible, long kept, long budget, Refill refill, boolean breaks, Advanced advanced, Map<String, Material> icons) {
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
        for (String key : List.of("set", "replace", "remove", "zone", "none", "refill", "undo", "copy", "move", "models", "mirror", "save", "drop")) {
            Material icon = NomsJeu.materiau(yaml.getString("icons." + key), logger, "buildsticks.yml, icons." + key);
            icons.put(key, icon == null || !icon.isItem() || icon.isAir() ? Material.PAPER : icon);
        }
        return new StickSettings(kinds, reach, Math.clamp(yaml.getInt("zone.max-side"), 1, 512), Math.clamp(yaml.getInt("zone.max-cells"), 1, 1_000_000), Math.clamp(yaml.getDouble("zone.visible-distance"), 8, 128),
            Math.max(0, yaml.getLong("zone.keep-minutes")) * 60_000, (long) (Math.clamp(yaml.getDouble("zone.work-ms"), 0.05, 20) * 1_000_000), Refill.read(yaml, logger), yaml.getBoolean("break-when-empty"), Advanced.read(yaml), icons);
    }

    Material icon(String key) {
        return icons.getOrDefault(key, Material.PAPER);
    }
}

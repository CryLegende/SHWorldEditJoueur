package org.Cry_Legende.sHWorldEditJoueur.config;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.NomsJeu;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSettings;
import org.Cry_Legende.socle.Couleurs;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Gère le chargement, l'analyse et l'accès aux valeurs de config.yml et de buildsticks.yml, et aux textes de messages.yml.
 * Centralise la configuration pour faciliter la maintenance et l'accès aux données.
 */
public class ConfigManager {

    private final SHWorldEditJoueur plugin;

    // Le reload construit de nouvelles valeurs puis les remplace d'un bloc : les champs sont volatiles et les
    // collections jamais modifiées sur place (elles sont lues pendant les actions, qui peuvent durer plusieurs ticks).

    // Settings
    private volatile int undoTime = 300;
    private volatile boolean announcePlaced;
    private volatile Map<Material, ItemStack> replaceGiveMap = new HashMap<>();
    // Des ensembles : ils sont lus pour chaque bloc d'une zone
    private volatile Set<Material> bannedPlace = EnumSet.noneOf(Material.class);
    private volatile Set<Material> bannedCut = EnumSet.noneOf(Material.class);
    private volatile Set<Material> bannedMove = EnumSet.noneOf(Material.class);
    private volatile Set<Material> dataBlocks = EnumSet.noneOf(Material.class);
    // Métadonnées Bukkit qui protègent un bloc posé par un autre plugin (générateurs...)
    private volatile List<String> protectedMetadata = List.of();
    // Données qu'un plugin écrit dans un bloc et qui ne valent plus rien sans lui
    private volatile Set<NamespacedKey> worthlessData = Set.of();

    // Messages
    private volatile String prefix = "";
    private volatile Map<String, String> messages = new HashMap<>();

    // BuildSticks
    private volatile StickSettings sticks;

    public ConfigManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    /**
     * Méthode principale pour charger (ou recharger) l'ensemble de la configuration.
     */
    public void loadConfig() {
        YamlConfiguration config = read("config.yml");
        loadSettings(config);
        loadMessages();
        sticks = StickSettings.read(read("buildsticks.yml", "sticks", "refill.group-prices"), plugin.getLogger());
    }

    /**
     * Fichier du serveur, avec les options nouvelles du jar. Illisible au démarrage (un reload l'a déjà refusé), celui du jar sert
     * en attendant : jamais des listes de blocs interdits vides.
     *
     * @param contents sections dont le staff choisit les clés
     */
    private YamlConfiguration read(String name, String... contents) {
        try {
            return FichierConfig.charger(plugin, name, contents);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe(e.getMessage() + ". Celui livré avec le plugin sert en attendant : corrigez-le, puis /shworldeditjoueur reload.");
        }
        YamlConfiguration shipped = new YamlConfiguration();
        try (InputStream in = plugin.getResource(name)) {
            if (in != null) {
                shipped.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("Fichier " + name + " du plugin illisible : " + e.getMessage());
        }
        return shipped;
    }

    /**
     * Charge la section 'settings' du config.yml.
     */
    private void loadSettings(YamlConfiguration config) {
        ConfigurationSection settings = config.getConfigurationSection("settings");
        if (settings == null) {
            settings = config.createSection("settings");
        }

        undoTime = Math.max(0, settings.getInt("undo-time", 300));
        announcePlaced = settings.getBoolean("annoncer-blocs-poses", false);

        bannedPlace = materials(settings.getStringList("banned-blocks.place"), "banned-blocks.place");
        bannedCut = materials(settings.getStringList("banned-blocks.cut"), "banned-blocks.cut");
        bannedMove = materials(settings.getStringList("banned-blocks.move"), "banned-blocks.move");
        dataBlocks = materials(settings.getStringList("blocs-avec-donnees"), "blocs-avec-donnees");
        protectedMetadata = settings.getStringList("protected-metadata").stream()
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
        worthlessData = settings.getStringList("donnees-ignorees").stream().map(s -> NamespacedKey.fromString(s.trim().toLowerCase(Locale.ROOT)))
            .filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());

        Map<Material, ItemStack> newReplaceGive = new HashMap<>();
        List<String> replaceGiveList = settings.getStringList("replace-give");
        for (String entry : replaceGiveList) {
            try {
                String[] parts = entry.split(":");
                if (parts.length != 2) {
                    plugin.getLogger().warning("Format invalide dans 'replace-give': " + entry + " (doit être 'BLOC_SOURCE:BLOC_CIBLE')");
                    continue;
                }

                Material fromMaterial = NomsJeu.materiau(parts[0].trim(), null, null);
                if (fromMaterial == null) {
                    plugin.getLogger().warning("Matériau source invalide dans 'replace-give': " + parts[0]);
                    continue;
                }

                ItemStack toItemStack = parseItemStack(parts[1].trim());
                if (toItemStack != null) {
                    newReplaceGive.put(fromMaterial, toItemStack);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("Erreur de parsing pour l'entrée 'replace-give': " + entry);
            }
        }
        replaceGiveMap = newReplaceGive;
    }

    /**
     * Liste de matériaux de la config : des blocs, et des familles du jeu (« #minecraft:beds »), qui prennent d'elles-mêmes les
     * blocs des prochaines versions. Un nom inconnu est signalé (il ne bloquait rien sans le dire).
     */
    private Set<Material> materials(List<String> names, String path) {
        Set<Material> result = EnumSet.noneOf(Material.class);
        List<String> unknown = new ArrayList<>();
        for (String raw : names) {
            String name = raw.trim();
            Set<Material> found = name.startsWith("#") ? family(name.substring(1)) : single(name);
            if (found.isEmpty()) {
                unknown.add(name);
            }
            result.addAll(found);
        }
        if (!unknown.isEmpty()) {
            plugin.getLogger().warning("config.yml, " + path + " : nom(s) inconnu(s), sans effet : " + String.join(", ", unknown));
        }
        return result;
    }

    private static Set<Material> single(String name) {
        Material material = NomsJeu.materiau(name, null, null);
        return material == null ? Set.of() : Set.of(material);
    }

    /** Blocs d'une famille du jeu (un « tag » de blocs), vide si elle n'existe pas. */
    private static Set<Material> family(String name) {
        NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
        return tag == null ? Set.of() : tag.getValues();
    }

    /**
     * Charge messages.yml. Une clé absente reprend le texte livré avec le plugin.
     */
    private void loadMessages() {
        YamlConfiguration yaml = read("messages.yml");
        Map<String, String> newMessages = new HashMap<>();
        Set<String> keys = new LinkedHashSet<>(yaml.getKeys(false));
        if (yaml.getDefaults() != null) {
            keys.addAll(yaml.getDefaults().getKeys(false));
        }
        for (String key : keys) {
            if (key.equals("prefix")) continue;

            String text = yaml.isList(key) ? String.join("\n", yaml.getStringList(key)) : yaml.getString(key);
            newMessages.put(key, Couleurs.codes(text));
        }
        prefix = Couleurs.codes(yaml.getString("prefix", ""));
        messages = newMessages;
    }

    /**
     * Analyse une chaîne de caractères pour la convertir en ItemStack.
     */
    private ItemStack parseItemStack(String data) {
        try {
            String[] parts = data.split(";");
            String materialName = parts[0].toUpperCase();

            if ("AIR".equalsIgnoreCase(materialName)) {
                return new ItemStack(Material.AIR);
            }

            Material material = NomsJeu.materiau(parts[0].trim(), null, null);
            if (material == null) {
                plugin.getLogger().warning("Matériau invalide dans 'replace-give' (partie drop): " + materialName);
                return null;
            }

            int amount = 1;
            if (parts.length > 1) {
                amount = Integer.parseInt(parts[1]);
            }
            return new ItemStack(material, amount);
        } catch (Exception e) {
            plugin.getLogger().warning("Erreur de format pour un item dans 'replace-give': " + data);
            return null;
        }
    }

    /**
     * Récupère un message depuis la configuration : préfixe devant, codes couleur déjà traduits au chargement.
     */
    public String getMessage(String key) {
        return prefix + getText(key);
    }

    /**
     * Récupère un texte d'interface (icône, bouton) : comme {@link #getMessage}, sans le préfixe des messages de chat.
     */
    public String getText(String key) {
        String text = messages.get(key);
        return text != null ? text : Couleurs.codes("&cMessage manquant dans messages.yml: '" + key + "'");
    }

    /**
     * Ce qu'un joueur lit de ce bloc : le nom que messages.yml donne à ceux que protège cette métadonnée ({@code stick-kept-…}), sinon celui du jeu, dans sa langue.
     *
     * @param mark voir {@link #protectedBy}, null pour un bloc ordinaire
     */
    public Component name(String translationKey, String mark) {
        String own = kept(mark);
        return own.isEmpty() ? Component.translatable(translationKey) : Couleurs.composant(own);
    }

    /** messages.yml a un nom pour les blocs que protège cette métadonnée. */
    public boolean names(String mark) {
        return !kept(mark).isEmpty();
    }

    private String kept(String mark) {
        return mark == null ? "" : messages.getOrDefault("stick-kept-" + mark.toLowerCase(Locale.ROOT), "");
    }

    /** Blocs qui ne se posent jamais. Comme le suivant, remplacé d'un bloc au rechargement : lisible de tout fil. */
    public Set<Material> getBannedPlace() {
        return bannedPlace;
    }

    /** Blocs qui ne s'enlèvent jamais. */
    public Set<Material> getBannedCut() {
        return bannedCut;
    }

    /** Blocs qui restent où ils sont quand ce qui les entoure se copie ou se déplace. */
    public Set<Material> getBannedMove() {
        return bannedMove;
    }

    /** Données d'autres plugins qu'on peut perdre avec un bloc. */
    public Set<NamespacedKey> getWorthlessData() {
        return worthlessData;
    }

    /** Blocs ordinaires sur lesquels un autre plugin garde des données : ils changent un par un, et ce plugin l'apprend sur le fil principal. */
    public Set<Material> getDataBlocks() {
        return dataBlocks;
    }

    /**
     * Vrai si le bloc porte une des métadonnées de {@code settings.protected-metadata} :
     * il ne change pas. Tout fil : le magasin de métadonnées des blocs est une ConcurrentHashMap et getBlockAt ne charge
     * rien.
     */
    public boolean isProtected(World world, int x, int y, int z) {
        return protectedBy(world, x, y, z) != null;
    }

    /** La métadonnée qui protège ce bloc, null s'il n'en a pas. Tout fil. */
    public String protectedBy(World world, int x, int y, int z) {
        if (protectedMetadata.isEmpty()) return null;
        Block block = world.getBlockAt(x, y, z);
        for (String key : protectedMetadata) {
            if (block.hasMetadata(key)) return key;
        }
        return null;
    }

    /**
     * Récupère le drop personnalisé pour un matériau.
     */
    public ItemStack getCustomDrop(Material material) {
        return replaceGiveMap.get(material);
    }

    // --- GETTERS ---

    /** Les réglages des BuildSticks. */
    public StickSettings getSticks() {
        return sticks;
    }

    /** Secondes pendant lesquelles la dernière action peut être défaite, 0 pour jamais. */
    public int getUndoTime() {
        return undoTime;
    }

    /** Vrai si les blocs posés sont annoncés aux autres plugins. */
    public boolean isAnnouncePlaced() {
        return announcePlaced;
    }
}

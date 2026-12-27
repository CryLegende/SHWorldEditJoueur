package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefillTest {

    private static StickSettings.Refill read(Object price, List<Integer> amounts) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("refill.price", price);
        yaml.set("refill.amounts", amounts);
        return StickSettings.Refill.read(yaml, Logger.getAnonymousLogger());
    }

    @Test
    void prix() {
        StickSettings.Refill r = read(25, List.of(100_000, 1000, 1000, -5, 0));
        assertTrue(r.on());
        assertEquals(List.of(1000, 100_000), r.amounts());
        assertEquals(25_000, StickSettings.Refill.total(r.unit(p -> true), 1000));
        assertEquals("25", StickSettings.Refill.text(r.price()));
        assertEquals(8, StickSettings.Refill.total(2.5, 3), "jamais arrondi en faveur du joueur");
        assertEquals("2,5", StickSettings.Refill.text(2.5));
    }

    /** Chaque grade a son prix ; de plusieurs, un joueur paie le moins cher. */
    @Test
    void moinsCherPourLesGrades() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("refill.price", 34);
        yaml.set("refill.amounts", List.of(1000));
        yaml.createSection("refill.group-prices", Map.of("vip", 32, "vip+", 30, "vipelite", 25, "cher", 40, "gratuit", 0, "faux", "vingt"));
        StickSettings.Refill r = StickSettings.Refill.read(yaml, Logger.getAnonymousLogger());
        String g = "shworldeditjoueur.group.";
        assertEquals(34, r.unit(p -> false));
        assertEquals(32, r.unit(Set.of(g + "vip")::contains));
        assertEquals(30, r.unit(Set.of(g + "vip", g + "vip+")::contains));
        assertEquals(25, r.unit(p -> true), "le grade le plus haut a aussi les permissions des autres");
        assertEquals(34, r.unit(Set.of(g + "cher", g + "gratuit", g + "faux")::contains), "ni plus cher, ni gratuit, ni une faute");
        assertTrue(r.cheaper(34) && r.cheaper(30));
        assertFalse(r.cheaper(25));
        assertFalse(read(25, List.of(1000)).cheaper(25));
    }

    /** Un prix absent, faux ou négatif ferme la recharge : jamais de blocs gratuits. */
    @Test
    void jamaisGratuit() {
        assertFalse(read(null, List.of(1000)).on());
        assertFalse(read("vingt-cinq", List.of(1000)).on());
        assertFalse(read(-1, List.of(1000)).on());
        assertFalse(read(Double.NaN, List.of(1000)).on());
        assertFalse(read(25, List.of()).on());
        assertEquals(7, read(25, List.of(1, 2, 3, 4, 5, 6, 7, 8, 9)).amounts().size());
    }
}

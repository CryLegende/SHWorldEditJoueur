package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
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
        assertEquals(25_000, r.price(1000));
        assertEquals("25", r.unit());
        StickSettings.Refill demi = read(2.5, List.of(3));
        assertEquals(8, demi.price(3), "jamais arrondi en faveur du joueur");
        assertEquals("2,5", demi.unit());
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

package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent.PlacedBlock;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Annonce des blocs posés : les bonnes positions, en lecture seule, et rien tant que la config ne le demande pas. */
class PlacedBlocksTest {

    @Test
    void chaqueBlocPoseEstAnnonceASaPlace() {
        Positions placed = new Positions(2);
        placed.add(-1200, -64, 7, null);
        placed.add(1199, 319, -8, null);
        PlayerPlaceBlocksEvent event = new PlayerPlaceBlocksEvent(null, null, placed.placed(i -> Material.IRON_ORE), false);
        assertEquals(List.of(new PlacedBlock(-1200, -64, 7, Material.IRON_ORE), new PlacedBlock(1199, 319, -8, Material.IRON_ORE)), event.getBlocks());
        assertThrows(UnsupportedOperationException.class, () -> event.getBlocks().clear());
    }

    @Test
    void sansEcouteurIlNEstPasConstruit() {
        assertFalse(PlayerPlaceBlocksEvent.hasListeners());
        RegisteredListener listener = new RegisteredListener(new Listener() {
        }, (l, event) -> {
        }, EventPriority.MONITOR, null, false);
        PlayerPlaceBlocksEvent.getHandlerList().register(listener);
        assertTrue(PlayerPlaceBlocksEvent.hasListeners());
        PlayerPlaceBlocksEvent.getHandlerList().unregister(listener);
        assertFalse(PlayerPlaceBlocksEvent.hasListeners());
    }

    @Test
    void lAnnonceEstEteinteDansLaConfigLivree() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new InputStreamReader(
            PlacedBlocksTest.class.getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        assertTrue(config.isBoolean("settings.annoncer-blocs-poses"));
        assertFalse(config.getBoolean("settings.annoncer-blocs-poses"));
    }
}

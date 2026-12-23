package org.Cry_Legende.sHWorldEditJoueur.utils;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.EllipsoidRegion;
import com.sk89q.worldedit.regions.Region;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShapeTest {

    /** Positions d'une forme ; échoue si une position est donnée deux fois (elle serait payée deux fois). */
    private static Set<BlockVector3> positions(Shape shape, Region region) {
        Set<BlockVector3> seen = new HashSet<>();
        shape.forEach(region, (x, y, z) -> {
            assertTrue(seen.add(BlockVector3.at(x, y, z)), shape + " donne deux fois " + x + " " + y + " " + z);
            return true;
        });
        return seen;
    }

    private static Set<BlockVector3> expected(Region region, Predicate<BlockVector3> kept) {
        Set<BlockVector3> positions = new HashSet<>();
        for (BlockVector3 pt : region) {
            BlockVector3 position = BlockVector3.at(pt.x(), pt.y(), pt.z());
            if (kept.test(position)) {
                positions.add(position);
            }
        }
        return positions;
    }

    private static void check(int sizeX, int sizeY, int sizeZ) {
        BlockVector3 min = BlockVector3.at(-3, 60, 7);
        BlockVector3 max = min.add(sizeX - 1, sizeY - 1, sizeZ - 1);
        Region region = new CuboidRegion(max, min);
        Predicate<BlockVector3> side = p -> p.x() == min.x() || p.x() == max.x() || p.z() == min.z() || p.z() == max.z();
        assertEquals(sizeX * sizeY * sizeZ, positions(Shape.FULL, region).size());
        assertEquals(expected(region, side), positions(Shape.WALLS, region));
        assertEquals(expected(region, p -> p.y() == min.y()), positions(Shape.FLOOR, region));
        assertEquals(expected(region, side.or(p -> p.y() == min.y() || p.y() == max.y())), positions(Shape.OUTLINE, region));
    }

    @Test
    void cuboidsOfEverySize() {
        for (int x : new int[]{1, 2, 3, 6}) {
            for (int y : new int[]{1, 2, 5}) {
                for (int z : new int[]{1, 2, 4}) {
                    check(x, y, z);
                }
            }
        }
    }

    @Test
    void otherSelectionsKeepTheirSurface() {
        Region sphere = new EllipsoidRegion(BlockVector3.at(0, 70, 0), Vector3.at(4, 4, 4));
        Set<BlockVector3> full = positions(Shape.FULL, sphere);
        Set<BlockVector3> outline = positions(Shape.OUTLINE, sphere);
        assertTrue(full.containsAll(outline));
        assertTrue(outline.size() < full.size(), "l'intérieur d'une sphère reste vide");
        assertTrue(!outline.contains(BlockVector3.at(0, 70, 0)));
        assertTrue(outline.containsAll(positions(Shape.WALLS, sphere)));
        // Le sol : un bloc par colonne, rien de la sélection dessous
        Set<BlockVector3> floor = positions(Shape.FLOOR, sphere);
        for (BlockVector3 position : floor) {
            assertTrue(!full.contains(position.add(0, -1, 0)));
        }
        assertEquals(full.stream().map(p -> p.x() + " " + p.z()).distinct().count(), floor.size());
    }

    @Test
    void stopsWhenAsked() {
        Region region = new CuboidRegion(BlockVector3.at(0, 0, 0), BlockVector3.at(9, 9, 9));
        for (Shape shape : Shape.values()) {
            int[] seen = {0};
            shape.forEach(region, (x, y, z) -> ++seen[0] < 5);
            assertEquals(5, seen[0], shape.toString());
        }
    }

    @Test
    void wallsRiseLayerByLayer() {
        Region region = new CuboidRegion(BlockVector3.at(0, 10, 0), BlockVector3.at(4, 14, 4));
        int[] lastY = {Integer.MIN_VALUE};
        Shape.WALLS.forEach(region, (x, y, z) -> {
            assertTrue(y >= lastY[0]);
            lastY[0] = y;
            return true;
        });
        assertEquals(14, lastY[0]);
    }
}
